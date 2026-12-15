package com.nixsys.mcpeinstaller.data

import android.content.Context
import java.io.File
import java.util.Locale

object AppSettings {
    private const val PREFS_NAME = "mcpe_tool_prefs"

    const val KEY_LAST_VARIANT = "last_variant"
    const val KEY_AUTO_CHECK_STARTUP = "auto_check_startup"
    const val KEY_AUTO_RESUME_RETRIES = "auto_resume_retries"
    const val KEY_DELETE_APK_AFTER_INSTALL = "delete_apk_after_install"
    const val KEY_INSTALL_METHOD = "install_method"

    const val INSTALL_METHOD_SHIZUKU = "shizuku"
    const val INSTALL_METHOD_ANDROID = "android"

    fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getVariant(context: Context): Int =
        prefs(context).getInt(KEY_LAST_VARIANT, 1).coerceIn(1, 9)

    fun setVariant(context: Context, variant: Int) {
        prefs(context).edit().putInt(KEY_LAST_VARIANT, variant.coerceIn(1, 9)).apply()
    }

    fun isAutoCheckStartup(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_CHECK_STARTUP, true)

    fun setAutoCheckStartup(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_CHECK_STARTUP, enabled).apply()
    }

    fun isAutoResumeEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_RESUME_RETRIES, true)

    fun setAutoResumeEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_RESUME_RETRIES, enabled).apply()
    }

    fun isDeleteApkAfterInstall(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DELETE_APK_AFTER_INSTALL, true)

    fun setDeleteApkAfterInstall(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_DELETE_APK_AFTER_INSTALL, enabled).apply()
    }

    fun getInstallMethod(context: Context): String =
        prefs(context).getString(KEY_INSTALL_METHOD, INSTALL_METHOD_SHIZUKU)
            ?.takeIf { it == INSTALL_METHOD_SHIZUKU || it == INSTALL_METHOD_ANDROID }
            ?: INSTALL_METHOD_SHIZUKU

    fun setInstallMethod(context: Context, method: String) {
        val safeMethod = if (method == INSTALL_METHOD_ANDROID) INSTALL_METHOD_ANDROID else INSTALL_METHOD_SHIZUKU
        prefs(context).edit().putString(KEY_INSTALL_METHOD, safeMethod).apply()
    }

    fun apkCacheDir(context: Context): File =
        File(context.cacheDir, "apks").apply { mkdirs() }

    fun getCacheSummary(context: Context): Pair<Int, Long> {
        val dir = apkCacheDir(context)
        val files = dir.listFiles()?.filter { it.isFile } ?: emptyList()
        val totalBytes = files.sumOf { it.length() }
        return files.size to totalBytes
    }

    fun clearApkCache(context: Context): Int {
        val dir = apkCacheDir(context)
        val files = dir.listFiles()?.filter { it.isFile } ?: emptyList()
        var deleted = 0
        for (f in files) {
            if (f.delete()) deleted++
        }
        return deleted
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 MB"
        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        val gb = mb / 1024.0
        return when {
            gb >= 1.0 -> String.format(Locale.US, "%.2f GB", gb)
            mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
            else -> String.format(Locale.US, "%.0f KB", kb)
        }
    }
}
