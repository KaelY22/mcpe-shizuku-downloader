package com.nixsys.mcpeinstaller.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File

object ApkInstaller {
    fun createAndroidInstallerIntent(context: Context, apkFile: File): Intent {
        require(apkFile.isFile && apkFile.length() > 0L) { "El archivo APK no existe o está vacío." }
        val uri: Uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun createUnknownSourcesSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    fun canInstallUnknownApps(context: Context): Boolean =
        android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O ||
            context.packageManager.canRequestPackageInstalls()

    fun openAndroidInstaller(context: Context, apkFile: File) {
        require(canInstallUnknownApps(context)) { "Android todavía no permite instalar APK desde MCPE Installer." }
        context.startActivity(createAndroidInstallerIntent(context, apkFile).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
