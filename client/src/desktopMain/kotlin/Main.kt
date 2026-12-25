package io.mindtrace.client

import androidx.compose.ui.window.*
import androidx.compose.ui.unit.dp

fun main() = application {
    Window(onCloseRequest = ::exitApplication, title = "Mind Trace",
        state = rememberWindowState(width = 940.dp, height = 780.dp)) {
        App(System.getProperty("mindTraceApi", "http://127.0.0.1:8080"))
    }
}
