package io.mindtrace.client

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

expect fun uuid(): String
expect fun zone(): String
expect suspend fun request(url: String, method: String, token: String, body: String?, clip: Clip? = null): String
expect fun validHost(value: String): Boolean
class Clip(val bytes: ByteArray, val type: String)
class ApiError(val code: Int) : Exception()

enum class Page(val heading: String) {
    LOGIN("Вход"), REGISTER("Новый аккаунт"), LIST("Мои конспекты"), EDIT("Конспект"),
    NOTE("Конспект"), REVIEW("Проверка знаний"), HISTORY("Мои попытки"),
    VERSIONS("Версии конспекта"), PLAN("Расписание")
}

fun JsonObject.str(key: String) = this[key]?.jsonPrimitive?.contentOrNull.orEmpty()
fun JsonObject.obj(key: String) = this[key] as? JsonObject ?: JsonObject(emptyMap())
fun JsonObject.rows(key: String) = (this[key] as? JsonArray).orEmpty().map { it.jsonObject }
fun fields(vararg values: Pair<String, String>) = buildJsonObject {
    values.forEach { (key, value) -> put(key, value) }
}

class Model(initialHost: String) {
    private val scope = MainScope()
    fun close() = scope.cancel()
    var host by mutableStateOf(initialHost)
    var email by mutableStateOf("")
    var password by mutableStateOf("")
    private var token = ""
    var page by mutableStateOf(Page.LOGIN)
    var busy by mutableStateOf("")
    var message by mutableStateOf("")
    var confirm by mutableStateOf("")
    var notes by mutableStateOf(listOf<JsonObject>())
    var entries by mutableStateOf(listOf<JsonObject>())
    var note by mutableStateOf(fields())
    var session by mutableStateOf(fields())
    var title by mutableStateOf("")
    var content by mutableStateOf("")
    var answer by mutableStateOf("")
    var clip by mutableStateOf<Clip?>(null)
    var recording by mutableStateOf(false)
    var seconds by mutableStateOf(0)
    var reminders by mutableStateOf(true)
    var due by mutableStateOf(listOf<JsonObject>())
    var polling by mutableStateOf(false)
    private var pollJob: Job? = null
    private var registered = false
    val hasDraft get() = answer.isNotEmpty() || clip != null

    fun record(capture: suspend () -> Clip) {
        if (busy.isNotEmpty() || page != Page.REVIEW) return
        recording = true
        seconds = 0
        run("Запись с микрофона", "Не удалось записать голос. Проверьте микрофон и запишите ещё раз.") {
            try {
                clip = withContext(Dispatchers.IO) { capture() }
            } finally {
                recording = false
            }
        }
    }

    fun loadAudio(read: () -> Clip) = run("Читаем файл", "Выберите непустой аудиофайл до 20 МиБ.") {
        clip = withContext(Dispatchers.IO) { read() }
    }

    fun discardAudio() {
        clip = null
        answerId = uuid()
        message = ""
    }

    private var answerId = uuid()
    private val path get() = "/notes/" + note.str("id")
    private val reviews get() = "$path/reviews"

    fun go(target: Page) {
        message = ""
        page = target
    }

    fun back() {
        if (polling) {
            pollJob?.cancel()
            polling = false
            busy = ""
            go(Page.LIST)
            return
        }
        if (busy.isNotEmpty()) return
        when (page) {
            Page.LOGIN -> Unit
            Page.REGISTER -> go(Page.LOGIN)
            Page.LIST -> confirm = "Выйти из аккаунта?"
            Page.NOTE, Page.PLAN -> go(Page.LIST)
            Page.EDIT -> confirm = "Закрыть без сохранения?"
            Page.REVIEW -> if (hasDraft) confirm = "Удалить черновик ответа?" else go(Page.NOTE)
            else -> go(Page.NOTE)
        }
    }

    fun accept() {
        if (confirm == "Убрать аудио?") {
            confirm = ""
            discardAudio()
            return
        }
        confirm = ""
        when (page) {
            Page.LIST -> {
                token = ""
                due = emptyList()
                reminders = true
                notes = emptyList()
                entries = emptyList()
                session = fields()
                note = fields()
                title = ""
                content = ""
                discardAudio()
                answer = ""
                go(Page.LOGIN)
            }
            Page.NOTE -> run("Удаляем конспект") {
                api(path, "DELETE")
                notes = notes.filterNot { it.str("id") == note.str("id") }
                go(Page.LIST)
                message = "Конспект удалён"
            }
            Page.EDIT -> go(if (note.isEmpty()) Page.LIST else Page.NOTE)
            Page.REVIEW -> if (hasDraft) {
                discardAudio()
                answer = ""
                go(Page.NOTE)
            } else review("stop")
            else -> Unit
        }
    }

    private suspend fun api(route: String, method: String = "GET", data: JsonObject? = null, audio: Clip? = null): JsonElement {
        val raw = request(host.trim().trimEnd('/') + "/api/v1" + route, method, token, data?.toString(), audio)
        return if (raw.isBlank()) JsonNull else Json.parseToJsonElement(raw)
    }

