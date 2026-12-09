package com.nixsys.mcpetool.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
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
import rikka.shizuku.Shizuku

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        runOnUiThread {
            refreshEnvStatus()
            val granted = runCatching {
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)
            binding.tvSettingsFeedback.text = if (granted) {
                "Binder conectado y permiso de Shizuku concedido."
            } else {
                "Binder conectado. Ya puedes pedir permiso de Shizuku."
            }
        }
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        runOnUiThread {
            refreshEnvStatus()
            binding.tvSettingsFeedback.text = "Binder de Shizuku desconectado."
        }
    }

    private val shizukuListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == REQ_SHIZUKU) {
            runOnUiThread {
                refreshEnvStatus()
                val ok = grantResult == PackageManager.PERMISSION_GRANTED
                binding.tvSettingsFeedback.text = if (ok) {
                    "Permiso de Shizuku concedido."
                } else {
                    "Permiso de Shizuku denegado (result=$grantResult)."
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
            val alive = Shizuku.pingBinder()
            val ver = runCatching { Shizuku.getVersion() }.getOrDefault(-1)
            if (!alive) {
                binding.tvSettingsFeedback.text =
                    "Sin binder (pingBinder=false, ver=$ver). Abre Shizuku primero."
                return@setOnClickListener
            }
            if (Shizuku.isPreV11()) {
                binding.tvSettingsFeedback.text = "Versión de Shizuku antigua (pre-v11) no soportada."
                return@setOnClickListener
            }
            val granted = Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            if (granted) {
                binding.tvSettingsFeedback.text = "Shizuku ya tiene permiso concedido (v$ver)."
            } else {
                binding.tvSettingsFeedback.text = "Solicitando permiso de Shizuku (v$ver)..."
                try {
                    Shizuku.requestPermission(REQ_SHIZUKU)
                } catch (t: Throwable) {
                    binding.tvSettingsFeedback.text = "Error al pedir permiso: ${t.javaClass.simpleName}: ${t.message}"
                }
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
            } catch (_: Throwable) {
            }
        }
    }

    private fun refreshEnvStatus() {
        val alive = Shizuku.pingBinder()
        val shizukuGranted = alive && runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val ignoringBattery = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            pm.isIgnoringBatteryOptimizations(packageName)
        } else {
            true
        }

        val shizukuTxt = when {
            !alive -> "No conectado"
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
