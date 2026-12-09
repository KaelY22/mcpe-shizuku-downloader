package com.nixsys.mcpeinstaller.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.EditText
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
import com.nixsys.mcpeinstaller.data.LatestVersions
import com.nixsys.mcpeinstaller.data.McpeScraper
import com.nixsys.mcpeinstaller.data.ParsedQuery
import com.nixsys.mcpeinstaller.data.ReleaseChannel
import com.nixsys.mcpeinstaller.databinding.ActivityMainBinding
import com.nixsys.mcpeinstaller.service.DownloadForegroundService
import kotlinx.coroutines.launch
import android.widget.TextView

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
        setupToolbar()
        setupSearchBar()
        setupChannelCards()
        requestNotificationsIfNeeded()

        binding.btnCancelDownload.setOnClickListener {
            DownloadForegroundService.sendAction(this, DownloadForegroundService.ACTION_CANCEL)
        }

        binding.btnResumeDownload.setOnClickListener {
            val pending = DownloadForegroundService.state.value.pendingQuery ?: return@setOnClickListener
            enqueueTask(pending, selectedVariant, allowResume = true)
        }

        binding.btnCheckUpdatesCard.setOnClickListener {
            checkLatestVersions()
        }

        observeServiceState()

        if (AppSettings.isAutoCheckStartup(this)) {
            checkLatestVersions()
        }
    }

    override fun onResume() {
        super.onResume()
        selectedVariant = AppSettings.getVariant(this)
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
                R.id.action_check_updates -> {
                    checkLatestVersions()
                    true
                }
                R.id.action_settings -> {
                    startActivity(Intent(this, SettingsActivity::class.java))
                    true
                }
                else -> false
            }
        }
    }

    private fun setupSearchBar() {
        binding.searchBar.setOnClickListener { showSearchDialog() }
    }

    private fun showSearchDialog() {
        val input = EditText(this).apply {
            hint = "Ej: release 26.70 o beta 27.0.20"
            setPadding(48, 32, 48, 32)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Buscar versión")
            .setView(input)
            .setPositiveButton("Buscar") { _, _ ->
                val raw = input.text.toString()
                val internalQuery = normalizeSearchToInternal(raw)
                VariantPresentation.resolveInput(internalQuery, latestVersions).fold(
                    onSuccess = { parsed -> openVariantDialog(parsed, "Búsqueda") },
                    onFailure = { err -> Toast.makeText(this, err.message, Toast.LENGTH_SHORT).show() }
                )
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun normalizeSearchToInternal(raw: String): String {
        val trimmed = raw.trim()
        return when {
            trimmed.startsWith("release ", ignoreCase = true) -> "r:${trimmed.substringAfter(" ").trim()}"
            trimmed.startsWith("beta ", ignoreCase = true) -> "b:${trimmed.substringAfter(" ").trim()}"
            else -> trimmed
        }
    }

    private fun setupChannelCards() {
        binding.cardRelease.setOnClickListener {
            val ver = latestVersions.latestRelease
            if (ver == null) { checkLatestVersions(); return@setOnClickListener }
            openVariantDialog(ParsedQuery(ReleaseChannel.RELEASE, ver), "Última Release")
        }

        binding.cardBeta.setOnClickListener {
            val ver = latestVersions.latestBeta
            if (ver == null) { checkLatestVersions(); return@setOnClickListener }
            openVariantDialog(ParsedQuery(ReleaseChannel.BETA, ver), "Última Beta")
        }
    }

    private fun openVariantDialog(query: ParsedQuery, channelLabel: String) {
        if (DownloadForegroundService.state.value.isRunning) return
        
        val dialogView = layoutInflater.inflate(R.layout.dialog_variant_picker, null)
        val tvTitle = dialogView.findViewById<TextView>(R.id.tvDialogTitle)
        val tvSubtitle = dialogView.findViewById<TextView>(R.id.tvDialogSubtitle)
        val rvVariants = dialogView.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.rvVariants)
        val btnConfirm = dialogView.findViewById<MaterialButton>(R.id.btnConfirmDialogDownload)

        tvTitle.text = "$channelLabel · ${query.version}"
        tvSubtitle.text = "Canal ${if (query.channel == ReleaseChannel.BETA) "Beta" else "Release"}"

        var currentSelected = selectedVariant
        val variantsList = (1..9).toList()
        val adapter = VariantAdapter(variantsList, currentSelected - 1) { variantNum -> currentSelected = variantNum }
        
        rvVariants.layoutManager = LinearLayoutManager(this)
        rvVariants.adapter = adapter

        val dialog = MaterialAlertDialogBuilder(this)
            .setView(dialogView)
            .create()

        btnConfirm.setOnClickListener {
            selectedVariant = currentSelected
            AppSettings.setVariant(this, currentSelected)
            dialog.dismiss()
            enqueueTask(query, currentSelected, allowResume = true)
        }

        dialog.show()
    }

    private fun requestNotificationsIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1002)
            }
        }
    }

    private fun checkLatestVersions() {
        if (isCheckingVersions) return
        lifecycleScope.launch {
            isCheckingVersions = true
            binding.btnCheckUpdatesCard.isEnabled = false
            binding.btnCheckUpdatesCard.text = "Comprobando..."
            
            McpeScraper.fetchLatestVersions().fold(
                onSuccess = { latest ->
                    latestVersions = latest
                    binding.tvReleaseVersion.text = latest.latestRelease ?: "---"
                    binding.tvBetaVersion.text = latest.latestBeta ?: "---"
                    updateUpdateCardState()
                },
                onFailure = {
                    binding.tvUpdateStatusTitle.text = "Error de conexión"
                    binding.tvUpdateStatusDesc.text = "No se pudo comprobar la versión."
                    binding.cardUpdateStatus.strokeColor = Color.RED
                }
            )
            isCheckingVersions = false
            binding.btnCheckUpdatesCard.isEnabled = true
            binding.btnCheckUpdatesCard.text = "Comprobar ahora"
        }
    }

    private fun updateUpdateCardState() {
        var installedVersion = "No instalado"
        try {
            val pInfo = packageManager.getPackageInfo("com.mojang.minecraftpe", 0)
            installedVersion = pInfo.versionName ?: "Desconocida"
        } catch (_: PackageManager.NameNotFoundException) {}

        val latest = latestVersions.latestRelease
        
        if (installedVersion == "No instalado") {
            binding.tvUpdateStatusTitle.text = "Minecraft no detectado"
            binding.tvUpdateStatusDesc.text = "Instala cualquier versión para empezar."
            binding.cardUpdateStatus.strokeColor = ContextCompat.getColor(this, R.color.mcpe_stroke)
            binding.cardUpdateStatus.setCardBackgroundColor(ContextCompat.getColor(this, R.color.mcpe_surface))
        } else if (latest != null && installedVersion == latest) {
            binding.tvUpdateStatusTitle.text = "¡Estás al día!"
            binding.tvUpdateStatusDesc.text = "Tienes la última versión instalada ($installedVersion)."
            binding.cardUpdateStatus.strokeColor = ContextCompat.getColor(this, R.color.mcpe_ok)
            binding.cardUpdateStatus.setCardBackgroundColor(Color.parseColor("#1A34D399")) // Verde suave
        } else if (latest != null && installedVersion != latest) {
            binding.tvUpdateStatusTitle.text = "Actualización disponible"
            binding.tvUpdateStatusDesc.text = "Instalada: $installedVersion | Última: $latest"
            binding.cardUpdateStatus.strokeColor = Color.parseColor("#F87171") // Rojo
            binding.cardUpdateStatus.setCardBackgroundColor(Color.parseColor("#1AF87171"))
        } else {
            binding.tvUpdateStatusTitle.text = "Estado desconocido"
            binding.tvUpdateStatusDesc.text = "Comprueba las versiones de nuevo."
        }
    }

    private fun enqueueTask(query: ParsedQuery, variant: Int, allowResume: Boolean) {
        if (DownloadForegroundService.state.value.isRunning) return
        DownloadForegroundService.startTask(this, query, variant, allowResume)
    }

    private fun observeServiceState() {
        lifecycleScope.launch {
            DownloadForegroundService.state.collect { st ->
                if (st.isRunning || st.isCancelling || st.hasPartial) {
                    binding.downloadPanel.visibility = View.VISIBLE
                } else {
                    binding.downloadPanel.visibility = View.GONE
                }

                binding.tvDownloadTitle.text = if (st.isRunning) "Descargando..." else "Descarga pausada"
                binding.progressBar.progress = st.progressPercent.coerceIn(0, 100)
                
                if (st.hasPartial && !st.isRunning) {
                    binding.tvProgressLabel.text = "Pausado: ${AppSettings.formatBytes(st.partialBytes)} guardados"
                } else {
                    binding.tvProgressLabel.text = st.progressLabel
                }

                val busy = isCheckingVersions || st.isRunning || st.isCancelling
                binding.progressSpinner.visibility = if (busy) View.VISIBLE else View.GONE
                binding.cardRelease.isEnabled = !busy
                binding.cardBeta.isEnabled = !busy
                binding.btnCancelDownload.isEnabled = st.isRunning && !st.isCancelling
                binding.btnResumeDownload.isEnabled = !busy && st.hasPartial && st.pendingQuery != null
            }
        }
    }
}
