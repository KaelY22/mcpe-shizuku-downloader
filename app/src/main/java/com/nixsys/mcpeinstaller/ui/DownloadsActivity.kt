package com.nixsys.mcpeinstaller.ui

import android.os.Bundle
import android.content.Intent
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.Lifecycle
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.nixsys.mcpeinstaller.R
import com.nixsys.mcpeinstaller.data.AppSettings
import com.nixsys.mcpeinstaller.data.DownloadRecord
import com.nixsys.mcpeinstaller.data.DownloadRepository
import com.nixsys.mcpeinstaller.databinding.ActivityDownloadsBinding
import com.nixsys.mcpeinstaller.service.DownloadForegroundService
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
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
            Toast.makeText(this, "Se eliminaron $removed registros", Toast.LENGTH_SHORT).show()
            render()
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                DownloadForegroundService.state
                    .distinctUntilChanged { old, new ->
                        old.isRunning == new.isRunning && old.queuedCount == new.queuedCount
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
        val queue = records.filter { it.status == DownloadRepository.QUEUED }.sortedBy { it.createdAt }
        val history = records.filter { it.status != DownloadRepository.QUEUED }
        binding.tvQueueSummary.text = if (queue.size == 1) "1 tarea pendiente" else "${queue.size} tareas pendientes"
        binding.tvHistorySummary.text = "${history.size} elementos registrados"
        binding.queueContainer.removeAllViews()
        binding.historyContainer.removeAllViews()
        if (queue.isEmpty()) addEmpty(binding.queueContainer, "La cola está vacía. Las nuevas descargas aparecerán aquí.")
        else queue.forEach { addRecordCard(binding.queueContainer, it, inQueue = true) }
        if (history.isEmpty()) addEmpty(binding.historyContainer, "Todavía no hay descargas ni instalaciones registradas.")
        else history.forEach { addRecordCard(binding.historyContainer, it, inQueue = false) }
    }

    private fun addEmpty(parent: LinearLayout, message: String) {
        val text = TextView(this).apply {
            text = message
            textSize = 13f
            setTextColor(ContextCompat.getColor(this@DownloadsActivity, R.color.mcpe_text_secondary))
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        parent.addView(text)
    }

    private fun addRecordCard(parent: LinearLayout, record: DownloadRecord, inQueue: Boolean) {
        val card = MaterialCardView(this).apply {
            radius = dp(18).toFloat()
            cardElevation = 0f
            setCardBackgroundColor(ContextCompat.getColor(this@DownloadsActivity, R.color.mcpe_surface))
            strokeWidth = dp(1)
            strokeColor = ContextCompat.getColor(this@DownloadsActivity, R.color.mcpe_stroke)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val title = TextView(this).apply {
            text = record.displayVersion
            textSize = 14f
            setTextColor(ContextCompat.getColor(this@DownloadsActivity, R.color.mcpe_text_primary))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val state = TextView(this).apply {
            text = statusLabel(record.status)
            textSize = 12f
            setTextColor(ContextCompat.getColor(this@DownloadsActivity, if (record.status == DownloadRepository.COMPLETED) R.color.mcpe_ok else R.color.mcpe_text_secondary))
            setPadding(0, dp(5), 0, 0)
        }
        val detail = TextView(this).apply {
            val downloaded = when {
                record.downloadedBytes <= 0L -> null
                record.totalBytes > 0L -> "${AppSettings.formatBytes(record.downloadedBytes)} / ${AppSettings.formatBytes(record.totalBytes)}"
                else -> AppSettings.formatBytes(record.downloadedBytes)
            }
            val timestamp = SimpleDateFormat("dd MMM yyyy · HH:mm", Locale.getDefault()).format(Date(record.createdAt))
            text = listOfNotNull(timestamp, downloaded, record.error?.takeIf { it.isNotBlank() }).joinToString(" · ")
            textSize = 11f
            setTextColor(ContextCompat.getColor(this@DownloadsActivity, R.color.mcpe_text_secondary))
            if (text.isNotBlank()) setPadding(0, dp(4), 0, 0)
        }
        content.addView(title)
        content.addView(state)
        if (detail.text.isNotBlank()) content.addView(detail)

        if (record.status == DownloadRepository.INSTALLER_OPENED && !record.apkPath.isNullOrBlank()) {
            val install = MaterialButton(this).apply {
                text = "Abrir instalador"
                isAllCaps = false
                setOnClickListener {
                    startActivity(Intent(this@DownloadsActivity, AndroidInstallActivity::class.java).apply {
                        putExtra(AndroidInstallActivity.EXTRA_APK_PATH, record.apkPath)
                    })
                }
            }
            content.addView(install)
        } else if (record.status in setOf(DownloadRepository.PAUSED, DownloadRepository.FAILED, DownloadRepository.CANCELLED)) {
            val retry = MaterialButton(this).apply {
                text = "Volver a encolar"
                isAllCaps = false
                setOnClickListener {
                    if (DownloadRepository.requeue(this@DownloadsActivity, record.id)) {
                        DownloadForegroundService.startQueueService(this@DownloadsActivity)
                        render()
                    }
                }
            }
            content.addView(retry)
        } else if (inQueue) {
            val remove = MaterialButton(this).apply {
                text = "Quitar de la cola"
                isAllCaps = false
                setOnClickListener {
                    DownloadRepository.remove(this@DownloadsActivity, record.id)
                    render()
                }
            }
            content.addView(remove)
        }
        card.addView(content)
        parent.addView(card)
    }

    private fun statusLabel(status: String): String = when (status) {
        DownloadRepository.QUEUED -> "En cola"
        DownloadRepository.DOWNLOADING -> "Descargando"
        DownloadRepository.PAUSED -> "Pausada · se puede reanudar"
        DownloadRepository.COMPLETED -> "Instalación completada"
        DownloadRepository.FAILED -> "Fallida"
        DownloadRepository.CANCELLED -> "Cancelada"
        DownloadRepository.INSTALLER_OPENED -> "APK listo · abre el instalador para confirmar"
        else -> status
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
