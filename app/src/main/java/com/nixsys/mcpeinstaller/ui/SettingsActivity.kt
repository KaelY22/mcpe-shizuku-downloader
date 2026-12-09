package com.nixsys.mcpeinstaller.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.nixsys.mcpeinstaller.data.AppSettings
import com.nixsys.mcpeinstaller.databinding.ActivitySettingsBinding
import com.nixsys.mcpeinstaller.service.DownloadForegroundService
import rikka.shizuku.Shizuku

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        runOnUiThread {
            refreshEnvStatus()
            binding.tvSettingsFeedback.text = "Servicio conectado."
        }
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        runOnUiThread {
            refreshEnvStatus()
            binding.tvSettingsFeedback.text = "Servicio de Shizuku desconectado."
        }
    }

    private val shizukuListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == REQ_SHIZUKU) {
            runOnUiThread {
                refreshEnvStatus()
                val ok = grantResult == PackageManager.PERMISSION_GRANTED
                binding.tvSettingsFeedback.text = if (ok) "Permiso concedido" else "Permiso denegado"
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

        // Configurar Switches
        binding.swAutoCheckStartup.isChecked = AppSettings.isAutoCheckStartup(this)
        binding.swAutoResume.isChecked = AppSettings.isAutoResumeEnabled(this)
        binding.swDeleteAfterInstall.isChecked = AppSettings.isDeleteApkAfterInstall(this)

        binding.swAutoCheckStartup.setOnCheckedChangeListener { _, checked ->
            AppSettings.setAutoCheckStartup(this, checked)
        }
        binding.swAutoResume.setOnCheckedChangeListener { _, checked ->
            AppSettings.setAutoResumeEnabled(this, checked)
        }
        binding.swDeleteAfterInstall.setOnCheckedChangeListener { _, checked ->
            AppSettings.setDeleteApkAfterInstall(this, checked)
        }

        binding.btnCheckShizukuPerm.setOnClickListener {
            val alive = Shizuku.pingBinder()
            if (!alive) {
                binding.tvSettingsFeedback.text = "Shizuku no responde."
                return@setOnClickListener
            }
            val granted = Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            if (granted) {
                binding.tvSettingsFeedback.text = "Permiso ya concedido."
            } else {
                binding.tvSettingsFeedback.text = "Solicitando permiso..."
                try {
                    Shizuku.requestPermission(REQ_SHIZUKU)
                } catch (t: Throwable) {
                    binding.tvSettingsFeedback.text = "Error: ${t.message}"
                }
            }
        }

        binding.btnBatterySettings.setOnClickListener {
            openBatteryAndBackgroundSettings()
        }

        binding.btnNotificationPerm.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
                if (granted) {
                    binding.tvSettingsFeedback.text = "Permiso ya concedido."
                } else {
                    ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
                }
            } else {
                binding.tvSettingsFeedback.text = "No se requiere en esta versión."
            }
        }

        binding.btnClearCache.setOnClickListener {
            val count = AppSettings.clearApkCache(this)
            DownloadForegroundService.sendAction(this, DownloadForegroundService.ACTION_REFRESH_CACHE)
            refreshCacheSummary()
            binding.tvSettingsFeedback.text = "Se eliminaron $count archivo(s)."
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
            } catch (_: Throwable) {}
        }
    }

    private fun refreshEnvStatus() {
        val alive = Shizuku.pingBinder()
        val shizukuGranted = alive && runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

        val pm = getSystemService(POWER_SERVICE) as PowerManager
        val ignoringBattery = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            pm.isIgnoringBatteryOptimizations(packageName)
        } else true

        val shizukuTxt = when {
            !alive -> "Desconectado"
            shizukuGranted -> "Autorizado"
            else -> "Sin permiso"
        }
        val batteryTxt = if (ignoringBattery) "Sin restricciones" else "Optimizada"
        binding.tvEnvStatus.text = "Shizuku: $shizukuTxt\nBatería: $batteryTxt"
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
