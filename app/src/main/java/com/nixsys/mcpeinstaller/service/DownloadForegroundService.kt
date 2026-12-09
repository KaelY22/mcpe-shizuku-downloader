package com.nixsys.mcpeinstaller.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.nixsys.mcpeinstaller.data.AppSettings
import com.nixsys.mcpeinstaller.data.McpeScraper
import com.nixsys.mcpeinstaller.data.ParsedQuery
import com.nixsys.mcpeinstaller.data.ReleaseChannel
import com.nixsys.mcpeinstaller.shizuku.ShizukuInstaller
import com.nixsys.mcpeinstaller.ui.MainActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ServiceUiState(
    val isRunning: Boolean = false,
    val isCancelling: Boolean = false,
    val mainStatus: String = "Listo",
    val progressLabel: String = "Descarga: inactiva",
    val progressPercent: Int = 0,
    val hasPartial: Boolean = false,
    val partialBytes: Long = 0L,
    val pendingQuery: ParsedQuery? = null,
    val pendingPartPath: String? = null,
    val debugLines: List<String> = emptyList()
)

class DownloadForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var currentJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val prefix = intent.getStringExtra(EXTRA_PREFIX) ?: return START_NOT_STICKY
                val version = intent.getStringExtra(EXTRA_VERSION) ?: return START_NOT_STICKY
                val variant = intent.getIntExtra(EXTRA_VARIANT, AppSettings.getVariant(this)).coerceIn(1, 9)
                val allowResume = intent.getBooleanExtra(EXTRA_ALLOW_RESUME, true)
                val channel = if (prefix == "b") ReleaseChannel.BETA else ReleaseChannel.RELEASE
                startDownloadAndInstall(ParsedQuery(channel, version), variant, allowResume)
            }
            ACTION_CANCEL -> {
                cancelCurrentDownload()
            }
            ACTION_CLEAR_LOGS -> {
                _state.value = _state.value.copy(debugLines = emptyList())
            }
            ACTION_REFRESH_CACHE -> {
                refreshPartialState()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        currentJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun cancelCurrentDownload() {
        val st = _state.value
        if (st.isRunning && !st.isCancelling) {
            appendDebug("Cancelación solicitada por el usuario")
            _state.value = st.copy(
                isCancelling = true,
                mainStatus = "Cancelando descarga..."
            )
            updateNotification("Cancelando descarga...", -1)
            currentJob?.cancel()
        }
    }

    private fun startDownloadAndInstall(query: ParsedQuery, variant: Int, allowResume: Boolean) {
        if (currentJob?.isActive == true) {
            appendDebug("Ya hay una descarga en curso; ignorando nueva solicitud")
            return
        }

        val dir = AppSettings.apkCacheDir(this)
        val baseName = "mcpe_${query.channel.prefix}_${query.version}_v$variant"
        val partFile = File(dir, "$baseName.apk.part")
        val finalFile = File(dir, "$baseName.apk")

        val sameTarget = _state.value.pendingQuery == query &&
            _state.value.pendingPartPath == partFile.absolutePath
        if (!sameTarget) {
            cachedResolvedUrl = null
        }

        val existingPart = if (allowResume && partFile.exists()) partFile.length() else 0L

        _state.value = _state.value.copy(
            isRunning = true,
            isCancelling = false,
            mainStatus = "Preparando ${query.channel.prefix}:${query.version} (v$variant)...",
            progressLabel = if (existingPart > 0L) {
                "Reanudando desde ${AppSettings.formatBytes(existingPart)}..."
            } else {
                "Preparando descarga..."
            },
            progressPercent = if (existingPart > 0L) _state.value.progressPercent else 0,
            hasPartial = existingPart > 0L,
            partialBytes = existingPart,
            pendingQuery = query,
            pendingPartPath = partFile.absolutePath
        )

        startForeground(NOTIF_ID, buildNotification("Preparando descarga...", -1))

        currentJob = serviceScope.launch {
            try {
                if (!ShizukuInstaller.isShizukuReady()) {
                    appendDebug("Aviso: Shizuku no está listo/autorizado antes de instalar")
                }

                val url = if (allowResume && cachedResolvedUrl != null && sameTarget) {
                    cachedResolvedUrl!!
                } else {
                    updateStatus("Resolviendo enlace para ${query.channel.prefix}:${query.version} (v$variant)...")
                    McpeScraper.resolveApkUrl(query, variant, ::appendDebug).getOrElse { err ->
                        updateStatus("Error resolviendo enlace: ${err.message}")
                        _state.value = _state.value.copy(progressLabel = "Error al obtener enlace")
                        return@launch
                    }
                }
                cachedResolvedUrl = url

                val maxRetries = if (AppSettings.isAutoResumeEnabled(this@DownloadForegroundService)) 5 else 2
                updateStatus("Descargando ${query.channel.prefix}:${query.version} (v$variant)...")

                val dlResult = McpeScraper.downloadApk(
                    apkUrl = url,
                    partFile = partFile,
                    finalFile = finalFile,
                    allowResume = allowResume,
                    maxRetries = maxRetries,
                    onDebug = ::appendDebug,
                    onProgress = { prog ->
                        val pct = if (prog.percent >= 0) prog.percent else 0
                        val totalStr = if (prog.totalBytes > 0L) AppSettings.formatBytes(prog.totalBytes) else "?"
                        val pctStr = if (prog.percent >= 0) "${prog.percent}%" else "..."
                        val tag = if (prog.resumed) " [reanudado]" else ""
                        val label = "Descargando$tag: ${AppSettings.formatBytes(prog.downloadedBytes)} / $totalStr ($pctStr)"

                        _state.value = _state.value.copy(
                            isRunning = true,
                            mainStatus = "Descargando ${query.channel.prefix}:${query.version} (v$variant)",
                            progressLabel = label,
                            progressPercent = pct,
                            hasPartial = partFile.exists() && partFile.length() > 0L,
                            partialBytes = if (partFile.exists()) partFile.length() else 0L
                        )
                        updateNotification(label, prog.percent)
                    }
                )

                val apkFile = dlResult.getOrElse { err ->
                    val partialLen = if (partFile.exists()) partFile.length() else 0L
                    val wasCancelled = err is CancellationException || _state.value.isCancelling
                    if (wasCancelled) {
                        updateStatus("Descarga cancelada (${AppSettings.formatBytes(partialLen)} guardados)")
                        _state.value = _state.value.copy(
                            progressLabel = if (partialLen > 0L) {
                                "Pausado en ${AppSettings.formatBytes(partialLen)}"
                            } else {
                                "Descarga cancelada"
                            },
                            hasPartial = partialLen > 0L,
                            partialBytes = partialLen
                        )
                    } else {
                        updateStatus("Error en descarga: ${err.message}")
                        _state.value = _state.value.copy(
                            progressLabel = if (partialLen > 0L) {
                                "Interrumpida en ${AppSettings.formatBytes(partialLen)}"
                            } else {
                                "Descarga fallida"
                            },
                            hasPartial = partialLen > 0L,
                            partialBytes = partialLen
                        )
                    }
                    return@launch
                }

                cachedResolvedUrl = null
                _state.value = _state.value.copy(
                    progressPercent = 100,
                    progressLabel = "Descarga completa (${AppSettings.formatBytes(apkFile.length())})",
                    hasPartial = false,
                    partialBytes = 0L
                )
                updateStatus("Instalando vía Shizuku...")
                updateNotification("Instalando vía Shizuku...", 100)
                appendDebug("Iniciando instalación Shizuku: ${apkFile.absolutePath}")

                ShizukuInstaller.installApkViaCmd(apkFile).fold(
                    onSuccess = { msg ->
                        updateStatus("Instalación completada")
                        appendDebug("Shizuku OK: $msg")
                        if (AppSettings.isDeleteApkAfterInstall(this@DownloadForegroundService)) {
                            val removed = apkFile.delete()
                            appendDebug("Limpieza post-instalación de APK: removed=$removed")
                        }
                    },
                    onFailure = { err ->
                        updateStatus("Falló la instalación vía Shizuku")
                        appendDebug("Shizuku ERROR: ${err.message}")
                    }
                )
            } finally {
                val partialLen = if (partFile.exists()) partFile.length() else 0L
                _state.value = _state.value.copy(
                    isRunning = false,
                    isCancelling = false,
                    hasPartial = partialLen > 0L,
                    partialBytes = partialLen
                )
                currentJob = null
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun refreshPartialState() {
        val partPath = _state.value.pendingPartPath
        val partFile = partPath?.let { File(it) }
        val len = if (partFile != null && partFile.exists()) partFile.length() else 0L
        _state.value = _state.value.copy(
            hasPartial = len > 0L && !_state.value.isRunning,
            partialBytes = len
        )
    }

    private fun updateStatus(status: String) {
        _state.value = _state.value.copy(mainStatus = status)
        updateNotification(status, -1)
    }

    private fun appendDebug(line: String) {
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val entry = "[$stamp] $line"
        val updated = (_state.value.debugLines + entry).takeLast(250)
        _state.value = _state.value.copy(debugLines = updated)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Descargas e instalación MCPE",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Mantiene activa la descarga de APKs en segundo plano"
            }
            mgr.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(contentText: String, progressPercent: Int): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("MCPE Tool")
            .setContentText(contentText)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)

        if (progressPercent in 0..100) {
            builder.setProgress(100, progressPercent, false)
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    private fun updateNotification(contentText: String, progressPercent: Int) {
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        mgr.notify(NOTIF_ID, buildNotification(contentText, progressPercent))
    }

    companion object {
        const val CHANNEL_ID = "mcpe_download_channel"
        const val NOTIF_ID = 2048

        const val ACTION_START = "com.nixsys.mcpeinstaller.action.START"
        const val ACTION_CANCEL = "com.nixsys.mcpeinstaller.action.CANCEL"
        const val ACTION_CLEAR_LOGS = "com.nixsys.mcpeinstaller.action.CLEAR_LOGS"
        const val ACTION_REFRESH_CACHE = "com.nixsys.mcpeinstaller.action.REFRESH_CACHE"

        const val EXTRA_PREFIX = "extra_prefix"
        const val EXTRA_VERSION = "extra_version"
        const val EXTRA_VARIANT = "extra_variant"
        const val EXTRA_ALLOW_RESUME = "extra_allow_resume"

        private var cachedResolvedUrl: String? = null

        private val _state = MutableStateFlow(ServiceUiState())
        val state: StateFlow<ServiceUiState> = _state.asStateFlow()

        fun startTask(context: Context, query: ParsedQuery, variant: Int, allowResume: Boolean) {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_PREFIX, query.channel.prefix)
                putExtra(EXTRA_VERSION, query.version)
                putExtra(EXTRA_VARIANT, variant)
                putExtra(EXTRA_ALLOW_RESUME, allowResume)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun sendAction(context: Context, actionName: String) {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = actionName
            }
            context.startService(intent)
        }
    }
}
