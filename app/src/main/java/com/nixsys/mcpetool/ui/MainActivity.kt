package com.nixsys.mcpetool.ui

import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.nixsys.mcpetool.data.LatestVersions
import com.nixsys.mcpetool.data.McpeScraper
import com.nixsys.mcpetool.data.ParsedQuery
import com.nixsys.mcpetool.data.ReleaseChannel
import com.nixsys.mcpetool.data.VariantCatalog
import com.nixsys.mcpetool.databinding.ActivityMainBinding
import com.nixsys.mcpetool.shizuku.ShizukuInstaller
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var latestVersions = LatestVersions(null, null)
    private var selectedVariant: Int = 1

    private var activeJob: Job? = null
    private var pendingQuery: ParsedQuery? = null
    private var pendingApkUrl: String? = null
    private var pendingPartFile: File? = null
    private var pendingFinalFile: File? = null

    private val prefs by lazy {
        getSharedPreferences("mcpe_tool_prefs", Context.MODE_PRIVATE)
    }

    private val shizukuPermissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == SHIZUKU_REQ_CODE) {
            val granted = grantResult == PackageManager.PERMISSION_GRANTED
            debugLog("Shizuku permission callback: granted=$granted")
            updateShizukuStatus()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)

        setupVariantSpinner()
        setupDebugControls()
        updateShizukuStatus()
        ShizukuInstaller.requestPermissionIfNeeded(SHIZUKU_REQ_CODE)

        binding.btnCheckLatest.setOnClickListener {
            checkLatestVersions()
        }

        binding.btnDownloadRelease.setOnClickListener {
            val ver = latestVersions.latestRelease
            if (ver == null) {
                setMainStatus("Aún no hay Release detectada; pulsa 'Actualizar versiones'")
                debugLog("Download Release aborted: latestRelease is null")
                return@setOnClickListener
            }
            startPipeline(ParsedQuery(ReleaseChannel.RELEASE, ver), allowResume = true)
        }

        binding.btnDownloadBeta.setOnClickListener {
            val ver = latestVersions.latestBeta
            if (ver == null) {
                setMainStatus("Aún no hay Beta detectada; pulsa 'Actualizar versiones'")
                debugLog("Download Beta aborted: latestBeta is null")
                return@setOnClickListener
            }
            startPipeline(ParsedQuery(ReleaseChannel.BETA, ver), allowResume = true)
        }

        binding.btnSearchDownload.setOnClickListener {
            val raw = binding.etSearch.text?.toString().orEmpty()
            McpeScraper.parseStrictQuery(raw).fold(
                onSuccess = { parsed -> startPipeline(parsed, allowResume = true) },
                onFailure = { err ->
                    binding.etSearch.error = err.message
                    setMainStatus("Formato inválido: usa r:<ver> o b:<ver>")
                    debugLog("Query rejected: '$raw' -> ${err.message}")
                }
            )
        }

        binding.btnCancelDownload.setOnClickListener {
            debugLog("Cancel requested by user")
            activeJob?.cancel()
        }

        binding.btnResumeDownload.setOnClickListener {
            val query = pendingQuery
            if (query == null) {
                debugLog("Resume clicked with no pending query")
                return@setOnClickListener
            }
            debugLog("Resume requested for ${query.channel.prefix}:${query.version} v$selectedVariant")
            startPipeline(query, allowResume = true)
        }

        checkLatestVersions()
    }

    override fun onDestroy() {
        super.onDestroy()
        activeJob?.cancel()
        Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
    }

    private fun setupDebugControls() {
        binding.btnToggleDebug.setOnClickListener {
            val isVisible = binding.debugSection.visibility == View.VISIBLE
            binding.debugSection.visibility = if (isVisible) View.GONE else View.VISIBLE
            binding.btnToggleDebug.text = if (isVisible) "Mostrar Log Debug" else "Ocultar Log Debug"
        }
        binding.btnClearDebug.setOnClickListener {
            binding.tvDebugLog.text = ""
        }
    }

    private fun setupVariantSpinner() {
        selectedVariant = prefs.getInt(KEY_LAST_VARIANT, 1).coerceIn(1, 9)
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
                prefs.edit().putInt(KEY_LAST_VARIANT, chosen).apply()
                updateShizukuStatus()
                refreshResumeAvailability()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    private fun updateShizukuStatus() {
        val ready = ShizukuInstaller.isShizukuReady()
        val shizukuText = if (ready) "Shizuku listo" else "Shizuku NO listo"
        setMainStatus("$shizukuText | Variante $selectedVariant")
    }

    private fun setMainStatus(text: String) {
        binding.tvStatus.text = text
    }

    private fun checkLatestVersions() {
        if (activeJob?.isActive == true) return
        activeJob = lifecycleScope.launch {
            setBusyState(busy = true)
            setMainStatus("Comprobando versiones en mcpelife.com...")
            McpeScraper.fetchLatestVersions(::debugLog).fold(
                onSuccess = { latest ->
                    latestVersions = latest
                    binding.tvLatestInfo.text =
                        "Release: ${latest.latestRelease ?: "?"} | Beta: ${latest.latestBeta ?: "?"}"
                    updateShizukuStatus()
                },
                onFailure = { err ->
                    setMainStatus("Error al consultar versiones")
                    debugLog("fetchLatestVersions error: ${err.message}")
                }
            )
            setBusyState(busy = false)
            refreshResumeAvailability()
        }
    }

    private fun startPipeline(query: ParsedQuery, allowResume: Boolean) {
        if (activeJob?.isActive == true) return

        val dlDir = File(cacheDir, "apks").apply { mkdirs() }
        val baseName = "mcpe_${query.channel.prefix}_${query.version}_v$selectedVariant"
        val partFile = File(dlDir, "$baseName.apk.part")
        val finalFile = File(dlDir, "$baseName.apk")

        pendingQuery = query
        pendingPartFile = partFile
        pendingFinalFile = finalFile

        activeJob = lifecycleScope.launch {
            setBusyState(busy = true)
            val existingPart = if (allowResume && partFile.exists()) partFile.length() else 0L
            if (existingPart > 0L) {
                binding.tvProgressLabel.text = "Reanudando desde ${formatMb(existingPart)}..."
            } else {
                binding.progressBar.progress = 0
                binding.tvProgressLabel.text = "Preparando descarga..."
            }

            if (!ShizukuInstaller.isShizukuReady()) {
                ShizukuInstaller.requestPermissionIfNeeded(SHIZUKU_REQ_CODE)
                debugLog("Warning: Shizuku not ready before starting pipeline")
            }

            setMainStatus("Resolviendo enlace para ${query.channel.prefix}:${query.version} (v$selectedVariant)...")
            val resolvedUrl = if (allowResume && pendingApkUrl != null) {
                pendingApkUrl!!
            } else {
                McpeScraper.resolveApkUrl(query, selectedVariant, ::debugLog).getOrElse { err ->
                    setMainStatus("No se pudo obtener el enlace del APK")
                    debugLog("resolveApkUrl error: ${err.message}")
                    setBusyState(busy = false)
                    refreshResumeAvailability()
                    return@launch
                }
            }
            pendingApkUrl = resolvedUrl

            setMainStatus("Descargando ${query.channel.prefix}:${query.version} (v$selectedVariant)...")
            val dlResult = McpeScraper.downloadApk(
                apkUrl = resolvedUrl,
                partFile = partFile,
                finalFile = finalFile,
                allowResume = allowResume,
                onDebug = ::debugLog,
                onProgress = { prog ->
                    runOnUiThread {
                        if (prog.percent >= 0) {
                            binding.progressBar.progress = prog.percent
                        }
                        val totalStr = if (prog.totalBytes > 0L) formatMb(prog.totalBytes) else "?"
                        val pctStr = if (prog.percent >= 0) "${prog.percent}%" else "..."
                        val tag = if (prog.resumed) " [reanudado]" else ""
                        binding.tvProgressLabel.text =
                            "Descargando$tag: ${formatMb(prog.downloadedBytes)} / $totalStr ($pctStr)"
                    }
                }
            )

            val apkFile = dlResult.getOrElse { err ->
                val wasCancelled = activeJob?.isCancelled == true ||
                    err is kotlinx.coroutines.CancellationException
                if (wasCancelled) {
                    val partialLen = if (partFile.exists()) partFile.length() else 0L
                    setMainStatus("Descarga cancelada (${formatMb(partialLen)} guardados)")
                    binding.tvProgressLabel.text = "Pausado en ${formatMb(partialLen)}"
                } else {
                    setMainStatus("Error en descarga: ${err.message}")
                    binding.tvProgressLabel.text = "Descarga fallida"
                }
                setBusyState(busy = false)
                refreshResumeAvailability()
                return@launch
            }

            pendingApkUrl = null
            binding.progressBar.progress = 100
            binding.tvProgressLabel.text = "Descarga completa (${formatMb(apkFile.length())})"
            setMainStatus("Instalando vía Shizuku...")
            debugLog("Starting Shizuku install for ${apkFile.absolutePath}")

            ShizukuInstaller.installApkViaCmd(apkFile).fold(
                onSuccess = { msg ->
                    setMainStatus("Instalación completada")
                    debugLog("Shizuku success: $msg")
                },
                onFailure = { err ->
                    setMainStatus("Falló la instalación vía Shizuku")
                    debugLog("Shizuku error: ${err.message}")
                }
            )

            setBusyState(busy = false)
            refreshResumeAvailability()
        }
    }

    private fun refreshResumeAvailability() {
        val part = pendingPartFile
        val hasPartial = part != null && part.exists() && part.length() > 0L && activeJob?.isActive != true
        binding.btnResumeDownload.isEnabled = hasPartial
        if (hasPartial && part != null) {
            binding.tvProgressLabel.text = "Parcial disponible: ${formatMb(part.length())} (listo para reanudar)"
        }
    }

    private fun setBusyState(busy: Boolean) {
        binding.btnCheckLatest.isEnabled = !busy
        binding.btnDownloadRelease.isEnabled = !busy
        binding.btnDownloadBeta.isEnabled = !busy
        binding.btnSearchDownload.isEnabled = !busy
        binding.spVariant.isEnabled = !busy
        binding.btnCancelDownload.isEnabled = busy
        if (busy) {
            binding.btnResumeDownload.isEnabled = false
        }
    }

    private fun formatMb(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return String.format(Locale.US, "%.1f MB", mb)
    }

    private fun debugLog(line: String) {
        runOnUiThread {
            val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
            val prev = binding.tvDebugLog.text?.toString().orEmpty()
            val next = if (prev.isBlank()) "[$stamp] $line" else "$prev\n[$stamp] $line"
            binding.tvDebugLog.text = next
        }
    }

    companion object {
        private const val SHIZUKU_REQ_CODE = 1001
        private const val KEY_LAST_VARIANT = "last_variant"
    }
}
