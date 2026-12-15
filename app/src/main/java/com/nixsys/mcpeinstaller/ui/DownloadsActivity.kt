package com.nixsys.mcpeinstaller.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.nixsys.mcpeinstaller.R
import com.nixsys.mcpeinstaller.data.AppSettings
import com.nixsys.mcpeinstaller.data.DownloadRecord
import com.nixsys.mcpeinstaller.data.DownloadRepository
import com.nixsys.mcpeinstaller.databinding.ActivityDownloadsBinding
import com.nixsys.mcpeinstaller.databinding.ItemDownloadCardBinding
import com.nixsys.mcpeinstaller.service.DownloadForegroundService
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DownloadsActivity : AppCompatActivity() {
    private lateinit var binding: ActivityDownloadsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        binding = ActivityDownloadsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.downloadsRoot) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        binding.toolbarDownloads.setNavigationOnClickListener { finish() }
        binding.btnClearHistory.setOnClickListener {
            val removed = DownloadRepository.clearFinished(this)
            val message = if (removed == 0) "No hay historial que borrar" else "$removed registros eliminados"
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            render()
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                DownloadForegroundService.state
                    .distinctUntilChanged { old, new ->
                        old.isRunning == new.isRunning &&
                            old.queuedCount == new.queuedCount &&
                            old.progressPercent == new.progressPercent
                    }
                    .collect { render() }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        val records = DownloadRepository.getAll(this)
        val active = records
            .filter { it.status == DownloadRepository.QUEUED || it.status == DownloadRepository.DOWNLOADING }
            .sortedBy { it.createdAt }
        val history = records.filter { it.status != DownloadRepository.QUEUED && it.status != DownloadRepository.DOWNLOADING }

        binding.tvQueueSummary.text = when (active.size) {
            0 -> "vacía"
            1 -> "1 tarea"
            else -> "${active.size} tareas"
        }
        binding.tvHistorySummary.text = if (history.isEmpty()) "sin registros" else "${history.size} registros"

        binding.queueContainer.removeAllViews()
        binding.historyContainer.removeAllViews()
        if (active.isEmpty()) {
            addEmpty(binding.queueContainer, "Nada en curso. Lanza una descarga desde la pantalla principal.")
        } else {
            active.forEach { binding.queueContainer.addView(buildCard(it)) }
        }
        if (history.isEmpty()) {
            addEmpty(binding.historyContainer, "Aquí se irán guardando tus descargas e instalaciones.")
        } else {
            history.forEach { binding.historyContainer.addView(buildCard(it)) }
        }
        binding.btnClearHistory.isEnabled = history.any {
            it.status == DownloadRepository.COMPLETED ||
                it.status == DownloadRepository.FAILED ||
                it.status == DownloadRepository.CANCELLED ||
                it.status == DownloadRepository.INSTALLER_OPENED
        }
    }

    private fun addEmpty(parent: LinearLayout, message: String) {
        val layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        val text = TextView(this).apply {
            text = message
            textSize = 12f
            setTextColor(ContextCompat.getColor(this@DownloadsActivity, R.color.mcpe_text_muted))
            setPadding(dp(4), dp(6), dp(4), dp(6))
        }
        parent.addView(text, layoutParams)
    }

    private fun buildCard(record: DownloadRecord): View {
        val card = ItemDownloadCardBinding.inflate(layoutInflater, null, false)
        val activity = this

        card.tvDownloadName.text = "${record.channel.label} ${record.version}"
        card.tvDownloadStatus.text = statusLabel(record.status)
        card.tvDownloadStatus.setTextColor(
            ContextCompat.getColor(this, statusColor(record.status))
        )
        card.ivDownloadState.setImageResource(
            when (record.status) {
                DownloadRepository.DOWNLOADING, DownloadRepository.QUEUED -> R.drawable.ic_download
                DownloadRepository.PAUSED -> R.drawable.ic_pause
                DownloadRepository.FAILED, DownloadRepository.CANCELLED -> R.drawable.ic_refresh
                DownloadRepository.COMPLETED -> R.drawable.ic_folder
                else -> R.drawable.ic_variant
            }
        )

        val hasTotal = record.totalBytes > 0L
        val percent = if (hasTotal) (record.downloadedBytes * 100 / record.totalBytes).toInt().coerceIn(0, 100) else 0
        card.pbDownload.progress = percent
        card.tvDownloadPercent.text = if (hasTotal) "$percent %" else "—"
        card.tvDownloadPercent.visibility = if (record.status == DownloadRepository.DOWNLOADING) View.VISIBLE else View.GONE
        card.pbDownload.visibility = if (record.status == DownloadRepository.DOWNLOADING) View.VISIBLE else View.GONE

        val sizeLabel = when {
            record.downloadedBytes <= 0L -> null
            hasTotal -> "${AppSettings.formatBytes(record.downloadedBytes)} / ${AppSettings.formatBytes(record.totalBytes)}"
            else -> AppSettings.formatBytes(record.downloadedBytes)
        }
        val timestamp = SimpleDateFormat("dd MMM · HH:mm", Locale.getDefault()).format(Date(record.createdAt))
        card.tvDownloadMeta.text = listOfNotNull(
            "variante ${record.variant}",
            sizeLabel,
            timestamp,
            record.error?.takeIf { it.isNotBlank() }
        ).joinToString(" · ")

        when {
            record.status == DownloadRepository.DOWNLOADING -> {
                card.btnDownloadSecondary.visibility = View.GONE
                card.btnDownloadPrimary.text = "Pausar"
                card.btnDownloadPrimary.setOnClickListener {
                    DownloadForegroundService.sendAction(activity, DownloadForegroundService.ACTION_CANCEL)
                }
            }
            record.status == DownloadRepository.QUEUED -> {
                card.btnDownloadSecondary.visibility = View.GONE
                card.btnDownloadPrimary.text = "Quitar de la cola"
                card.btnDownloadPrimary.setOnClickListener { removeRecord(record) }
            }
            record.status == DownloadRepository.INSTALLER_OPENED && !record.apkPath.isNullOrBlank() -> {
                card.btnDownloadSecondary.text = "Quitar"
                card.btnDownloadSecondary.setOnClickListener { removeRecord(record) }
                card.btnDownloadPrimary.text = "Abrir instalador"
                card.btnDownloadPrimary.setOnClickListener {
                    startActivity(Intent(activity, AndroidInstallActivity::class.java).apply {
                        putExtra(AndroidInstallActivity.EXTRA_APK_PATH, record.apkPath)
                    })
                }
            }
            record.status in setOf(DownloadRepository.PAUSED, DownloadRepository.FAILED, DownloadRepository.CANCELLED) -> {
                card.btnDownloadSecondary.text = "Quitar"
                card.btnDownloadSecondary.setOnClickListener { removeRecord(record) }
                card.btnDownloadPrimary.text = if (record.status == DownloadRepository.PAUSED) "Reanudar" else "Reintentar"
                card.btnDownloadPrimary.setOnClickListener {
                    if (DownloadRepository.requeue(activity, record.id)) {
                        DownloadForegroundService.startQueueService(activity)
                        render()
                    } else {
                        Toast.makeText(activity, "No se pudo reencolar la tarea", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            else -> {
                card.btnDownloadSecondary.text = "Quitar"
                card.btnDownloadSecondary.setOnClickListener { removeRecord(record) }
                card.btnDownloadPrimary.visibility = View.GONE
            }
        }
        return card.root
    }

    private fun removeRecord(record: DownloadRecord) {
        val removed = DownloadRepository.remove(this, record.id)
        if (!removed) {
            Toast.makeText(this, "Pausa la descarga antes de quitarla", Toast.LENGTH_SHORT).show()
            return
        }
        render()
    }

    private fun statusLabel(status: String): String = when (status) {
        DownloadRepository.QUEUED -> "En cola"
        DownloadRepository.DOWNLOADING -> "Descargando"
        DownloadRepository.PAUSED -> "Pausada"
        DownloadRepository.COMPLETED -> "Instalada"
        DownloadRepository.FAILED -> "Fallida"
        DownloadRepository.CANCELLED -> "Cancelada"
        DownloadRepository.INSTALLER_OPENED -> "APK listo"
        else -> status
    }

    private fun statusColor(status: String): Int = when (status) {
        DownloadRepository.COMPLETED -> R.color.mcpe_ok
        DownloadRepository.FAILED -> R.color.mcpe_danger
        DownloadRepository.DOWNLOADING, DownloadRepository.INSTALLER_OPENED -> R.color.mcpe_primary
        DownloadRepository.PAUSED, DownloadRepository.QUEUED -> R.color.mcpe_accent
        else -> R.color.mcpe_text_muted
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
