package io.mindtrace.client

import androidx.compose.runtime.Composable
import java.io.File
import javax.sound.sampled.*
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

@Composable
actual fun Model.audioControls() {
    action("Записать голос") {
        record {
            val format = AudioFormat(16000f, 16, 1, true, false)
            AudioSystem.getTargetDataLine(format).use { line ->
                line.open(format)
                line.start()
                capture(this) { line.read(it, 0, it.size) }
            }
        }
    }
    action("Выбрать аудиофайл") {
        val chooser = JFileChooser()
        chooser.fileFilter = FileNameExtensionFilter("Аудио", "wav", "mp3", "m4a", "ogg", "flac", "aac")
        chooser.isAcceptAllFileFilterUsed = false
        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
            val file = chooser.selectedFile
            loadAudio {
                val type = when (val extension = file.extension.lowercase()) {
                    "m4a" -> "mp4"
                    "mp3" -> "mpeg"
                    else -> extension
                }
                readAudio(file.inputStream(), "audio/$type")
            }
        }
    }
}
