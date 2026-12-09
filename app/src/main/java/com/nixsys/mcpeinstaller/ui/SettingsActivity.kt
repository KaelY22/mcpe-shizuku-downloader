package com.nixsys.mcpeinstaller.ui

import android.Manifest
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

        binding.swAutoCheckStartup.isChecked = AppSettings.isAutoCheckStartup(this)
        binding.swAutoResume.isChecked = AppSettings.isAutoResumeEnabled(this)
        binding.swAutoCheckStartup.setOnCheckedChangeListener { _, checked -> AppSettings.setAutoCheckStartup(this, checked) }
        binding.swAutoResume.setOnCheckedChangeListener { _, checked -> AppSettings.setAutoResumeEnabled(this, checked) }

        binding.btnCheckShizukuPerm.setOnClickListener {
            if (!Shizuku.pingBinder()) {
                binding.tvSettingsFeedback.text = "Shizuku no está activo"
                return@setOnClickListener
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                binding.tvSettingsFeedback.text = "Permiso ya concedido"
            } else {
                Shizuku.requestPermission(REQ_SHIZUKU)
            }
        }

        binding.btnBatterySettings.setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                })
            } catch (_: Throwable) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:$packageName")
                })
            }
        }

        binding.btnClearCache.setOnClickListener {
            val count = AppSettings.clearApkCache(this)
            DownloadForegroundService.sendAction(this, DownloadForegroundService.ACTION_REFRESH_CACHE)
            refreshCacheSummary()
            binding.tvSettingsFeedback.text = "Se borraron $count archivos"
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
        val alive = Shizuku.pingBinder()
        val granted = alive && runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)
        
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        val battery = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) pm.isIgnoringBatteryOptimizations(packageName) else true

        val status = when {
            !alive -> "❌ Shizuku desconectado"
            granted -> "✅ Shizuku listo"
            else -> "⚠️ Shizuku sin permiso"
        }
        val bat = if (battery) "🔋 Batería sin restricciones" else "⚡ Batería optimizada"
        binding.tvEnvStatus.text = "$status\n$bat"
    }

    private fun refreshCacheSummary() {
        val (count, bytes) = AppSettings.getCacheSummary(this)
        binding.tvCacheSummary.text = "$count archivos • ${AppSettings.formatBytes(bytes)}"
    }

    companion object {
        private const val REQ_SHIZUKU = 2001
    }
}
