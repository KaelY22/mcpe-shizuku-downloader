package com.nixsys.mcpeinstaller.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.nixsys.mcpeinstaller.data.AppSettings
import com.nixsys.mcpeinstaller.databinding.ActivitySettingsBinding
import com.nixsys.mcpeinstaller.service.DownloadForegroundService
import kotlinx.coroutines.launch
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
                "Servicio conectado y permiso de Shizuku concedido."
            } else {
                "Servicio conectado. Ya puedes solicitar el permiso."
            }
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
                binding.tvSettingsFeedback.text = if (ok) {
                    "Permiso de Shizuku concedido."
                } else {
                    "Permiso de Shizuku denegado (código $grantResult)."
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
            binding.tvSettingsFeedback.text = "Comprobar al abrir: ${if (checked) "activado" else "desactivado"}"
        }

        binding.cbAutoResume.setOnCheckedChangeListener { _, checked ->
            AppSettings.setAutoResumeEnabled(this, checked)
            binding.tvSettingsFeedback.text = "Reanudación automática: ${if (checked) "activada" else "desactivada"}"
        }

        binding.cbDeleteAfterInstall.setOnCheckedChangeListener { _, checked ->
            AppSettings.setDeleteApkAfterInstall(this, checked)
            binding.tvSettingsFeedback.text = "Borrar APK tras instalar: ${if (checked) "activado" else "desactivado"}"
        }

        binding.btnCheckShizukuPerm.setOnClickListener {
            val alive = Shizuku.pingBinder()
            val ver = runCatching { Shizuku.getVersion() }.getOrDefault(-1)
            if (!alive) {
                binding.tvSettingsFeedback.text = "Shizuku no responde. Abre Shizuku primero."
                return@setOnClickListener
            }
            if (Shizuku.isPreV11()) {
                binding.tvSettingsFeedback.text = "Versión de Shizuku no compatible (requiere v11+)."
                return@setOnClickListener
            }
            val granted = Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            if (granted) {
                binding.tvSettingsFeedback.text = "Permiso de Shizuku ya concedido (v$ver)."
            } else {
                binding.tvSettingsFeedback.text = "Solicitando permiso de Shizuku..."
                try {
                    Shizuku.requestPermission(REQ_SHIZUKU)
                } catch (t: Throwable) {
                    binding.tvSettingsFeedback.text = "Error al solicitar permiso: ${t.message}"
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
                binding.tvSettingsFeedback.text = "No se requiere permiso adicional en esta versión de Android."
            }
        }

        binding.btnClearCache.setOnClickListener {
            val count = AppSettings.clearApkCache(this)
            DownloadForegroundService.sendAction(this, DownloadForegroundService.ACTION_REFRESH_CACHE)
            refreshCacheSummary()
            binding.tvSettingsFeedback.text = "Se eliminaron $count archivo(s) de caché."
        }

        setupActivityLogSection()
        refreshCacheSummary()
        refreshEnvStatus()
    }

    private fun setupActivityLogSection() {
        binding.btnToggleActivityLog.setOnClickListener {
            val visible = binding.scrollActivityLog.visibility == View.VISIBLE
            binding.scrollActivityLog.visibility = if (visible) View.GONE else View.VISIBLE
            binding.btnToggleActivityLog.text = if (visible) "Mostrar" else "Ocultar"
            if (!visible) {
                binding.scrollActivityLog.post {
                    binding.scrollActivityLog.fullScroll(View.FOCUS_DOWN)
                }
            }
        }

        binding.btnCopyActivityLog.setOnClickListener {
            val text = binding.tvActivityLog.text?.toString().orEmpty()
            if (text.isBlank()) {
                Toast.makeText(this, "No hay registro para copiar", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("MCPE Tool Registro", text))
            Toast.makeText(this, "Registro copiado", Toast.LENGTH_SHORT).show()
        }

        binding.btnClearActivityLog.setOnClickListener {
            DownloadForegroundService.sendAction(this, DownloadForegroundService.ACTION_CLEAR_LOGS)
            binding.tvSettingsFeedback.text = "Registro limpiado."
        }

        lifecycleScope.launch {
            DownloadForegroundService.state.collect { st ->
                binding.tvActivityLog.text = st.debugLines.joinToString("\n")
                if (binding.scrollActivityLog.visibility == View.VISIBLE) {
                    binding.scrollActivityLog.post {
                        binding.scrollActivityLog.fullScroll(View.FOCUS_DOWN)
                    }
                }
            }
        }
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
