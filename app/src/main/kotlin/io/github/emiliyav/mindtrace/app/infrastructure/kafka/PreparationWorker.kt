package io.github.emiliyav.mindtrace.app.infrastructure.kafka

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.module.kotlin.readValue
import io.github.emiliyav.mindtrace.app.application.notes.NoteUseCases
import io.github.emiliyav.mindtrace.app.application.notes.PreparationRequested
import io.github.emiliyav.mindtrace.app.infrastructure.persistence.PreparationOutbox
import io.github.emiliyav.mindtrace.app.infrastructure.persistence.json
import kotlinx.coroutines.*
import org.apache.kafka.clients.admin.Admin
import org.apache.kafka.clients.admin.NewTopic
import org.apache.kafka.clients.consumer.KafkaConsumer
import org.apache.kafka.clients.consumer.OffsetAndMetadata
import org.apache.kafka.clients.producer.KafkaProducer
import org.apache.kafka.clients.producer.ProducerRecord
import org.apache.kafka.common.TopicPartition
import org.apache.kafka.common.errors.TopicExistsException
import org.slf4j.LoggerFactory
import java.time.Duration
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class PreparationWorker(
    brokers: String,
    private val outbox: PreparationOutbox,
    private val notes: NoteUseCases,
) : AutoCloseable {
    private val logger = LoggerFactory.getLogger(javaClass)
    private val accepting = AtomicBoolean(true)
    private val topicReady = AtomicBoolean(false)
    private val config = mapOf("bootstrap.servers" to brokers)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val workers = scope.launch {
        reconnect {
            val admin = Admin.create(config)
            try {
                runInterruptible {
                    val topics = admin.createTopics(listOf(NewTopic(TOPIC, 1, 1)))
                    try {
                        topics.values().getValue(TOPIC).get(6, TimeUnit.SECONDS)
                    } catch (e: ExecutionException) {
                        if (e.cause !is TopicExistsException) throw e
                    }
                }
            } finally {
                admin.close(Duration.ofSeconds(1))
            }
            topicReady.set(true)
            coroutineScope {
                launch { reconnect { publish() } }
                launch { reconnect { consume() } }
            }
        }
    }

    fun isReady(): Boolean = topicReady.get() && accepting.get()

    fun stopAccepting() {
        accepting.set(false)
    }

    private suspend fun publish() {
        val producer = KafkaProducer<String, String>(
            config + mapOf(
                "key.serializer" to "org.apache.kafka.common.serialization.StringSerializer",
                "value.serializer" to "org.apache.kafka.common.serialization.StringSerializer",
                "acks" to "all",
                "enable.idempotence" to true,
                "request.timeout.ms" to 4_000,
                "delivery.timeout.ms" to 10_000,
                "max.block.ms" to 5_000,
            ),
        )
        try {
            while (accepting.get()) {
                val batch = outbox.pending()
                for (event in batch) {
                    if (!accepting.get()) break
                    val record = ProducerRecord(TOPIC, event.noteId.toString(), json.writeValueAsString(event))
                    runInterruptible { producer.send(record).get(15, TimeUnit.SECONDS) }
                    outbox.published(event.attemptId)
                }
                if (batch.isEmpty()) delay(250)
            }
        } finally {
            producer.close(Duration.ofSeconds(2))
        }
    }

    private suspend fun consume() {
        val consumer = KafkaConsumer<String, String>(
            config + mapOf(
                "group.id" to GROUP,
                "key.deserializer" to "org.apache.kafka.common.serialization.StringDeserializer",
                "value.deserializer" to "org.apache.kafka.common.serialization.StringDeserializer",
                "enable.auto.commit" to false,
                "auto.offset.reset" to "earliest",
                "max.poll.records" to 1,
                "max.poll.interval.ms" to 900_000,
            ),
        )
        try {
            consumer.subscribe(listOf(TOPIC))
            while (accepting.get()) {
                for (record in consumer.poll(Duration.ofMillis(300))) {
                    if (!accepting.get()) break
                    val event = try {
                        record.value()?.let { json.readValue<PreparationRequested>(it) }
                    } catch (_: JsonProcessingException) {
                        logger.error("Invalid preparation event at partition {} offset {}", record.partition(), record.offset())
                        null
                    }
                    if (event != null) notes.processPreparation(event)
                    val partition = TopicPartition(record.topic(), record.partition())
                    consumer.commitSync(mapOf(partition to OffsetAndMetadata(record.offset() + 1)), Duration.ofSeconds(4))
                }
            }
        } finally {
            consumer.close(Duration.ofSeconds(2))
        }
    }

    private suspend fun reconnect(operation: suspend () -> Unit) {
        while (accepting.get()) {
            try {
                operation()
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.warn("Preparation worker will reconnect ({})", e.javaClass.simpleName)
                delay(1_000)
            }
        }
    }

    override fun close() {
        stopAccepting()
        runBlocking {
            if (withTimeoutOrNull(12_000) { workers.join() } == null) {
                scope.cancel()
                withTimeoutOrNull(4_000) { workers.join() }
            }
        }
        scope.cancel()
    }

    companion object {
        const val TOPIC = "mindtrace.note-preparation.v1"
        const val GROUP = "mindtrace.note-preparation"
    }
}
