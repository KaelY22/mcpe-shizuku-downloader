package com.nixsys.mcpeinstaller.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.nixsys.mcpeinstaller.R
import com.nixsys.mcpeinstaller.data.AppSettings
import com.nixsys.mcpeinstaller.data.DownloadRepository
import com.nixsys.mcpeinstaller.data.LatestVersions
import com.nixsys.mcpeinstaller.data.McpeScraper
import com.nixsys.mcpeinstaller.data.ParsedQuery
import com.nixsys.mcpeinstaller.data.ReleaseChannel
import com.nixsys.mcpeinstaller.databinding.ActivityMainBinding
import com.nixsys.mcpeinstaller.service.DownloadForegroundService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private var latestVersions = LatestVersions(null, null)
    private var selectedVariant: Int = 1
    private var lastSelectedQuery: ParsedQuery? = null
    private var hasResumableTask = false
    private var isCheckingVersions = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applySystemInsets()
        if (!DownloadForegroundService.state.value.isRunning) DownloadRepository.recoverInterrupted(this)
        hasResumableTask = hasPausedTask()
        setupToolbar()
        setupSearchBar()
        setupChannelCards()
        setupWorkspaceCards()
        binding.cardSelectedVariant.setOnClickListener { showVariantChooserForLastChannel() }
        binding.btnCancelDownload.setOnClickListener {
            DownloadForegroundService.sendAction(this, DownloadForegroundService.ACTION_CANCEL)
        }
        binding.btnResumeDownload.setOnClickListener { resumeLastTask() }
        binding.btnCheckUpdatesCard.setOnClickListener { checkLatestVersions() }
        observeServiceState()
        selectedVariant = AppSettings.getVariant(this)
        updateVariantLabel()
        if (DownloadRepository.queuedCount(this) > 0) DownloadForegroundService.startQueueService(this)
        requestNotificationsIfNeeded()
        if (AppSettings.isAutoCheckStartup(this)) checkLatestVersions()
        else updateUpdateCardState()
    }

    override fun onResume() {
        super.onResume()
        selectedVariant = AppSettings.getVariant(this)
        updateVariantLabel()
        hasResumableTask = hasPausedTask()
        DownloadForegroundService.sendAction(this, DownloadForegroundService.ACTION_REFRESH_CACHE)
        updateUpdateCardState()
    }

    private fun applySystemInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.mainContainer) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    private fun setupToolbar() {
        binding.toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_check_updates -> { checkLatestVersions(); true }
                R.id.action_settings -> { startActivity(Intent(this, SettingsActivity::class.java)); true }
                R.id.action_downloads -> { startActivity(Intent(this, DownloadsActivity::class.java)); true }
                R.id.action_logs -> { startActivity(Intent(this, LogsActivity::class.java)); true }
                else -> false
            }
        }
    }

    private fun setupSearchBar() {
        binding.searchBar.setOnClickListener { showSearchDialog() }
    }

    private fun setupWorkspaceCards() {
        binding.cardDownloads.setOnClickListener { startActivity(Intent(this, DownloadsActivity::class.java)) }
        binding.cardLogs.setOnClickListener { startActivity(Intent(this, LogsActivity::class.java)) }
    }

    private fun setupChannelCards() {
        binding.cardRelease.setOnClickListener {
            val version = latestVersions.latestRelease
            if (version == null) checkLatestVersions()
            else openVariantDialog(ParsedQuery(ReleaseChannel.RELEASE, version), "Última Release")
        }
        binding.cardBeta.setOnClickListener {
            val version = latestVersions.latestBeta
            if (version == null) checkLatestVersions()
            else openVariantDialog(ParsedQuery(ReleaseChannel.BETA, version), "Última Beta")
        }
    }

    private fun showSearchDialog() {
        val input = EditText(this).apply {
            hint = "release 26.70 · beta 27.0.20 · r:26.70"
            setSingleLine(true)
            setPadding(dp(18), dp(14), dp(18), dp(14))
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Buscar versión")
            .setMessage("Puedes escribir Release, Beta o el prefijo r:/b:.")
            .setView(input)
            .setPositiveButton("Continuar") { _, _ ->
                val normalized = normalizeSearchToInternal(input.text.toString())
                VariantPresentation.resolveInput(normalized, latestVersions).fold(
                    onSuccess = { openVariantDialog(it, "Búsqueda manual") },
                    onFailure = { Toast.makeText(this, it.message, Toast.LENGTH_LONG).show() }
                )
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun normalizeSearchToInternal(raw: String): String {
        val trimmed = raw.trim()
        val version = { text: String -> VariantPresentation.normalizeVersion(text.substringAfter(' ')) }
        return when {
            trimmed.startsWith("release ", true) -> "r:${version(trimmed)}"
            trimmed.startsWith("beta ", true) -> "b:${version(trimmed)}"
            trimmed.startsWith("r:") || trimmed.startsWith("b:") ->
                trimmed.take(2) + VariantPresentation.normalizeVersion(trimmed.drop(2))
            else -> VariantPresentation.normalizeVersion(trimmed)
        }
    }

    private fun showVariantChooserForLastChannel() {
        val previous = lastSelectedQuery
        val query = when {
            previous != null && previous.channel == ReleaseChannel.BETA ->
                latestVersions.latestBeta?.let { ParsedQuery(ReleaseChannel.BETA, it) } ?: previous
            previous != null ->
                latestVersions.latestRelease?.let { ParsedQuery(ReleaseChannel.RELEASE, it) } ?: previous
            latestVersions.latestRelease != null -> ParsedQuery(ReleaseChannel.RELEASE, latestVersions.latestRelease!!)
            latestVersions.latestBeta != null -> ParsedQuery(ReleaseChannel.BETA, latestVersions.latestBeta!!)
            else -> {
                showSearchDialog()
                return
            }
        }
        openVariantDialog(query, "Seleccionar variante")
    }

    private fun resumeLastTask() {
        val resumable = DownloadRepository.getAll(this).firstOrNull {
            it.status == DownloadRepository.PAUSED || it.status == DownloadRepository.CANCELLED
        }
        if (resumable != null) {
            DownloadRepository.requeue(this, resumable.id)
            hasResumableTask = false
            DownloadForegroundService.startQueueService(this)
            return
        }
        val pending = DownloadForegroundService.state.value.pendingQuery ?: return
        enqueueTask(pending, selectedVariant)
    }

    private fun hasPausedTask(): Boolean = DownloadRepository.getAll(this).any { it.status == DownloadRepository.PAUSED }

    private fun openVariantDialog(query: ParsedQuery, sourceLabel: String) {
        lastSelectedQuery = query
        val dialogView = layoutInflater.inflate(R.layout.dialog_variant_picker, null)
        val tvTitle = dialogView.findViewById<TextView>(R.id.tvDialogTitle)
        val tvSubtitle = dialogView.findViewById<TextView>(R.id.tvDialogSubtitle)
        val tvDetails = dialogView.findViewById<TextView>(R.id.tvDialogDetails)
        val recycler = dialogView.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.rvVariants)
        val confirm = dialogView.findViewById<MaterialButton>(R.id.btnConfirmDialogDownload)

        tvTitle.text = "${query.channel.label} · ${query.version}"
        tvSubtitle.text = sourceLabel
        tvDetails.text = "Consultando información de la versión…"
        var currentSelection = selectedVariant
        val adapter = VariantAdapter((1..9).toList(), currentSelection - 1) { currentSelection = it }
        recycler.layoutManager = LinearLayoutManager(this)
        recycler.adapter = adapter

        val dialog = MaterialAlertDialogBuilder(this).setView(dialogView).create()
        confirm.text = if (DownloadForegroundService.state.value.isRunning) "Añadir a la cola" else "Descargar e instalar"
        confirm.setOnClickListener {
            selectedVariant = currentSelection
            AppSettings.setVariant(this, currentSelection)
            updateVariantLabel()
            dialog.dismiss()
            enqueueTask(query, currentSelection)
        }
        dialog.show()

        lifecycleScope.launch {
            McpeScraper.fetchVersionDetails(query).fold(
                onSuccess = { detail ->
                    if (dialog.isShowing) tvDetails.text = "${detail.title}\n${detail.description}"
                },
                onFailure = {
                    if (dialog.isShowing) tvDetails.text = "${query.channel.label} de Minecraft Bedrock · ${query.version}\nOrigen: mcpelife.com"
                }
            )
        }
    }

    private fun enqueueTask(query: ParsedQuery, variant: Int) {
        val taskId = DownloadForegroundService.startTask(this, query, variant)
        val message = if (DownloadForegroundService.state.value.isRunning) {
            "Tarea añadida a la cola (#$taskId)"
        } else {
            "Descarga añadida (#$taskId)"
        }
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun requestNotificationsIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            if (!granted) ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
        }
    }

    private fun checkLatestVersions() {
        if (isCheckingVersions) return
        isCheckingVersions = true
        binding.btnCheckUpdatesCard.isEnabled = false
        binding.btnCheckUpdatesCard.text = "Buscando…"
        lifecycleScope.launch {
            try {
                McpeScraper.fetchLatestVersions().fold(
                    onSuccess = { latest ->
                        latestVersions = latest
                        binding.tvReleaseVersion.text = latest.latestRelease ?: "No disponible"
                        binding.tvBetaVersion.text = latest.latestBeta ?: "No disponible"
                        updateUpdateCardState()
                    },
                    onFailure = { failure ->
                        binding.tvUpdateStatusTitle.text = "No se pudo consultar el catálogo"
                        binding.tvUpdateStatusDesc.text = failure.message ?: "Comprueba tu conexión e inténtalo de nuevo."
                        binding.cardUpdateStatus.strokeColor = ContextCompat.getColor(this@MainActivity, R.color.mcpe_warn)
                    }
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } finally {
                isCheckingVersions = false
                binding.btnCheckUpdatesCard.isEnabled = true
                binding.btnCheckUpdatesCard.text = "Revisar"
            }
        }
    }

    private fun updateUpdateCardState() {
        val installed = getInstalledMinecraftVersion()
        val latest = latestVersions.latestRelease
        binding.tvReleaseVersion.text = latest ?: "---"
        binding.tvBetaVersion.text = latestVersions.latestBeta ?: "---"
        when {
            installed == null -> {
                binding.tvUpdateStatusTitle.text = "Minecraft no detectado"
                binding.tvUpdateStatusDesc.text = "No se encontró el paquete com.mojang.minecraftpe."
                binding.cardUpdateStatus.strokeColor = ContextCompat.getColor(this, R.color.mcpe_stroke)
                binding.cardUpdateStatus.setCardBackgroundColor(ContextCompat.getColor(this, R.color.mcpe_surface))
            }
            latest == null -> {
                binding.tvUpdateStatusTitle.text = "Minecraft instalado · catálogo pendiente"
                binding.tvUpdateStatusDesc.text = "Instalada: $installed. Comprueba las versiones para comparar."
            }
            (normalizeInstalledVersion(installed) == latest || normalizeInstalledVersion(installed).startsWith("$latest.")) -> {
                binding.tvUpdateStatusTitle.text = "Versión instalada detectada"
                binding.tvUpdateStatusDesc.text = "Instalada: $installed · Release más reciente: $latest"
                binding.cardUpdateStatus.strokeColor = ContextCompat.getColor(this, R.color.mcpe_ok)
                binding.cardUpdateStatus.setCardBackgroundColor(ContextCompat.getColor(this, R.color.mcpe_ok_surface))
            }
            else -> {
                binding.tvUpdateStatusTitle.text = "Hay una Release más reciente"
                binding.tvUpdateStatusDesc.text = "Instalada: $installed · Última Release: $latest"
                binding.cardUpdateStatus.strokeColor = ContextCompat.getColor(this, R.color.mcpe_accent)
                binding.cardUpdateStatus.setCardBackgroundColor(ContextCompat.getColor(this, R.color.mcpe_surface))
            }
        }
    }

    private fun getInstalledMinecraftVersion(): String? = runCatching {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(MINECRAFT_PACKAGE, 0).versionName
    }.getOrNull()

    private fun normalizeInstalledVersion(version: String): String {
        val match = Regex("""^1\.(\d+(?:\.\d+)*)""").find(version)
        return match?.groupValues?.get(1) ?: version
    }

    private fun updateVariantLabel() {
        binding.tvVariantSelected.text = VariantPresentation.cleanTitle(selectedVariant)
    }

    private fun observeServiceState() {
        lifecycleScope.launch {
            DownloadForegroundService.state.collect { state ->
                val showPanel = state.isRunning || state.isCancelling || state.hasPartial || state.queuedCount > 0
                binding.downloadPanel.visibility = if (showPanel) View.VISIBLE else View.GONE
                binding.tvDownloadTitle.text = if (state.isRunning) state.mainStatus else if (state.hasPartial) "Descarga pausada" else "Cola de descargas"
                binding.progressBar.progress = state.progressPercent.coerceIn(0, 100)
                binding.tvProgressLabel.text = if (state.hasPartial && !state.isRunning) {
                    "${AppSettings.formatBytes(state.partialBytes)} guardados · puedes reanudar desde Descargas"
                } else state.progressLabel
                binding.tvQueueCount.text = "${state.queuedCount} en cola"
                val busy = isCheckingVersions || state.isRunning || state.isCancelling
                binding.progressSpinner.visibility = if (busy) View.VISIBLE else View.GONE
                binding.cardRelease.isEnabled = !isCheckingVersions
                binding.cardBeta.isEnabled = !isCheckingVersions
                binding.btnCancelDownload.isEnabled = state.isRunning && !state.isCancelling
                binding.btnResumeDownload.isEnabled = !busy && (state.hasPartial || hasResumableTask)
            }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val REQUEST_NOTIFICATIONS = 1002
        private const val MINECRAFT_PACKAGE = "com.mojang.minecraftpe"
    }
}
