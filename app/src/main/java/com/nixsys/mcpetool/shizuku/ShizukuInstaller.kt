package com.nixsys.mcpetool.shizuku

import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader

object ShizukuInstaller {

    fun isShizukuReady(): Boolean {
        return try {
            Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
    }

    fun hasPermission(): Boolean {
        return try {
            Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
    }

    fun requestPermissionIfNeeded(requestCode: Int) {
        try {
            if (Shizuku.pingBinder() && Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                Shizuku.requestPermission(requestCode)
            }
        } catch (_: Throwable) {
        }
    }

    suspend fun installApkViaCmd(apkFile: File): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            if (!apkFile.exists()) {
                throw IllegalStateException("No existe el APK en ${apkFile.absolutePath}")
            }
            if (!Shizuku.pingBinder()) {
                throw IllegalStateException("Shizuku no está activo (pingBinder falló)")
            }
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                throw IllegalStateException("Falta permiso de Shizuku para esta app")
            }

            // En Android 15 + Shizuku, el stream de sesión suele ser más fiable que pasar rutas privadas de app directamente a cmd package install -r
            val cmd = arrayOf("sh", "-c", "pm install -r -d '${apkFile.absolutePath}' || cmd package install -r -d '${apkFile.absolutePath}'")
            val process = Shizuku.newProcess(cmd, null, null)

            val stdout = BufferedReader(InputStreamReader(process.inputStream)).use { it.readText() }.trim()
            val stderr = BufferedReader(InputStreamReader(process.errorStream)).use { it.readText() }.trim()
            val exitCode = process.waitFor()

            val combined = listOf(stdout, stderr).filter { it.isNotBlank() }.joinToString(" | ")
            if (exitCode == 0 && combined.contains("Success", ignoreCase = true)) {
                "Instalación exitosa: $combined"
            } else {
                throw IllegalStateException("Falló instalación (exit=$exitCode): ${combined.ifBlank { "sin salida" }}")
            }
        }
    }
}
