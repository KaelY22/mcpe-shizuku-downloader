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
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku
import java.io.File

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var latestVersions = LatestVersions(null, null)
    private var selectedVariant: Int = 1

    private val prefs by lazy {
        getSharedPreferences("mcpe_tool_prefs", Context.MODE_PRIVATE)
    }

    private val shizukuPermissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == SHIZUKU_REQ_CODE) {
            val granted = grantResult == PackageManager.PERMISSION_GRANTED
            appendLog("Permiso Shizuku: ${if (granted) "CONCEDIDO" else "DENEGADO"}")
            updateShizukuStatus()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)

        setupVariantSpinner()
        updateShizukuStatus()
        ShizukuInstaller.requestPermissionIfNeeded(SHIZUKU_REQ_CODE)

        binding.btnCheckLatest.setOnClickListener {
            checkLatestVersions()
        }

        binding.btnDownloadRelease.setOnClickListener {
            val ver = latestVersions.latestRelease
            if (ver == null) {
                appendLog("Aún no se detecta última Release. Pulsa 'Comprobar última versión'.")
                return@setOnClickListener
            }
            startPipeline(ParsedQuery(ReleaseChannel.RELEASE, ver))
        }

        binding.btnDownloadBeta.setOnClickListener {
            val ver = latestVersions.latestBeta
            if (ver == null) {
                appendLog("Aún no se detecta última Beta. Pulsa 'Comprobar última versión'.")
                return@setOnClickListener
            }
            startPipeline(ParsedQuery(ReleaseChannel.BETA, ver))
        }

        binding.btnSearchDownload.setOnClickListener {
            val raw = binding.etSearch.text?.toString().orEmpty()
            McpeScraper.parseStrictQuery(raw).fold(
                onSuccess = { parsed -> startPipeline(parsed) },
                onFailure = { err ->
                    binding.etSearch.error = err.message
                    appendLog("ERROR SINTAXIS: ${err.message}")
                }
            )
        }

        checkLatestVersions()
    }

    override fun onDestroy() {
        super.onDestroy()
        Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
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
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    private fun updateShizukuStatus() {
        val ready = ShizukuInstaller.isShizukuReady()
        binding.tvStatus.text = if (ready) {
            "Estado: Shizuku listo | Variante activa: $selectedVariant"
        } else {
            "Estado: Shizuku NO listo (revisa servicio/permiso) | Variante: $selectedVariant"
        }
    }

    private fun checkLatestVersions() {
        lifecycleScope.launch {
            binding.btnCheckLatest.isEnabled = false
            appendLog("Consultando portada de mcpelife.com...")
            McpeScraper.fetchLatestVersions().fold(
                onSuccess = { latest ->
                    latestVersions = latest
                    binding.tvLatestInfo.text =
                        "Última Release: ${latest.latestRelease ?: "no detectada"} | Última Beta: ${latest.latestBeta ?: "no detectada"}"
                    appendLog("Detectado -> Release=${latest.latestRelease}, Beta=${latest.latestBeta}")
                },
                onFailure = { err ->
                    appendLog("Error consultando portada: ${err.message}")
                }
            )
            binding.btnCheckLatest.isEnabled = true
            updateShizukuStatus()
        }
    }

    private fun startPipeline(query: ParsedQuery) {
        lifecycleScope.launch {
            setControlsEnabled(false)
            binding.progressBar.progress = 0

            if (!ShizukuInstaller.isShizukuReady()) {
                ShizukuInstaller.requestPermissionIfNeeded(SHIZUKU_REQ_CODE)
                appendLog("Aviso: Shizuku no está listo. Verifica que esté corriendo y tenga permiso.")
            }

            appendLog("Buscando enlace .apk para ${query.channel.label} ${query.version} (variante $selectedVariant)...")
            val apkUrlRes = McpeScraper.resolveApkUrl(query, selectedVariant)
            val apkUrl = apkUrlRes.getOrElse { err ->
                appendLog("Error resolviendo APK: ${err.message}")
                setControlsEnabled(true)
                return@launch
            }

            appendLog("APK encontrado: $apkUrl")
            val cacheDir = File(cacheDir, "apks").apply { mkdirs() }
            val outFile = File(cacheDir, "mcpe_${query.channel.prefix}_${query.version}_v$selectedVariant.apk")

            val dlRes = McpeScraper.downloadApk(apkUrl, outFile) { pct, _, _ ->
                runOnUiThread {
                    if (pct >= 0) binding.progressBar.progress = pct
                }
            }

            val downloadedFile = dlRes.getOrElse { err ->
                appendLog("Error descargando APK: ${err.message}")
                setControlsEnabled(true)
                return@launch
            }

            binding.progressBar.progress = 100
            appendLog("Descarga completa (${downloadedFile.length() / (1024 * 1024)} MB). Instalando vía Shizuku...")

            ShizukuInstaller.installApkViaCmd(downloadedFile).fold(
                onSuccess = { msg -> appendLog(msg) },
                onFailure = { err -> appendLog("Error en instalación Shizuku: ${err.message}") }
            )

            setControlsEnabled(true)
            updateShizukuStatus()
        }
    }

    private fun setControlsEnabled(enabled: Boolean) {
        binding.btnCheckLatest.isEnabled = enabled
        binding.btnDownloadRelease.isEnabled = enabled
        binding.btnDownloadBeta.isEnabled = enabled
        binding.btnSearchDownload.isEnabled = enabled
        binding.spVariant.isEnabled = enabled
    }

    private fun appendLog(line: String) {
        val prev = binding.tvLog.text?.toString().orEmpty()
        val next = if (prev.isBlank()) "• $line" else "$prev\n• $line"
        binding.tvLog.text = next
    }

    companion object {
        private const val SHIZUKU_REQ_CODE = 1001
        private const val KEY_LAST_VARIANT = "last_variant"
    }
}
