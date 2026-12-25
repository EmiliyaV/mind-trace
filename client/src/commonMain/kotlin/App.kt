package io.mindtrace.client

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.*

@Composable
expect fun Model.audioControls()

private val ink = Color(0xff183c40)
private val teal = Color(0xff126b64)
private val mist = Color(0xffeff5f2)
private val labels = mapOf(
    "READY" to "Готов к проверке", "PREPARING" to "Идёт анализ", "PENDING" to "Нужна подготовка",
    "INSUFFICIENT" to "Добавьте подробностей", "ANALYSIS_FAILED" to "Ошибка анализа",
    "FREE_RECALL" to "Свободный пересказ", "QUESTIONING" to "Уточняющий вопрос",
    "COMPLETED" to "Завершено", "FAILED" to "Сбой проверки", "INTERRUPTED" to "На паузе",
    "INCOMPLETE" to "Неполная проверка", "ABANDONED" to "Остановлено",
    "ANALYZING" to "Анализ ответа", "EVALUATING" to "Оценка", "PLANNED" to "Запланировано",
    "MISSED" to "Пропущено", "CANCELLED" to "Отменено"
)
private fun String.label() = labels[this] ?: this

@Composable
fun App(host: String, model: Model? = null) {
    val state = model ?: remember { Model(host) }
    MaterialTheme(lightColorScheme(primary = teal, background = mist, onBackground = ink, onSurface = ink, surface = Color.White)) {
        Surface(Modifier.fillMaxSize(), color = mist) {
            Box(contentAlignment = Alignment.TopCenter, modifier = Modifier.safeDrawingPadding().imePadding()) {
                with(state) {
                    Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = 20.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("●  Mind Trace", color = teal, fontWeight = FontWeight.Bold)
                            TextButton(onClick = ::back, enabled = (busy.isEmpty() || polling) && page != Page.LOGIN) {
                                Text(when(page) {
                                    Page.LOGIN -> ""
                                    Page.LIST -> "Выйти"
                                    else -> "← Назад"
                                })
                            }
                        }
                        if (busy.isNotEmpty()) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            if (recording) Button(onClick = { recording = false }) { Text("Завершить запись · $seconds с") }
                            Text(busy, Modifier.padding(vertical = 8.dp))
                        }
                        if (message.isNotBlank()) {
                            Surface(color = Color(0xffffebce), shape = RoundedCornerShape(14.dp)) {
                                Text(message, Modifier.padding(12.dp), color = Color(0xff633800))
                            }
                        }
                        key(page) {
                            Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 18.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(page.heading, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                                when (page) {
                                    Page.LOGIN, Page.REGISTER -> auth()
                                    Page.LIST -> library()
                                    Page.EDIT -> editor()
                                    Page.NOTE -> detail()
                                    Page.REVIEW -> attempt()
                                    else -> records()
                                }
                            }
                        }
                    }
                    if (confirm.isNotBlank()) AlertDialog(
                        onDismissRequest = { confirm = "" },
                        title = { Text(confirm) },
                        confirmButton = { TextButton(onClick = ::accept) { Text("Подтвердить") } },
                        dismissButton = { TextButton(onClick = { confirm = "" }) { Text("Отмена") } }
                    )
                }
            }
        }
    }
}

@Composable
internal fun Model.action(label: String, primary: Boolean = false, valid: Boolean = true, click: () -> Unit) {
    val modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
    val enabled = busy.isEmpty() && valid
    if (primary) Button(click, modifier, enabled) { Text(label) }
    else OutlinedButton(click, modifier, enabled) { Text(label) }
}

@Composable
private fun Model.field(name: String, value: String, error: String = "", lines: Int = 1,
                        secret: Boolean = false, change: (String) -> Unit) {
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), enabled = busy.isEmpty(),
        label = { Text(name) }, singleLine = lines == 1, minLines = lines, maxLines = if (lines == 1) 1 else 12,
        shape = RoundedCornerShape(14.dp), isError = value.isNotEmpty() && error.isNotEmpty(),
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None)
    if (error.isNotEmpty()) Text(error, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun card(title: String, detail: String, click: (() -> Unit)? = null) {
    val modifier = if (click == null) Modifier else Modifier.clickable { click() }
    Surface(shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(detail, color = teal)
        }
    }
}

@Composable
private fun Model.auth() {
    val register = page == Page.REGISTER
    val address = validHost(host)
    val mail = email.trim().matches(Regex("[^ @]+@[^ @]+[.][^ @]+"))
    val valid = password.length in (if (register) 12 else 1)..256
    Text("Сохраняйте конспекты и проверяйте, что удалось запомнить.")
    field("Электронная почта", email, if (!mail) "Например, name@example.org" else "") { email = it }
    field("Пароль", password, if (register && !valid) "От 12 до 256 символов" else "", secret = true) { password = it }
    field("Адрес сервера", host, if (!address) "Укажите http:// или https://, имя сервера и порт от 1 до 65535, если нужен" else "") { host = it }
    action(if (register) "Зарегистрироваться" else "Войти", true, valid && address && mail) { login() }
    if (!register) action("Создать аккаунт") { go(Page.REGISTER) }
}

