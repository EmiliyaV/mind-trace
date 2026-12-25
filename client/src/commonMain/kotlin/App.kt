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

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp

@Composable
expect fun Model.audioControls()

private val ink = Color(0xff203247)
private val muted = Color(0xff53697c)
private val blue = Color(0xff2866b1)
private val teal = Color(0xff17776e)
private val mist = Color(0xfff4f7fa)
private val sky = Color(0xffe6f1ff)
private val mint = Color(0xffdef5ed)
private val paper = Color(0xfffdfefd)
private val rounded = RoundedCornerShape(20.dp)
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
private fun mark(size: Int = 34) {
    Box(Modifier.size(size.dp).background(Brush.linearGradient(listOf(Color(0xff569aff), Color(0xff34bba2))),
        RoundedCornerShape((size / 3).dp)), contentAlignment = Alignment.Center) {
        Icon(Icons.Default.Edit, null, Modifier.size((size * .6).dp), tint = Color.White)
    }
}

@Composable
private fun tool(icon: ImageVector, name: String, enabled: Boolean = true, click: () -> Unit) {
    IconButton(onClick = click, enabled = enabled) { Icon(icon, name) }
}

@Composable
fun App(host: String, model: Model? = null) {
    val state = model ?: remember { Model(host) }
    DisposableEffect(state) { onDispose { if (model == null) state.close() } }
    MaterialTheme(lightColorScheme(primary = blue, onSurface = ink, surface = paper,
        onBackground = ink, background = paper, onSurfaceVariant = muted, outline = Color(0xffb6c8d6))) {
        Surface(Modifier.fillMaxSize()) {
            with(state) {
                BoxWithConstraints(Modifier.safeDrawingPadding().imePadding()) {
                    val wide = maxWidth >= 740.dp
                    if (page == Page.LOGIN || page == Page.REGISTER) {
                        auth(wide)
                    } else key(page) {
                        Row(Modifier.fillMaxSize()) {
                            if (wide && page == Page.LIST) {
                                Column(Modifier.width(220.dp).fillMaxHeight().background(mist)
                                    .verticalScroll(rememberScrollState()).padding(18.dp),
                                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                    brand()
                                    Button({ edit(true) }, Modifier.fillMaxWidth(), enabled = busy.isEmpty()) {
                                        Icon(Icons.Default.Add, null)
                                        Text("Новая заметка")
                                    }
                                    navigation()
                                }
                            }
                            Column(Modifier.weight(1f).fillMaxHeight()) {
                                header(wide)
                                feedback()
                                if (page == Page.REVIEW) conversation()
                                else {
                                    Column(Modifier.align(Alignment.CenterHorizontally).widthIn(max = 920.dp)
                                        .fillMaxWidth().verticalScroll(rememberScrollState()).padding(if (wide) 32.dp else 18.dp),
                                        verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                        when (page) {
                                            Page.LIST -> library(wide)
                                            Page.EDIT -> editor()
                                            Page.NOTE -> detail()
                                            else -> records()
                                        }
                                    }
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
private fun brand() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        mark()
        Text("Mind Trace", fontWeight = FontWeight.Bold, fontSize = 19.sp)
    }
}

@Composable
private fun Model.feedback() {
    if (busy.isNotEmpty()) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        if (recording) Button({ recording = false }, Modifier.padding(8.dp)) { Text("Завершить запись · $seconds с") }
        else Text(busy, Modifier.padding(12.dp), color = muted)
    }
    if (message.isNotBlank()) {
        Text(message, Modifier.fillMaxWidth().background(Color(0xfffff2da), rounded).padding(12.dp),
            color = Color(0xff67451a), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Model.navigation() {
    TextButton({ history(Page.PLAN) }, enabled = busy.isEmpty()) {
        Icon(Icons.Default.DateRange, null)
        Text("  Расписание")
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Напоминания", Modifier.weight(1f), fontSize = 14.sp)
        Switch(checked = reminders, enabled = busy.isEmpty(), onCheckedChange = {
            reminders = it
            if (it) refresh() else due = emptyList()
        })
    }
    HorizontalDivider()
    Text(email, color = muted, style = MaterialTheme.typography.bodySmall)
    TextButton(::back, enabled = busy.isEmpty()) { Text("Выйти") }
}

@Composable
private fun Model.header(wide: Boolean) {
    var menu by remember { mutableStateOf(false) }
    val free = busy.isEmpty()
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (page == Page.LIST) {
            if (!wide) {
                Box {
                    tool(Icons.Default.Menu, "Меню") { menu = true }
                    DropdownMenu(menu, { menu = false }) {
                        Column(Modifier.width(224.dp).padding(16.dp)) { navigation() }
                    }
                }
            }
            Text("Заметки", Modifier.weight(1f).padding(start = if (wide) 24.dp else 0.dp),
                fontSize = 25.sp, fontWeight = FontWeight.Bold)
            tool(Icons.Default.Refresh, "Обновить список", free) { refresh() }
            if (!wide) FilledIconButton({ edit(true) }, enabled = free) { Icon(Icons.Default.Add, "Новая заметка") }
        } else {
            tool(Icons.Default.KeyboardArrowLeft, "Назад", free || polling, ::back)
            Text(when(page) {
                Page.NOTE -> "Заметка"
                Page.EDIT -> if (note.isEmpty()) "Новая заметка" else "Редактирование"
                Page.REVIEW -> note.obj("currentVersion").str("title")
                else -> page.heading
            }, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (page == Page.EDIT) TextButton(::save, enabled = free && title.isNotBlank() && title.length <= 200 &&
                content.isNotBlank() && content.length <= 50000) { Text("Сохранить") }
            if (page == Page.NOTE) {
                tool(Icons.Default.Edit, "Редактировать", free) { edit(false) }
                tool(Icons.Default.Refresh, "Обновить статус", free) { open(note) }
            }
            if (page == Page.REVIEW) tool(Icons.Default.Refresh, "Обновить проверку", free) { review("get") }
            if (page == Page.NOTE || page == Page.REVIEW) Box {
                tool(Icons.Default.MoreVert, "Действия", free) { menu = true }
                DropdownMenu(menu, { menu = false }) {
                    if (page == Page.NOTE) {
                        DropdownMenuItem({ Text("Предыдущие версии") }, { menu = false; history(Page.VERSIONS) })
                        DropdownMenuItem({ Text("История проверок") }, { menu = false; history(Page.HISTORY) })
                        DropdownMenuItem({ Text("Удалить заметку", color = MaterialTheme.colorScheme.error) },
                            { menu = false; confirm = "Удалить заметку и её историю?" })
                    } else {
                        DropdownMenuItem({ Text("Поставить на паузу") }, { menu = false; review("interrupt") },
                            enabled = !hasDraft && session.str("status") in listOf("FREE_RECALL", "QUESTIONING"))
                        DropdownMenuItem({ Text("Завершить досрочно") }, { menu = false; confirm = "Остановить проверку?" },
                            enabled = !hasDraft && session.str("status") !in listOf("COMPLETED", "ABANDONED"))
                    }
                }
            }
        }
    }
}

@Composable
private fun Model.auth(wide: Boolean) {
    val register = page == Page.REGISTER
    val mail = email.trim().matches(Regex("[^ @]+@[^ @]+[.][^ @]+"))
    val valid = password.length in (if (register) 12 else 1)..256
    Row(Modifier.fillMaxSize()) {
        if (wide) Column(Modifier.weight(.46f).fillMaxHeight()
            .background(Brush.linearGradient(listOf(sky, Color(0xffedf8ff), mint)))
            .verticalScroll(rememberScrollState()).padding(34.dp),
            verticalArrangement = Arrangement.spacedBy(36.dp)) {
            brand()
            Spacer(Modifier.height(20.dp))
            Text("Записывайте мысли.\nВспоминайте в диалоге.", fontSize = 30.sp,
                lineHeight = 38.sp, fontWeight = FontWeight.Bold)
            Box(Modifier.fillMaxWidth().padding(10.dp)) {
                Column(Modifier.rotate(-5f).fillMaxWidth(.9f).background(paper, rounded).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Default.Edit, null, tint = blue)
                    Text("Как работает память", fontWeight = FontWeight.Bold)
                    listOf(1f, .8f, .6f).forEach {
                        Box(Modifier.fillMaxWidth(it).height(7.dp).background(mist, rounded))
                    }
                    Spacer(Modifier.height(38.dp))
                }
                Text("Что удалось запомнить?", Modifier.align(Alignment.BottomEnd)
                    .rotate(3f).background(Color(0xffbdecdc), RoundedCornerShape(18.dp,18.dp,4.dp,18.dp))
                    .padding(16.dp), color = Color(0xff195952), fontWeight = FontWeight.Medium)
            }
        }
        Box(Modifier.weight(.54f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(24.dp),
            contentAlignment = Alignment.Center) {
            Column(Modifier.widthIn(max = 360.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (!wide) brand()
                Text(if (register) "Создать аккаунт" else "Добро пожаловать",
                    fontSize = 29.sp, fontWeight = FontWeight.Bold, lineHeight = 36.sp)
                Text(if (register) "Сохраняйте заметки и повторяйте их в диалоге." else "Войдите, чтобы открыть свои заметки.", color = muted)
                feedback()
                loginField("Электронная почта", email, if (!mail && email.isNotEmpty()) "Введите адрес вида name@example.org" else "") { email = it }
                loginField("Пароль", password, if (register && !valid) "От 12 до 256 символов" else "", true) { password = it }
                Button(::login, Modifier.fillMaxWidth().heightIn(min = 50.dp), enabled = busy.isEmpty() && mail && valid,
                    shape = RoundedCornerShape(15.dp)) { Text(if (register) "Зарегистрироваться" else "Войти") }
                TextButton({ go(if (register) Page.LOGIN else Page.REGISTER) }, Modifier.align(Alignment.CenterHorizontally),
                    enabled = busy.isEmpty()) { Text(if (register) "Уже есть аккаунт? Войти" else "Создать аккаунт") }
            }
        }
    }
}

@Composable
private fun Model.loginField(name: String, value: String, hint: String, secret: Boolean = false, change: (String) -> Unit) {
    var visible by remember { mutableStateOf(false) }
    Column {
        TextField(value, change, Modifier.fillMaxWidth(), enabled = busy.isEmpty(), label = { Text(name) },
            singleLine = true, shape = RoundedCornerShape(15.dp),
            visualTransformation = if (secret && !visible) PasswordVisualTransformation() else VisualTransformation.None,
            trailingIcon = if (secret) {{ TextButton({ visible = !visible }) { Text(if (visible) "Скрыть" else "Показать") } }} else null,
            colors = TextFieldDefaults.colors(focusedContainerColor = sky, unfocusedContainerColor = mist,
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent))
        if (hint.isNotEmpty()) Text(hint, Modifier.padding(6.dp), color = muted, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Model.library(wide: Boolean) {
    var search by remember { mutableStateOf("") }
    Row(Modifier.fillMaxWidth().background(mist, rounded).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(Icons.Default.Search, null, tint = muted)
        BasicTextField(search, { search = it }, Modifier.weight(1f).padding(vertical = 16.dp),
            singleLine = true, textStyle = MaterialTheme.typography.bodyLarge.copy(color = ink),
            decorationBox = { input -> if (search.isEmpty()) Text("Поиск по заметкам", color = muted); input() })
        if (search.isNotEmpty()) tool(Icons.Default.Close, "Очистить поиск") { search = "" }
    }
    if (reminders && search.isBlank()) due.forEach { reminder ->
        val item = notes.find { it.str("id") == reminder.str("noteId") } ?: return@forEach
        val days = reminder.str("overdueDays").toIntOrNull() ?: 0
        card(if (days > 0) "Просрочено на $days дн." else "Повторить сегодня",
            item.obj("currentVersion").str("title") + " →") { open(item) }
    }
    val matches = notes.filter {
        val version = it.obj("currentVersion")
        version.str("title").contains(search.trim(), true) || version.str("content").contains(search.trim(), true)
    }
    if (matches.isEmpty() && busy.isEmpty() && message.isEmpty()) {
        if (notes.isEmpty()) Column(Modifier.fillMaxWidth().padding(vertical = 44.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            mark(54)
            Text("Ваша первая заметка", style = MaterialTheme.typography.titleLarge)
            Text("Запишите идею или вставьте текст лекции.", color = muted)
            Button({ edit(true) }) { Text("Создать заметку") }
        } else Text("По этому запросу ничего не нашлось", color = muted)
    }
    val columns = if (wide && matches.size > 1) 2 else 1
    matches.chunked(columns).forEach { group ->
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            group.forEach { item ->
                val version = item.obj("currentVersion")
                val status = item.str("preparationStatus")
                val ready = status == "READY"
                Column(Modifier.weight(1f).background(if (ready) Color(0xffeffaf6) else Color(0xffeff5fe), rounded)
                    .clickable(enabled = busy.isEmpty()) { open(item) }.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(version.str("title"), fontWeight = FontWeight.SemiBold, fontSize = 19.sp,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(version.str("content"), color = muted, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    Text(status.label() + "  ·  " + version.str("createdAt").take(10),
                        color = if (ready) teal else blue, style = MaterialTheme.typography.labelMedium)
                }
            }
            if (group.size < columns) Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun Model.editor() {
    BasicTextField(title, { title = it }, Modifier.fillMaxWidth(), enabled = busy.isEmpty(), singleLine = true,
        textStyle = MaterialTheme.typography.headlineMedium.copy(color = ink, fontWeight = FontWeight.Bold),
        cursorBrush = SolidColor(blue), decorationBox = { input ->
            if (title.isEmpty()) Text("Заголовок", style = MaterialTheme.typography.headlineMedium, color = muted)
            input()
        })
    if (title.length > 200 || title.isNotEmpty() && title.isBlank()) Text("Укажите заголовок до 200 символов", color = MaterialTheme.colorScheme.error)
    if (message.isNotBlank()) TextButton(::checkSaved, enabled = busy.isEmpty()) { Text("Проверить сохранение") }
    if (content.length > 50000 || content.isNotEmpty() && content.isBlank()) Text("Нужен текст до 50 000 символов", color = MaterialTheme.colorScheme.error)
    BasicTextField(content, { content = it }, Modifier.fillMaxWidth().heightIn(min = 360.dp),
        enabled = busy.isEmpty(), textStyle = MaterialTheme.typography.bodyLarge.copy(color = ink, lineHeight = 28.sp),
        cursorBrush = SolidColor(blue), decorationBox = { input ->
            if (content.isEmpty()) Text("Начните писать…", color = muted)
            input()
        })
}

@Composable
private fun Model.detail() {
    val version = note.obj("currentVersion")
    val status = note.str("preparationStatus")
    Text(version.str("title"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
    Text("Версия ${version.str("number")}  ·  ${status.label()}", color = teal)
    if (note.str("preparationMessage").isNotBlank()) Text(note.str("preparationMessage"))
    if (status != "PREPARING") Button({
        if (status == "READY") review() else open(note, true)
    }, enabled = busy.isEmpty()) {
        Icon(Icons.Default.PlayArrow, null)
        Text(if (status == "READY") "Проверить себя в чате" else "Подготовить проверку")
    }
    Text(version.str("content"), lineHeight = 28.sp)
}

@Composable
private fun card(title: String, detail: String, click: (() -> Unit)? = null) {
    val modifier = if (click == null) Modifier else Modifier.clickable { click() }
    Surface(shape = rounded, color = mist, modifier = Modifier.fillMaxWidth()) {
        Column(modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(detail, color = muted)
        }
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
internal fun Model.action(label: String, click: () -> Unit) {
    TextButton(onClick = click, enabled = busy.isEmpty()) { Text(label) }
}

@Composable
private fun ColumnScope.conversationBody(model: Model) = with(model) {
    val answers = session.rows("answers")
    val questions = session.rows("questions").associateBy { it.str("id") }
    val scroll = rememberScrollState()
    LaunchedEffect(session, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            mark(30)
            Text("Mind Trace", fontWeight = FontWeight.SemiBold)
        }
        Text("Что удалось запомнить? Перескажите материал своими словами.")
        answers.forEach { reply ->
            questions[reply.str("questionId")]?.let { Text(it.str("text")) }
            Text(reply.str("text"), Modifier.align(Alignment.End).fillMaxWidth(.85f)
                .background(sky, RoundedCornerShape(20.dp,20.dp,4.dp,20.dp)).padding(16.dp))
        }
        val prompt = session.obj("pendingQuestion").str("text")
        if (prompt.isNotBlank()) Text(prompt)
        val result = session.obj("result")
        if (result.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().background(mint, rounded).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Оценка · ${result.str("score")}%", fontSize = 23.sp, fontWeight = FontWeight.Bold, color = teal)
                Text(result.str("explanation"))
            }
            result.rows("knowledgeScores").forEach { card("Балл · " + it.str("score"), it.str("explanation")) }
        }
        Text(session.str("status").label(), color = muted, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun Model.conversation() {
    val model = this
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 760.dp).fillMaxSize()) {
            conversationBody(model)
            when (session.str("status")) {
                "FREE_RECALL", "QUESTIONING" -> composer()
                "INTERRUPTED", "FAILED" -> action("Возобновить") { review("resume") }
                "INCOMPLETE" -> {
                    if (session.str("canContinueIncomplete") == "true") action("Продолжить") { review("resume") }
                    action("Предварительная оценка") { review("preliminary") }
                }
                "ANALYZING", "EVALUATING" -> action("Продолжить анализ") { review("advance") }
            }
        }
    }
}

@Composable
private fun Model.composer() {
    var expanded by remember { mutableStateOf(false) }
    val audio = clip
    val enabled = busy.isEmpty()
    Column(Modifier.padding(12.dp).fillMaxWidth().background(mist, RoundedCornerShape(24.dp)).padding(8.dp)) {
        if (expanded && audio == null && !recording) {
            Text("Запись до 10 минут · файл до 20 МиБ", Modifier.padding(8.dp), color = muted,
                style = MaterialTheme.typography.bodySmall)
            audioControls()
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (audio == null) {
                tool(if (expanded) Icons.Default.Close else Icons.Default.Add, "Добавить аудио",
                    enabled && answer.isEmpty()) { expanded = !expanded }
                BasicTextField(answer, { answer = it; expanded = false }, Modifier.weight(1f).padding(6.dp),
                    enabled = enabled, maxLines = 5, cursorBrush = SolidColor(blue),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = ink),
                    decorationBox = { input ->
                        if (answer.isEmpty()) Text("Ваш ответ…", color = muted)
                        input()
                    })
                if (answer.isEmpty() && !expanded) TextButton({ expanded = true }, enabled = enabled) { Text("Голос") }
            } else {
                tool(Icons.Default.Close, "Убрать аудио", enabled) { confirm = "Убрать аудио?" }
                Text("Аудио · ${(audio.bytes.size + 1023) / 1024} КиБ", Modifier.weight(1f))
            }
            FilledIconButton({
                expanded = false
                review(if (audio == null) "answers" else "audio")
            }, enabled = enabled && (audio != null || answer.isNotBlank())) {
                Icon(Icons.Default.Send, if (audio == null) "Отправить ответ" else "Отправить на распознавание")
            }
        }
    }
}