    private fun run(label: String, failure: String = "Нет связи с сервером. Проверьте сеть и повторите.", action: suspend () -> Unit) {
        if (busy.isNotEmpty()) return
        busy = label
        message = ""
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiError) {
                message = when (e.code) {
                    413 -> "Выберите файл до 20 МиБ."
                    502, 503, 504 -> if (clip != null) "Ошибка обработки аудио. Обновите проверку или повторите отправку." else failure
                    400, 422 -> "Проверьте заполненные поля и повторите."
                    401 -> if (token.isEmpty()) "Проверьте почту и пароль." else "Сессия истекла. Выйдите и войдите снова."
                    404 -> "Запись не найдена. Обновите список."
                    409 -> if (page == Page.REGISTER) "Эта почта уже занята. Войдите." else "Состояние изменилось. Обновите данные."
                    else -> "Ошибка сервера (${e.code}). Повторите позже."
                }
            } catch (e: Exception) {
                message = failure
            } finally {
                if (registered && page == Page.LOGIN) message = "Аккаунт создан. $message Войдите повторно."
                registered = false
                if (isActive) busy = ""
            }
        }
    }

    fun login() = run("Подключаемся") {
        val data = fields("email" to email.trim(), "password" to password)
        if (page == Page.REGISTER) {
            api("/auth/register", "POST", fields("email" to email.trim(), "password" to password, "timeZone" to zone()))
            registered = true
            go(Page.LOGIN)
        }
        token = api("/auth/login", "POST", data).jsonObject.str("accessToken")
        password = ""
        go(Page.LIST)
        loadNotes()
    }

    private suspend fun loadNotes() {
        notes = api("/notes").jsonArray.map { it.jsonObject }
        due = emptyList()
        if (reminders) due = api("/schedules/due").jsonArray.map { it.jsonObject }
    }

    fun refresh() = run("Обновляем конспекты") { loadNotes() }

    fun edit(create: Boolean) {
        if (create) note = fields()
        title = note.obj("currentVersion").str("title")
        content = note.obj("currentVersion").str("content")
        go(Page.EDIT)
    }

    private fun show(item: JsonObject) {
        note = item
        notes = listOf(item) + notes.filterNot { it.str("id") == item.str("id") }
        go(Page.NOTE)
    }

    fun checkSaved() = run("Проверяем сохранение") {
        loadNotes()
        val saved = notes.filter {
            val version = it.obj("currentVersion")
            (if (note.isEmpty()) it.str("id") !in beforeSave else it.str("id") == note.str("id") &&
                version.str("id") != note.obj("currentVersion").str("id")) &&
                version.str("title") == title.trim() && version.str("content") == content
        }
        if (saved.size == 1) show(saved.single())
        message = if (saved.size == 1) "Конспект сохранён" else "Сохранение не подтверждено. Черновик доступен."
    }

    private var beforeSave = emptySet<String>()

    fun save() = run("Сохраняем", "Связь прервалась. Проверьте сохранение перед повтором.") {
        beforeSave = notes.map { it.str("id") }.toSet()
        val data = fields("title" to title.trim(), "content" to content)
        show(if (note.isEmpty()) api("/notes", "POST", data).jsonObject else api(path, "PUT", data).jsonObject)
        message = "Сохранено"
    }

    fun open(item: JsonObject, prepare: Boolean = false) = run(if (prepare) "Готовим проверку" else "Загружаем конспект", "Нет связи. Проверьте сеть и обновите статус конспекта.") {
        val route = "/notes/" + item.str("id")
        show(if (prepare) api("$route/prepare", "POST").jsonObject else api(route).jsonObject)
        if (note.str("preparationStatus") != "PREPARING") return@run
        pollJob = currentCoroutineContext().job
        polling = true
        try {
            withTimeoutOrNull(60000) {
                while (note.str("preparationStatus") == "PREPARING") {
                    busy = "Идёт анализ. Можно вернуться к списку."
                    delay(2000)
                    val fetch = scope.async { api(route).jsonObject }
                    try {
                        show(fetch.await())
                    } finally {
                        fetch.cancel()
                    }
                }
            } ?: kotlin.run { message = "Анализ продолжается. Обновите статус позже." }
        } finally {
            if (pollJob == currentCoroutineContext().job) polling = false
        }
    }

    fun history(target: Page) = run("Загружаем данные") {
        val route = when (target) {
            Page.PLAN -> "/schedules"
            Page.VERSIONS -> "$path/versions"
            else -> reviews
        }
        entries = api(route).jsonArray.map { it.jsonObject }
        go(target)
    }

    fun review(action: String = "", id: String = session.str("id")) = run(
        if (action == "audio") "Распознаём голос и проверяем ответ" else "Проверка знаний · ждём ответ сервера",
        "Связь прервалась. Обновите проверку перед повтором."
    ) {
        val route = "$reviews/$id"
        session = when (action) {
            "" -> api(reviews, "POST")
            "get" -> api(route)
            "audio" -> {
                val question = session.obj("pendingQuestion").str("id")
                val query = "answerId=$answerId" + if (question.isEmpty()) "" else "&questionId=$question"
                api("$route/answers/audio?$query", "POST", audio = requireNotNull(clip))
            }
            "answers" -> api("$route/answers", "POST", buildJsonObject {
                put("answerId", answerId)
                put("text", answer)
                session.obj("pendingQuestion").str("id").takeIf { it.isNotEmpty() }?.let { put("questionId", it) }
            })
            else -> api("$route/$action", "POST")
        }.jsonObject
        if (action != "get" || session.rows("answers").any { it.str("id") == answerId }) {
            answer = ""
            discardAudio()
        }
        if (session.str("status") == "COMPLETED") due = due.filterNot { it.str("noteId") == note.str("id") }
        go(Page.REVIEW)
    }
}