@Composable
private fun Model.library() {
    Text(email, color = teal)
    action("+ Новый конспект", true) { edit(true) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Напоминания в приложении", Modifier.weight(1f))
        Switch(checked = reminders, enabled = busy.isEmpty(), onCheckedChange = {
            reminders = it
            if (it) refresh() else due = emptyList()
        })
    }
    if (reminders) due.forEach { reminder ->
        val item = notes.find { it.str("id") == reminder.str("noteId") } ?: return@forEach
        val days = reminder.str("overdueDays").toIntOrNull() ?: 0
        val whenDue = if (days > 0) "Просрочено на $days дн." else "Повторить сегодня"
        card(whenDue, item.obj("currentVersion").str("title") + " →") { open(item) }
    }
    action("Расписание повторений") { history(Page.PLAN) }
    action("Обновить список") { refresh() }
    if (notes.isEmpty() && busy.isEmpty() && message.isEmpty()) card("Здесь пока пусто", "Создайте первый конспект для самопроверки.")
    notes.forEach {
        val version = it.obj("currentVersion")
        card(version.str("title"), "Версия ${version.str("number")}  ·  ${it.str("preparationStatus").label()}  →") { open(it) }
    }
}

@Composable
private fun Model.editor() {
    val titleOk = title.isNotBlank() && title.length <= 200
    val bodyOk = content.isNotBlank() && content.length <= 50000
    field("Название", title, if (!titleOk) "Введите название до 200 символов" else "") { title = it }
    field("Материал", content, if (!bodyOk) "Введите текст до 50 000 символов" else "", 7) { content = it }
    if (message.isNotBlank()) action("Проверить сохранение") { checkSaved() }
    action("Сохранить", true, titleOk && bodyOk) { save() }
}

@Composable
private fun Model.detail() {
    val version = note.obj("currentVersion")
    val status = note.str("preparationStatus")
    Text(version.str("title"), style = MaterialTheme.typography.titleLarge)
    Text("Версия ${version.str("number")}  ·  ${status.label()}", color = teal)
    if (note.str("preparationMessage").isNotBlank()) Text(note.str("preparationMessage"))
    when (status) {
        "READY" -> action("Начать или продолжить проверку", true) { review() }
        "PREPARING" -> Unit
        else -> action("Подготовить проверку", true) { open(note, true) }
    }
    action("Обновить статус") { open(note) }
    action("Редактировать") { edit(false) }
    action("Предыдущие версии") { history(Page.VERSIONS) }
    action("История проверок") { history(Page.HISTORY) }
    card("Материал", version.str("content"))
    TextButton(onClick = { confirm = "Удалить конспект и его историю?" }, enabled = busy.isEmpty()) {
        Text("Удалить конспект", color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun Model.records() {
    if (entries.isEmpty()) Text("Записей пока нет")
    entries.forEach { row ->
        when (page) {
            Page.VERSIONS -> card("№${row.str("number")} · ${row.str("title")}", row.str("content"))
            Page.PLAN -> {
                val item = notes.find { it.str("id") == row.str("noteId") }
                card(item?.obj("currentVersion")?.str("title") ?: "Повторения",
                    row.rows("repetitions").filterNot { it.str("status") == "CANCELLED" }.joinToString("\n") { it.str("dueDate") + " · " + it.str("status").label() }) {
                    if (item != null) open(item)
                }
            }
            else -> card(row.str("status").label(), row.str("createdAt").take(16).replace("T", " ") + "  →") {
                review("get", row.str("id"))
            }
        }
    }
}

@Composable
private fun Model.attempt() {
    val status = session.str("status")
    Text(status.label(), color = teal)
    val result = session.obj("result")
    if (result.isNotEmpty()) {
        card("Оценка · " + result.str("score") + "%", result.str("explanation"))
        result.rows("knowledgeScores").forEach { card("Балл · " + it.str("score"), it.str("explanation")) }
    }
    when (status) {
        "FREE_RECALL", "QUESTIONING" -> {
            Text(session.obj("pendingQuestion").str("text").ifEmpty { "Перескажите материал своими словами по памяти." })
            val audio = clip
            if (audio == null) {
                field("Ваш ответ", answer, lines = 3) { answer = it }
                action("Отправить ответ", true, answer.isNotBlank()) { review("answers") }
                if (answer.isEmpty()) {
                    Text("Голосовой ответ · запись до 10 минут или файл до 20 МиБ")
                    audioControls()
                }
            } else {
                card("Аудио готово", "${audio.type} · ${(audio.bytes.size + 1023) / 1024} КиБ")
                action("Отправить на распознавание", true) { review("audio") }
                action("Убрать аудио") { confirm = "Убрать аудио?" }
            }
            action("Поставить на паузу", valid = !hasDraft) { review("interrupt") }
        }
        "INTERRUPTED", "FAILED" -> action("Возобновить", true) { review("resume") }
        "INCOMPLETE" -> {
            if (session.str("canContinueIncomplete") == "true") action("Продолжить", true) { review("resume") }
            action("Предварительная оценка") { review("preliminary") }
        }
        "ANALYZING", "EVALUATING" -> action("Продолжить анализ") { review("advance") }
    }
    action("Обновить проверку") { review("get") }
    if (status !in listOf("COMPLETED", "ABANDONED") && !hasDraft) {
        action("Завершить досрочно") { confirm = "Остановить проверку?" }
    }
    session.rows("answers").forEach { card("Ваш ответ", it.str("text")) }
}
