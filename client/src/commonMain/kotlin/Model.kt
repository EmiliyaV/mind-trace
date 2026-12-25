package io.mindtrace.client

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

expect fun uuid(): String
expect fun zone(): String
expect suspend fun request(url: String, method: String, token: String, body: String?): String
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
    private var answerId = uuid()
    private val path get() = "/notes/" + note.str("id")
    private val reviews get() = "$path/reviews"

    fun go(target: Page) {
        message = ""
        page = target
    }

    fun back() {
        if (busy.isNotEmpty()) return
        when (page) {
            Page.LOGIN -> Unit
            Page.REGISTER -> go(Page.LOGIN)
            Page.LIST -> confirm = "Выйти из аккаунта?"
            Page.NOTE, Page.PLAN -> go(Page.LIST)
            Page.EDIT -> confirm = "Закрыть без сохранения?"
            Page.REVIEW -> if (answer.isNotBlank()) confirm = "Удалить черновик ответа?" else go(Page.NOTE)
            else -> go(Page.NOTE)
        }
    }

    fun accept() {
        confirm = ""
        when (page) {
            Page.LIST -> {
                token = ""
                notes = emptyList()
                entries = emptyList()
                session = fields()
                note = fields()
                title = ""
                content = ""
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
            Page.REVIEW -> if (answer.isNotBlank()) {
                answer = ""
                go(Page.NOTE)
            } else review("stop")
            else -> Unit
        }
    }

    private suspend fun api(route: String, method: String = "GET", data: JsonObject? = null): JsonElement {
        val raw = request(host.trim().trimEnd('/') + "/api/v1" + route, method, token, data?.toString())
        return if (raw.isBlank()) JsonNull else Json.parseToJsonElement(raw)
    }

    private fun run(label: String, action: suspend () -> Unit) {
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
                    400, 422 -> "Проверьте заполненные поля и повторите."
                    401 -> if (token.isEmpty()) "Проверьте почту и пароль." else "Сессия истекла. Выйдите и войдите снова."
                    404 -> "Запись не найдена. Обновите список."
                    409 -> if (page == Page.REGISTER) "Эта почта уже занята. Войдите." else "Состояние изменилось. Обновите данные."
                    else -> "Ошибка сервера (${e.code}). Повторите позже."
                }
            } catch (e: Exception) {
                message = "Нет ответа от API. Проверьте адрес и сеть. Перед повтором сохранения проверьте список."
            } finally {
                busy = ""
            }
        }
    }

    fun login() = run("Подключаемся") {
        val data = fields("email" to email.trim(), "password" to password)
        if (page == Page.REGISTER) {
            api("/auth/register", "POST", fields("email" to email.trim(), "password" to password, "timeZone" to zone()))
            go(Page.LOGIN)
        }
        token = api("/auth/login", "POST", data).jsonObject.str("accessToken")
        password = ""
        go(Page.LIST)
        loadNotes()
    }

    private suspend fun loadNotes() {
        notes = api("/notes").jsonArray.map { it.jsonObject }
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

    fun save() = run("Сохраняем") {
        val data = fields("title" to title.trim(), "content" to content)
        show(if (note.isEmpty()) api("/notes", "POST", data).jsonObject else api(path, "PUT", data).jsonObject)
        message = "Сохранено"
    }

    fun open(item: JsonObject, prepare: Boolean = false) = run(if (prepare) "Готовим проверку" else "Загружаем конспект") {
        val route = "/notes/" + item.str("id")
        show(if (prepare) api("$route/prepare", "POST").jsonObject else api(route).jsonObject)
        repeat(30) {
            if (note.str("preparationStatus") != "PREPARING") return@run
            busy = "Идёт анализ · ${it * 2} с"
            delay(2000)
            show(api(route).jsonObject)
        }
        if (note.str("preparationStatus") == "PREPARING") message = "Анализ продолжается. Обновите позже."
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

    fun review(action: String = "", id: String = session.str("id")) = run("Проверка знаний · ждём ответ сервера") {
        val route = "$reviews/$id"
        session = when (action) {
            "" -> api(reviews, "POST")
            "get" -> api(route)
            "answers" -> api("$route/answers", "POST", buildJsonObject {
                put("answerId", answerId)
                put("text", answer)
                session.obj("pendingQuestion").str("id").takeIf { it.isNotEmpty() }?.let { put("questionId", it) }
            })
            else -> api("$route/$action", "POST")
        }.jsonObject
        if (action != "get" || session.rows("answers").any { it.str("id") == answerId }) answer = ""
        if (answer.isEmpty()) answerId = uuid()
        go(Page.REVIEW)
    }
}
