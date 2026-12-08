package com.nixsys.mcpetool.shizuku

import android.content.pm.PackageManager
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader

object ShizukuInstaller {

    fun isShizukuReady(): Boolean {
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

    private fun getShizukuService(): IShizukuService {
        val binder: IBinder = Shizuku.getBinder()
            ?: throw IllegalStateException("Shizuku binder no disponible")
        return IShizukuService.Stub.asInterface(ShizukuBinderWrapper(binder))
    }

    private fun wrapRemoteProcess(args: Array<String>): Process {
        val service = getShizukuService()
        val remote = service.newProcess(args, null, null)
        return object : Process() {
            override fun outputStream() = ParcelFileDescriptor.AutoCloseOutputStream(remote.outputStream)
            override fun inputStream() = ParcelFileDescriptor.AutoCloseInputStream(remote.inputStream)
            override fun errorStream() = ParcelFileDescriptor.AutoCloseInputStream(remote.errorStream)
            override fun getOutputStream() = outputStream()
            override fun getInputStream() = inputStream()
            override fun getErrorStream() = errorStream()
            override fun waitFor(): Int = remote.waitFor()
            override fun exitValue(): Int = remote.exitValue()
            override fun destroy() {
                try {
                    remote.destroy()
                } catch (_: RemoteException) {
                }
            }
        }
    }

    suspend fun installApkViaCmd(apkFile: File): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            if (!apkFile.exists() || apkFile.length() <= 0L) {
                throw IllegalStateException("APK inválido o inexistente en ${apkFile.absolutePath}")
            }
            if (!Shizuku.pingBinder()) {
                throw IllegalStateException("Shizuku no está activo")
            }
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                throw IllegalStateException("Falta permiso de Shizuku para esta app")
            }

            val size = apkFile.length()
            val process = wrapRemoteProcess(arrayOf("pm", "install", "-r", "-d", "-S", size.toString()))

            FileInputStream(apkFile).use { input ->
                process.outputStream.use { out ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n == -1) break
                        out.write(buf, 0, n)
                    }
                    out.flush()
                }
            }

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
