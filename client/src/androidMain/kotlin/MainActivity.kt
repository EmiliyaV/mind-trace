package io.mindtrace.client

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider

class ClientViewModel : ViewModel() {
    val model = Model("http://127.0.0.1:8080")
    override fun onCleared() = model.close()
}

class MainActivity : ComponentActivity() {
    override fun onStop() {
        ViewModelProvider(this)[ClientViewModel::class.java].model.recording = false
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val model = ViewModelProvider(this)[ClientViewModel::class.java].model
        setContent {
            BackHandler(model.page != Page.LOGIN) { model.back() }
            App(model.host, model)
        }
    }
}
