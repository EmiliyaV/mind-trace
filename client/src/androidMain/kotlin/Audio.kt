package io.mindtrace.client

import android.Manifest
import android.content.pm.PackageManager
import android.media.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

@Composable
actual fun Model.audioControls() {
    val context = LocalContext.current
    fun start() {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            message = "Разрешите доступ к микрофону или выберите аудиофайл."
            return
        }
        record {
            val mono = AudioFormat.CHANNEL_IN_MONO
            val pcm = AudioFormat.ENCODING_PCM_16BIT
            val size = AudioRecord.getMinBufferSize(16000, mono, pcm)
            val mic = AudioRecord(MediaRecorder.AudioSource.MIC, 16000, mono, pcm, maxOf(6400, size))
            try {
                mic.startRecording()
                capture(this) { mic.read(it, 0, it.size) }
            } finally {
                mic.release()
            }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { start() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) loadAudio {
            val resolver = context.contentResolver
            val type = resolver.getType(uri) ?: "audio/*"
            readAudio(requireNotNull(resolver.openInputStream(uri)), type)
        }
    }
    action("Записать голос") { permission.launch(Manifest.permission.RECORD_AUDIO) }
    action("Выбрать аудиофайл") { picker.launch("audio/*") }
}
