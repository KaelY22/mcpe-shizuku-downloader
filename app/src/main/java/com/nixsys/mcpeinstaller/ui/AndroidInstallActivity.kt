package com.nixsys.mcpeinstaller.ui

import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.nixsys.mcpeinstaller.data.ApkInstaller
import java.io.File

/** Opens the platform installer, requesting the per-app unknown-sources permission when needed. */
class AndroidInstallActivity : AppCompatActivity() {
    private var apkFile: File? = null

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        continueInstallation()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val path = savedInstanceState?.getString(STATE_APK_PATH) ?: intent.getStringExtra(EXTRA_APK_PATH)
        if (path.isNullOrBlank()) {
            Toast.makeText(this, "No se encontró la ruta del APK.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        apkFile = File(path)
        if (!ApkInstaller.canInstallUnknownApps(this)) {
            Toast.makeText(this, "Permite instalar aplicaciones desde MCPE Installer para continuar.", Toast.LENGTH_LONG).show()
            runCatching { permissionLauncher.launch(ApkInstaller.createUnknownSourcesSettingsIntent(this)) }
                .onFailure {
                    Toast.makeText(this, "No se pudieron abrir los ajustes de instalación.", Toast.LENGTH_LONG).show()
                    finish()
                }
            return
        }
        continueInstallation()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        apkFile?.absolutePath?.let { outState.putString(STATE_APK_PATH, it) }
        super.onSaveInstanceState(outState)
    }

    private fun continueInstallation() {
        val file = apkFile
        if (file == null) {
            finish()
            return
        }
        if (!ApkInstaller.canInstallUnknownApps(this)) {
            Toast.makeText(this, "Permiso no concedido. Activa la opción y vuelve a intentarlo desde Descargas.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        runCatching { ApkInstaller.openAndroidInstaller(this, file) }
            .onFailure { Toast.makeText(this, it.message ?: "No se pudo abrir el instalador.", Toast.LENGTH_LONG).show() }
        finish()
    }

    companion object {
        const val EXTRA_APK_PATH = "extra_apk_path"
        private const val STATE_APK_PATH = "state_apk_path"
    }
}
