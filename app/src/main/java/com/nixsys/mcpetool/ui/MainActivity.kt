package com.nixsys.mcpetool.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.nixsys.mcpetool.R
import com.nixsys.mcpetool.data.AppSettings
import com.nixsys.mcpetool.data.LatestVersions
import com.nixsys.mcpetool.data.McpeScraper
import com.nixsys.mcpetool.data.ParsedQuery
import com.nixsys.mcpetool.data.ReleaseChannel
import com.nixsys.mcpetool.data.VariantCatalog
import com.nixsys.mcpetool.databinding.ActivityMainBinding
import com.nixsys.mcpetool.service.DownloadForegroundService
import com.nixsys.mcpetool.shizuku.ShizukuInstaller
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var latestVersions = LatestVersions(null, null)
    private var selectedVariant: Int = 1
    private var isCheckingVersions = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applySystemInsets()
        setupDrawer()
        setupVariantSpinner()
        setupChips()
        setupDebugSection()
        requestNotificationsIfNeeded()

        binding.btnCheckLatest.setOnClickListener {
            checkLatestVersions()
        }

        binding.btnDownloadRelease.setOnClickListener {
            val ver = latestVersions.latestRelease
            if (ver == null) {
                binding.tvStatus.text = "Aún no hay Release; pulsa 'Actualizar versiones'"
                return@setOnClickListener
            }
            enqueueTask(ParsedQuery(ReleaseChannel.RELEASE, ver), allowResume = true)
        }

        binding.btnDownloadBeta.setOnClickListener {
            val ver = latestVersions.latestBeta
            if (ver == null) {
                binding.tvStatus.text = "Aún no hay Beta; pulsa 'Actualizar versiones'"
                return@setOnClickListener
            }
            enqueueTask(ParsedQuery(ReleaseChannel.BETA, ver), allowResume = true)
        }

        binding.btnSearchDownload.setOnClickListener {
            val raw = binding.etSearch.text?.toString().orEmpty()
            McpeScraper.parseStrictQuery(raw).fold(
                onSuccess = { parsed -> enqueueTask(parsed, allowResume = true) },
                onFailure = { err ->
                    binding.etSearch.error = err.message
                    binding.tvStatus.text = "Usa formato r:<ver> o b:<ver>"
                }
            )
        }

        binding.btnCancelDownload.setOnClickListener {
            DownloadForegroundService.sendAction(this, DownloadForegroundService.ACTION_CANCEL)
        }

        binding.btnResumeDownload.setOnClickListener {
            val pending = DownloadForegroundService.state.value.pendingQuery ?: return@setOnClickListener
            enqueueTask(pending, allowResume = true)
        }

        observeServiceState()

        if (AppSettings.isAutoCheckStartup(this)) {
            checkLatestVersions()
        } else {
            refreshIdleStatus()
        }
    }

    override fun onResume() {
        super.onResume()
        selectedVariant = AppSettings.getVariant(this)
        if (binding.spVariant.selectedItemPosition != selectedVariant - 1) {
            binding.spVariant.setSelection(selectedVariant - 1, false)
        }
        DownloadForegroundService.sendAction(this, DownloadForegroundService.ACTION_REFRESH_CACHE)
        if (!isCheckingVersions && !DownloadForegroundService.state.value.isRunning) {
            refreshIdleStatus()
        }
    }

    private fun setupChips() {
        binding.chipPrefixRelease.setOnClickListener {
            val current = binding.etSearch.text?.toString().orEmpty().trim()
            val cleaned = current.removePrefix("r:").removePrefix("b:")
            val next = "r:$cleaned"
            binding.etSearch.setText(next)
            binding.etSearch.setSelection(next.length)
        }
        binding.chipPrefixBeta.setOnClickListener {
            val current = binding.etSearch.text?.toString().orEmpty().trim()
            val cleaned = current.removePrefix("r:").removePrefix("b:")
            val next = "b:$cleaned"
            binding.etSearch.setText(next)
            binding.etSearch.setSelection(next.length)
        }
    }

    private fun requestNotificationsIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    REQ_NOTIF
                )
            }
        }
    }

    private fun applySystemInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.mainContentContainer) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    private fun setupDrawer() {
        binding.toolbar.setNavigationOnClickListener {
            binding.drawerLayout.openDrawer(GravityCompat.START)
        }
        binding.navView.setNavigationItemSelectedListener { item ->
            if (item.itemId == R.id.nav_settings) {
                startActivity(Intent(this, SettingsActivity::class.java))
            }
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            true
        }
    }

    private fun setupDebugSection() {
        binding.btnToggleDebug.setOnClickListener {
            val visible = binding.debugSection.visibility == View.VISIBLE
            binding.debugSection.visibility = if (visible) View.GONE else View.VISIBLE
            binding.btnToggleDebug.text = if (visible) "Mostrar Log Debug" else "Ocultar Log Debug"
        }
        binding.btnCopyDebug.setOnClickListener {
            val text = binding.tvDebugLog.text?.toString().orEmpty()
            if (text.isBlank()) {
                Toast.makeText(this, "El log está vacío", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("MCPE Tool Log", text))
            Toast.makeText(this, "Log copiado", Toast.LENGTH_SHORT).show()
        }
        binding.btnClearDebug.setOnClickListener {
            DownloadForegroundService.sendAction(this, DownloadForegroundService.ACTION_CLEAR_LOGS)
        }
    }

    private fun setupVariantSpinner() {
        selectedVariant = AppSettings.getVariant(this)
        val items = (1..9).map { VariantCatalog.descriptions[it] ?: "Variante $it" }
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, items).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        binding.spVariant.adapter = adapter
        binding.spVariant.setSelection(selectedVariant - 1)

        binding.spVariant.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val chosen = position + 1
                selectedVariant = chosen
                AppSettings.setVariant(this@MainActivity, chosen)
                if (!isCheckingVersions && !DownloadForegroundService.state.value.isRunning) {
                    refreshIdleStatus()
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    private fun checkLatestVersions() {
        if (isCheckingVersions) return
        lifecycleScope.launch {
            isCheckingVersions = true
            updateControlsEnabled()
            binding.tvStatus.text = "Comprobando versiones..."
            McpeScraper.fetchLatestVersions().fold(
                onSuccess = { latest ->
                    latestVersions = latest
                    binding.tvLatestInfo.text =
                        "Release: ${latest.latestRelease ?: "?"} | Beta: ${latest.latestBeta ?: "?"}"
                    refreshIdleStatus()
                },
                onFailure = {
                    binding.tvStatus.text = "No se pudieron consultar versiones"
                }
            )
            isCheckingVersions = false
            updateControlsEnabled()
        }
    }

    private fun enqueueTask(query: ParsedQuery, allowResume: Boolean) {
        if (DownloadForegroundService.state.value.isRunning) return
        DownloadForegroundService.startTask(this, query, selectedVariant, allowResume)
    }

    private fun observeServiceState() {
        lifecycleScope.launch {
            DownloadForegroundService.state.collect { st ->
                if (st.isRunning || st.isCancelling) {
                    binding.tvStatus.text = st.mainStatus
                } else if (!isCheckingVersions) {
                    binding.tvStatus.text = st.mainStatus.ifBlank { idleStatusText() }
                }

                binding.progressBar.progress = st.progressPercent.coerceIn(0, 100)
                if (st.hasPartial && !st.isRunning) {
                    binding.tvProgressLabel.text =
                        "Parcial disponible: ${AppSettings.formatBytes(st.partialBytes)} (listo para reanudar)"
                } else {
                    binding.tvProgressLabel.text = st.progressLabel
                }

                binding.tvDebugLog.text = st.debugLines.joinToString("\n")
                binding.scrollDebug.post {
                    binding.scrollDebug.fullScroll(View.FOCUS_DOWN)
                }
                updateControlsEnabled()
            }
        }
    }

    private fun refreshIdleStatus() {
        if (!DownloadForegroundService.state.value.isRunning && !DownloadForegroundService.state.value.isCancelling) {
            binding.tvStatus.text = idleStatusText()
        }
    }

    private fun idleStatusText(): String {
        val shizuku = if (ShizukuInstaller.isShizukuReady()) "Shizuku listo" else "Shizuku pendiente"
        return "$shizuku | Variante $selectedVariant"
    }

    private fun updateControlsEnabled() {
        val st = DownloadForegroundService.state.value
        val busy = isCheckingVersions || st.isRunning || st.isCancelling
        binding.btnCheckLatest.isEnabled = !busy
        binding.btnDownloadRelease.isEnabled = !busy
        binding.btnDownloadBeta.isEnabled = !busy
        binding.btnSearchDownload.isEnabled = !busy
        binding.spVariant.isEnabled = !busy
        binding.btnCancelDownload.isEnabled = st.isRunning && !st.isCancelling
        binding.btnResumeDownload.isEnabled = !busy && st.hasPartial && st.pendingQuery != null
    }

    companion object {
        private const val REQ_NOTIF = 1002
    }
}
