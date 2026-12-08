package com.nixsys.mcpetool.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.nixsys.mcpetool.data.AppSettings
import com.nixsys.mcpetool.databinding.ActivitySettingsBinding
import com.nixsys.mcpetool.service.DownloadForegroundService
import com.nixsys.mcpetool.shizuku.ShizukuInstaller
import rikka.shizuku.Shizuku

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding

    private val shizukuListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == REQ_SHIZUKU) {
            val ok = grantResult == PackageManager.PERMISSION_GRANTED
            binding.tvSettingsFeedback.text = if (ok) {
                "Permiso de Shizuku concedido."
            } else {
                "Permiso de Shizuku denegado."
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
        Shizuku.addRequestPermissionResultListener(shizukuListener)

        binding.cbAutoCheckStartup.isChecked = AppSettings.isAutoCheckStartup(this)
        binding.cbAutoResume.isChecked = AppSettings.isAutoResumeEnabled(this)
        binding.cbDeleteAfterInstall.isChecked = AppSettings.isDeleteApkAfterInstall(this)

        binding.cbAutoCheckStartup.setOnCheckedChangeListener { _, checked ->
            AppSettings.setAutoCheckStartup(this, checked)
            binding.tvSettingsFeedback.text = "Guardado: comprobar al abrir = $checked"
        }

        binding.cbAutoResume.setOnCheckedChangeListener { _, checked ->
            AppSettings.setAutoResumeEnabled(this, checked)
            binding.tvSettingsFeedback.text = "Guardado: reanudación automática = $checked"
        }

        binding.cbDeleteAfterInstall.setOnCheckedChangeListener { _, checked ->
            AppSettings.setDeleteApkAfterInstall(this, checked)
            binding.tvSettingsFeedback.text = "Guardado: borrar APK tras instalar = $checked"
        }

        binding.btnCheckShizukuPerm.setOnClickListener {
            if (!Shizuku.pingBinder()) {
                binding.tvSettingsFeedback.text = "Shizuku no está activo."
                return@setOnClickListener
            }
            if (ShizukuInstaller.isShizukuReady()) {
                binding.tvSettingsFeedback.text = "Shizuku ya tiene permiso concedido."
            } else {
                binding.tvSettingsFeedback.text = "Solicitando permiso de Shizuku..."
                ShizukuInstaller.requestPermissionIfNeeded(REQ_SHIZUKU)
            }
        }

        binding.btnBatterySettings.setOnClickListener {
            openBatteryAndBackgroundSettings()
        }

        binding.btnNotificationPerm.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val granted = ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
                if (granted) {
                    binding.tvSettingsFeedback.text = "Permiso de notificaciones ya concedido."
                } else {
                    ActivityCompat.requestPermissions(
                        this,
                        arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                        REQ_NOTIF
                    )
                }
            } else {
                binding.tvSettingsFeedback.text = "En esta versión de Android no se requiere permiso extra."
            }
        }

        binding.btnClearCache.setOnClickListener {
            val count = AppSettings.clearApkCache(this)
            DownloadForegroundService.sendAction(this, DownloadForegroundService.ACTION_REFRESH_CACHE)
            refreshCacheSummary()
            binding.tvSettingsFeedback.text = "Se eliminaron $count archivo(s) de caché."
        }

        refreshCacheSummary()
    }

    override fun onResume() {
        super.onResume()
        refreshCacheSummary()
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(shizukuListener)
        super.onDestroy()
    }

    private fun openBatteryAndBackgroundSettings() {
        val intents = listOf(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            },
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:$packageName")
            }
        )
        for (intent in intents) {
            try {
                startActivity(intent)
                return
            } catch (_: Throwable) {
            }
        }
    }

    private fun refreshCacheSummary() {
        val (count, bytes) = AppSettings.getCacheSummary(this)
        binding.tvCacheSummary.text = "Archivos: $count | Tamaño: ${AppSettings.formatBytes(bytes)}"
    }

    companion object {
        private const val REQ_SHIZUKU = 2001
        private const val REQ_NOTIF = 2002
    }
}
