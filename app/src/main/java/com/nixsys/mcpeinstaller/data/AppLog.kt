package com.nixsys.mcpeinstaller.data

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object AppLog {
    private const val FILE_NAME = "mcpe-installer.log"
    private const val MAX_BYTES = 1024L * 1024L

    @Synchronized
    fun append(context: Context, message: String) {
        runCatching {
            val file = logFile(context)
            file.parentFile?.mkdirs()
            if (file.exists() && file.length() > MAX_BYTES) {
                val tail = file.readLines().takeLast(1200).joinToString("\n", postfix = "\n")
                file.writeText(tail)
            }
            val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            file.appendText("[$stamp] $message\n")
        }
    }

    @Synchronized
    fun read(context: Context, maxLines: Int = 1000): String {
        val file = logFile(context)
        if (!file.exists()) return "Todavía no hay registros."
        return runCatching { file.readLines().takeLast(maxLines.coerceIn(1, 5000)).joinToString("\n") }
            .getOrElse { "No se pudieron leer los registros: ${it.message}" }
    }

    @Synchronized
    fun clear(context: Context) {
        runCatching { logFile(context).delete() }
    }

    private fun logFile(context: Context): File = File(context.filesDir, "logs/$FILE_NAME")
}
