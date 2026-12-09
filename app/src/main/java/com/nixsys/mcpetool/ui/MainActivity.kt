package com.nixsys.mcpetool.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.nixsys.mcpetool.R
import com.nixsys.mcpetool.data.AppSettings
import com.nixsys.mcpetool.data.LatestVersions
import com.nixsys.mcpetool.data.McpeScraper
import com.nixsys.mcpetool.data.ParsedQuery
import com.nixsys.mcpetool.data.ReleaseChannel
import com.nixsys.mcpetool.databinding.ActivityMainBinding
import com.nixsys.mcpetool.service.DownloadForegroundService
import com.nixsys.mcpetool.shizuku.ShizukuInstaller
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var latestVersions = LatestVersions(null, null)
    private var selectedVariant: Int = 1
    private var isCheckingVersions = false
    private var offeredQuery: ParsedQuery? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applySystemInsets()
        setupToolbar()
        setupSearchBar()
        setupChannelCards()
        setupUpdateOfferCard()
        requestNotificationsIfNeeded()

        binding.btnCancelDownload.setOnClickListener {
            DownloadForegroundService.sendAction(this, DownloadForegroundService.ACTION_CANCEL)
        }

        binding.btnResumeDownload.setOnClickListener {
            val pending = DownloadForegroundService.state.value.pendingQuery ?: return@setOnClickListener
            enqueueTask(pending, selectedVariant, allowResume = true)
        }

        observeServiceState()

        if (AppSettings.isAutoCheckStartup(this)) {
            checkLatestVersions(showOffer = true)
        } else {
            refreshIdleStatus()
        }
    }

    override fun onResume() {
        super.onResume()
        selectedVariant = AppSettings.getVariant(this)
        DownloadForegroundService.sendAction(this, DownloadForegroundService.ACTION_REFRESH_CACHE)
        if (!isCheckingVersions && !DownloadForegroundService.state.value.isRunning) {
            refreshIdleStatus()
        }
    }

    private fun applySystemInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.mainContentContainer) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    private fun setupToolbar() {
        binding.toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_check_updates -> {
                    checkLatestVersions(showOffer = true)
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
        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                binding.tilSearch.error = null
                val rawText = s?.toString().orEmpty().trim()
                val normalized = normalizeSearchToInternal(rawText)
                val suggestion = VariantPresentation.suggestQuery(normalized, latestVersions)
                val alreadyHasLabel = rawText.startsWith("release ", ignoreCase = true) ||
                    rawText.startsWith("beta ", ignoreCase = true) ||
                    rawText.startsWith("r:", ignoreCase = true) ||
                    rawText.startsWith("b:", ignoreCase = true)

                if (suggestion != null && !alreadyHasLabel) {
                    val label = if (suggestion.channel == ReleaseChannel.BETA) "Beta" else "Release"
                    binding.chipSuggestVersion.visibility = View.VISIBLE
                    binding.chipSuggestVersion.text = "$label ${suggestion.version}"
                    binding.chipSuggestVersion.tag = suggestion
                } else {
                    binding.chipSuggestVersion.visibility = View.GONE
                    binding.chipSuggestVersion.tag = null
                }
            }
        })

        binding.etSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                triggerSearchDownload()
                true
            } else {
                false
            }
        }

        binding.chipPrefixRelease.setOnClickListener { applyVisualPrefix("Release ") }
        binding.chipPrefixBeta.setOnClickListener { applyVisualPrefix("Beta ") }

        binding.chipSuggestVersion.setOnClickListener {
            val sug = binding.chipSuggestVersion.tag as? ParsedQuery ?: return@setOnClickListener
            val label = if (sug.channel == ReleaseChannel.BETA) "Beta " else "Release "
            val formatted = "$label${sug.version}"
            binding.etSearch.setText(formatted)
            binding.etSearch.setSelection(formatted.length)
            binding.chipSuggestVersion.visibility = View.GONE
        }

        binding.btnSearchDownload.setOnClickListener {
            triggerSearchDownload()
        }
    }

    private fun applyVisualPrefix(visualPrefix: String) {
        val current = binding.etSearch.text?.toString().orEmpty().trim()
        val body = current
            .removePrefix("release ").removePrefix("Release ").removePrefix("RELEASE ")
            .removePrefix("beta ").removePrefix("Beta ").removePrefix("BETA ")
            .removePrefix("r:").removePrefix("R:")
            .removePrefix("b:").removePrefix("B:")
            .trim()
        val next = if (body.isEmpty()) visualPrefix else "$visualPrefix$body"
        binding.etSearch.setText(next)
        binding.etSearch.setSelection(next.length)
    }

    private fun normalizeSearchToInternal(raw: String): String {
        val trimmed = raw.trim()
        return when {
            trimmed.startsWith("release ", ignoreCase = true) ->
                "r:${trimmed.substringAfter(" ").trim()}"
            trimmed.startsWith("beta ", ignoreCase = true) ->
                "b:${trimmed.substringAfter(" ").trim()}"
            else -> trimmed
        }
    }

    private fun triggerSearchDownload() {
        val raw = binding.etSearch.text?.toString().orEmpty()
        val internalQuery = normalizeSearchToInternal(raw)
        VariantPresentation.resolveInput(internalQuery, latestVersions).fold(
            onSuccess = { parsed ->
                binding.tilSearch.error = null
                enqueueTask(parsed, selectedVariant, allowResume = true)
            },
            onFailure = { err ->
                binding.tilSearch.error = err.message
            }
        )
    }

    private fun setupChannelCards() {
        binding.cardRelease.setOnClickListener {
            val ver = latestVersions.latestRelease
            if (ver == null) {
                checkLatestVersions(showOffer = false)
                return@setOnClickListener
            }
            openVariantSheet(ParsedQuery(ReleaseChannel.RELEASE, ver), "Última Release")
        }

        binding.cardBeta.setOnClickListener {
            val ver = latestVersions.latestBeta
            if (ver == null) {
                checkLatestVersions(showOffer = false)
                return@setOnClickListener
            }
            openVariantSheet(ParsedQuery(ReleaseChannel.BETA, ver), "Última Beta")
        }
    }

    private fun openVariantSheet(query: ParsedQuery, channelLabel: String) {
        if (DownloadForegroundService.state.value.isRunning) return
        val dialog = BottomSheetDialog(this)
        val sheetView = layoutInflater.inflate(R.layout.sheet_variant_picker, null)
        dialog.setContentView(sheetView)

        val tvTitle = sheetView.findViewById<TextView>(R.id.tvSheetTitle)
        val tvSubtitle = sheetView.findViewById<TextView>(R.id.tvSheetSubtitle)
        val spinner = sheetView.findViewById<Spinner>(R.id.spSheetVariant)
        val tvDetail = sheetView.findViewById<TextView>(R.id.tvVariantDetail)
        val btnConfirm = sheetView.findViewById<MaterialButton>(R.id.btnConfirmSheetDownload)

        tvTitle.text = "$channelLabel · ${query.version}"
        tvSubtitle.text = "Canal ${if (query.channel == ReleaseChannel.BETA) "Beta" else "Release"}"

        val labels = (1..9).map { VariantPresentation.cleanTitle(it) }
        val adapter = ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, labels)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spinner.adapter = adapter

        val initialIdx = (selectedVariant - 1).coerceIn(0, 8)
        spinner.setSelection(initialIdx, false)
        tvDetail.text = VariantPresentation.cleanDescription(initialIdx + 1)

        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, v: View?, position: Int, id: Long) {
                val variantNum = position + 1
                tvDetail.text = VariantPresentation.cleanDescription(variantNum)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        btnConfirm.setOnClickListener {
            val chosen = spinner.selectedItemPosition + 1
            selectedVariant = chosen
            AppSettings.setVariant(this, chosen)
            refreshIdleStatus()
            dialog.dismiss()
            enqueueTask(query, chosen, allowResume = true)
        }

        dialog.show()
    }

    private fun setupUpdateOfferCard() {
        binding.btnInstallUpdateOffer.setOnClickListener {
            val target = offeredQuery ?: return@setOnClickListener
            binding.cardUpdateOffer.visibility = View.GONE
            enqueueTask(target, selectedVariant, allowResume = true)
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

    private fun checkLatestVersions(showOffer: Boolean) {
        if (isCheckingVersions) return
        lifecycleScope.launch {
            isCheckingVersions = true
            updateControlsEnabled()
            binding.tvStatus.text = "Comprobando versiones..."
            McpeScraper.fetchLatestVersions().fold(
                onSuccess = { latest ->
                    val prevRelease = latestVersions.latestRelease
                    val prevBeta = latestVersions.latestBeta
                    latestVersions = latest
                    binding.tvReleaseVersion.text = latest.latestRelease ?: "No disponible"
                    binding.tvBetaVersion.text = latest.latestBeta ?: "No disponible"

                    if (showOffer) {
                        val candidate: ParsedQuery? = when {
                            latest.latestRelease != null && latest.latestRelease != prevRelease && prevRelease != null ->
                                ParsedQuery(ReleaseChannel.RELEASE, latest.latestRelease)
                            latest.latestBeta != null && latest.latestBeta != prevBeta && prevBeta != null ->
                                ParsedQuery(ReleaseChannel.BETA, latest.latestBeta)
                            latest.latestRelease != null ->
                                ParsedQuery(ReleaseChannel.RELEASE, latest.latestRelease)
                            latest.latestBeta != null ->
                                ParsedQuery(ReleaseChannel.BETA, latest.latestBeta)
                            else -> null
                        }
                        if (candidate != null) {
                            offeredQuery = candidate
                            val tipo = if (candidate.channel == ReleaseChannel.BETA) "Beta" else "Release"
                            binding.tvUpdateTitle.text = "$tipo ${candidate.version} disponible"
                            binding.tvUpdateSubtitle.text = "Lista para descargar e instalar con ${VariantPresentation.cleanTitle(selectedVariant)}"
                            binding.cardUpdateOffer.visibility = View.VISIBLE
                        }
                    }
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

    private fun enqueueTask(query: ParsedQuery, variant: Int, allowResume: Boolean) {
        if (DownloadForegroundService.state.value.isRunning) return
        DownloadForegroundService.startTask(this, query, variant, allowResume)
    }

    private fun observeServiceState() {
        lifecycleScope.launch {
            DownloadForegroundService.state.collect { st ->
                if (st.isRunning || st.isCancelling) {
                    binding.tvStatus.text = sanitizeUserStatus(st.mainStatus)
                } else if (!isCheckingVersions) {
                    val cleaned = sanitizeUserStatus(st.mainStatus)
                    binding.tvStatus.text = if (cleaned.isBlank()) idleStatusText() else cleaned
                }

                binding.progressBar.progress = st.progressPercent.coerceIn(0, 100)
                if (st.hasPartial && !st.isRunning) {
                    binding.tvProgressLabel.text =
                        "Descarga pausada: ${AppSettings.formatBytes(st.partialBytes)} guardados"
                } else {
                    binding.tvProgressLabel.text = sanitizeUserStatus(st.progressLabel)
                }

                updateControlsEnabled()
            }
        }
    }

    private fun sanitizeUserStatus(raw: String): String {
        return raw
            .replace("Shizuku OK:", "Instalación correcta:")
            .replace("binder", "servicio", ignoreCase = true)
            .replace("debug", "", ignoreCase = true)
            .trim()
    }

    private fun refreshIdleStatus() {
        if (!DownloadForegroundService.state.value.isRunning && !DownloadForegroundService.state.value.isCancelling) {
            binding.tvStatus.text = idleStatusText()
        }
        binding.tvActiveVariantSummary.text =
            "Predeterminada: ${VariantPresentation.cleanTitle(selectedVariant)}"
    }

    private fun idleStatusText(): String {
        val shizuku = if (ShizukuInstaller.isShizukuReady()) "Shizuku listo" else "Permiso de Shizuku pendiente"
        return "$shizuku · Variante $selectedVariant"
    }

    private fun updateControlsEnabled() {
        val st = DownloadForegroundService.state.value
        val busy = isCheckingVersions || st.isRunning || st.isCancelling
        binding.progressSpinner.visibility = if (busy) View.VISIBLE else View.GONE
        binding.btnSearchDownload.isEnabled = !busy
        binding.cardRelease.isEnabled = !busy
        binding.cardBeta.isEnabled = !busy
        binding.btnCancelDownload.isEnabled = st.isRunning && !st.isCancelling
        binding.btnResumeDownload.isEnabled = !busy && st.hasPartial && st.pendingQuery != null
    }

    companion object {
        private const val REQ_NOTIF = 1002
    }
}
