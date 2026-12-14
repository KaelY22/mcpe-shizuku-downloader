package com.nixsys.mcpeinstaller.ui

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.nixsys.mcpeinstaller.data.AppSettings
import com.nixsys.mcpeinstaller.databinding.ActivitySettingsBinding
import com.nixsys.mcpeinstaller.service.DownloadForegroundService
import rikka.shizuku.Shizuku

class SettingsActivity : AppCompatActivity() {
    private lateinit var binding: ActivitySettingsBinding

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        runOnUiThread { refreshEnvStatus() }
    }
    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        runOnUiThread { refreshEnvStatus() }
    }
    private val shizukuListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == REQ_SHIZUKU) {
            runOnUiThread {
                refreshEnvStatus()
                binding.tvSettingsFeedback.text = if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    "Permiso de Shizuku concedido"
                } else {
                    "Permiso de Shizuku denegado"
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.settingsRoot) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        binding.toolbarSettings.setNavigationOnClickListener { finish() }

        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
        Shizuku.addBinderDeadListener(binderDeadListener)
        Shizuku.addRequestPermissionResultListener(shizukuListener)

        binding.swAutoCheckStartup.isChecked = AppSettings.isAutoCheckStartup(this)
        binding.swAutoResume.isChecked = AppSettings.isAutoResumeEnabled(this)
        binding.swAutoCheckStartup.setOnCheckedChangeListener { _, enabled -> AppSettings.setAutoCheckStartup(this, enabled) }
        binding.swAutoResume.setOnCheckedChangeListener { _, enabled -> AppSettings.setAutoResumeEnabled(this, enabled) }

        binding.rgInstallerMethod.check(
            if (AppSettings.getInstallMethod(this) == AppSettings.INSTALL_METHOD_ANDROID) {
                binding.rbInstallAndroid.id
            } else {
                binding.rbInstallShizuku.id
            }
        )
        binding.rgInstallerMethod.setOnCheckedChangeListener { _, checkedId ->
            val method = if (checkedId == binding.rbInstallAndroid.id) {
                AppSettings.INSTALL_METHOD_ANDROID
            } else {
                AppSettings.INSTALL_METHOD_SHIZUKU
            }
            AppSettings.setInstallMethod(this, method)
            binding.tvSettingsFeedback.text = if (method == AppSettings.INSTALL_METHOD_ANDROID) {
                "Se usará el instalador del sistema Android"
            } else {
                "Se usará Shizuku para instalar"
            }
        }

        binding.btnCheckShizukuPerm.setOnClickListener {
            if (!Shizuku.pingBinder()) {
                binding.tvSettingsFeedback.text = "Shizuku no está activo"
                return@setOnClickListener
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                binding.tvSettingsFeedback.text = "El permiso ya está concedido"
            } else {
                Shizuku.requestPermission(REQ_SHIZUKU)
            }
        }

        binding.btnBatterySettings.setOnClickListener {
            val intent = try {
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                }
            } catch (_: Throwable) {
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply { data = Uri.parse("package:$packageName") }
            }
            runCatching { startActivity(intent) }.onFailure {
                binding.tvSettingsFeedback.text = "No se pudieron abrir los ajustes de batería"
            }
        }

        binding.btnClearCache.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("Limpiar caché de APK")
                .setMessage("Se eliminarán los APK y archivos parciales guardados localmente. El historial no se borrará.")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Limpiar") { _, _ ->
                    if (DownloadForegroundService.state.value.isRunning) {
                        binding.tvSettingsFeedback.text = "No puedes limpiar la caché mientras hay una descarga activa"
                    } else {
                        val count = AppSettings.clearApkCache(this)
                        DownloadForegroundService.sendAction(this, DownloadForegroundService.ACTION_REFRESH_CACHE)
                        refreshCacheSummary()
                        binding.tvSettingsFeedback.text = "Se eliminaron $count archivos de caché"
                    }
                }
                .show()
        }

        refreshCacheSummary()
        refreshEnvStatus()
    }

    override fun onResume() {
        super.onResume()
        refreshCacheSummary()
        refreshEnvStatus()
    }

    override fun onDestroy() {
        Shizuku.removeBinderReceivedListener(binderReceivedListener)
        Shizuku.removeBinderDeadListener(binderDeadListener)
        Shizuku.removeRequestPermissionResultListener(shizukuListener)
        super.onDestroy()
    }

    private fun refreshEnvStatus() {
        val binderAlive = Shizuku.pingBinder()
        val permissionGranted = binderAlive && runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        val powerManager = getSystemService(POWER_SERVICE) as PowerManager
        val batteryUnrestricted = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || powerManager.isIgnoringBatteryOptimizations(packageName)
        val installer = if (AppSettings.getInstallMethod(this) == AppSettings.INSTALL_METHOD_ANDROID) {
            "Instalación: instalador de Android"
        } else {
            "Instalación: Shizuku"
        }
        val shizuku = when {
            !binderAlive -> "Shizuku desconectado"
            permissionGranted -> "Shizuku conectado y autorizado"
            else -> "Shizuku conectado, falta permiso"
        }
        val battery = if (batteryUnrestricted) "Batería: sin restricciones" else "Batería: optimización activa"
        binding.tvEnvStatus.text = "$shizuku\n$battery\n$installer"
    }

    private fun refreshCacheSummary() {
        val (count, bytes) = AppSettings.getCacheSummary(this)
        binding.tvCacheSummary.text = "$count archivos · ${AppSettings.formatBytes(bytes)}"
    }

    companion object {
        private const val REQ_SHIZUKU = 2001
    }
}
