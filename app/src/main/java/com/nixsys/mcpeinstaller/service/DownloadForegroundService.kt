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
import com.nixsys.mcpeinstaller.data.ApkInstaller
import com.nixsys.mcpeinstaller.data.AppLog
import com.nixsys.mcpeinstaller.data.AppSettings
import com.nixsys.mcpeinstaller.data.DownloadRepository
import com.nixsys.mcpeinstaller.data.McpeScraper
import com.nixsys.mcpeinstaller.data.ParsedQuery
import com.nixsys.mcpeinstaller.data.ReleaseChannel
import com.nixsys.mcpeinstaller.shizuku.ShizukuInstaller
import com.nixsys.mcpeinstaller.ui.MainActivity
import com.nixsys.mcpeinstaller.ui.AndroidInstallActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

data class ServiceUiState(
    val isRunning: Boolean = false,
    val isCancelling: Boolean = false,
    val mainStatus: String = "Listo",
    val progressLabel: String = "No hay descargas activas",
    val progressPercent: Int = 0,
    val hasPartial: Boolean = false,
    val partialBytes: Long = 0L,
    val pendingQuery: ParsedQuery? = null,
    val pendingPartPath: String? = null,
    val debugLines: List<String> = emptyList(),
    val queuedCount: Int = 0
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
            ACTION_START, ACTION_PROCESS_QUEUE -> startNextQueued()
            ACTION_CANCEL -> {
                cancelCurrentDownload()
                if (currentJob?.isActive != true) stopSelf()
            }
            ACTION_CLEAR_LOGS -> {
                _state.value = _state.value.copy(debugLines = emptyList())
                AppLog.clear(this)
                if (currentJob?.isActive != true) stopSelf()
            }
            ACTION_REFRESH_CACHE -> {
                refreshPartialState()
                if (currentJob?.isActive != true) stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        currentJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun cancelCurrentDownload() {
        val st = _state.value
        if (st.isRunning && !st.isCancelling) {
            appendDebug("El usuario solicitó cancelar la descarga")
            _state.value = st.copy(isCancelling = true, mainStatus = "Cancelando descarga…")
            updateNotification("Cancelando descarga…", -1)
            currentJob?.cancel()
        }
    }

    private fun startNextQueued() {
        if (currentJob?.isActive == true) return
        val task = DownloadRepository.nextQueued(this)
        if (task == null) {
            _state.value = _state.value.copy(
                isRunning = false,
                isCancelling = false,
                queuedCount = DownloadRepository.queuedCount(this)
            )
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        val query = ParsedQuery(task.channel, task.version)
        val variant = task.variant.coerceIn(1, 9)
        val baseName = "mcpe_${query.channel.prefix}_${query.version}_v$variant"
        val cacheDir = AppSettings.apkCacheDir(this)
        val partFile = File(cacheDir, "$baseName.apk.part")
        val finalFile = File(cacheDir, "$baseName.apk")
        val existingPart = partFile.takeIf { it.exists() }?.length() ?: 0L

        DownloadRepository.updateStatus(this, task.id, DownloadRepository.DOWNLOADING)
        _state.value = _state.value.copy(
            isRunning = true,
            isCancelling = false,
            mainStatus = "Preparando ${query.channel.label} ${query.version}",
            progressLabel = if (existingPart > 0L) "Preparando reanudación…" else "Preparando descarga…",
            progressPercent = 0,
            hasPartial = existingPart > 0L,
            partialBytes = existingPart,
            pendingQuery = query,
            pendingPartPath = partFile.absolutePath,
            queuedCount = DownloadRepository.queuedCount(this)
        )

        startForeground(NOTIF_ID, buildNotification("Preparando descarga…", -1))
        appendDebug("Iniciando tarea #${task.id}: ${query.channel.label} ${query.version}, variante $variant")

        currentJob = serviceScope.launch {
            var finalStatus = DownloadRepository.FAILED
            var errorMessage: String? = null
            try {
                val url = McpeScraper.resolveApkUrl(query, variant, ::appendDebug).getOrElse {
                    throw IllegalStateException("No se pudo resolver el APK: ${it.message}", it)
                }
                updateStatus("Descargando ${query.version} · variante $variant")
                val persistThreshold = AtomicLong(0L)
                val maxRetries = if (AppSettings.isAutoResumeEnabled(this@DownloadForegroundService)) 5 else 2
                val apkFile = McpeScraper.downloadApk(
                    apkUrl = url,
                    partFile = partFile,
                    finalFile = finalFile,
                    allowResume = true,
                    maxRetries = maxRetries,
                    onDebug = ::appendDebug,
                    onProgress = { progress ->
                        val percent = progress.percent.coerceIn(0, 100).takeIf { progress.percent >= 0 } ?: 0
                        val totalLabel = if (progress.totalBytes > 0L) AppSettings.formatBytes(progress.totalBytes) else "desconocido"
                        val percentLabel = if (progress.percent >= 0) "${progress.percent}%" else "calculando…"
                        val label = "${AppSettings.formatBytes(progress.downloadedBytes)} / $totalLabel · $percentLabel"
                        _state.value = _state.value.copy(
                            isRunning = true,
                            progressLabel = label,
                            progressPercent = percent,
                            hasPartial = true,
                            partialBytes = progress.downloadedBytes
                        )
                        updateNotification(label, progress.percent)
                        val last = persistThreshold.get()
                        if (progress.downloadedBytes - last >= 2L * 1024L * 1024L) {
                            persistThreshold.set(progress.downloadedBytes)
                            DownloadRepository.updateProgress(this@DownloadForegroundService, task.id, progress.downloadedBytes, progress.totalBytes)
                        }
                    }
                ).getOrElse { throw it }

                DownloadRepository.updateProgress(this@DownloadForegroundService, task.id, apkFile.length(), apkFile.length())
                DownloadRepository.updateStatus(this@DownloadForegroundService, task.id, DownloadRepository.DOWNLOADING, apkPath = apkFile.absolutePath)
                _state.value = _state.value.copy(
                    progressPercent = 100,
                    progressLabel = "Descarga completa · ${AppSettings.formatBytes(apkFile.length())}",
                    hasPartial = false,
                    partialBytes = 0L
                )

                when (AppSettings.getInstallMethod(this@DownloadForegroundService)) {
                    AppSettings.INSTALL_METHOD_ANDROID -> {
                        updateStatus("Abriendo instalador de Android…")
                        finalStatus = DownloadRepository.INSTALLER_OPENED
                        postInstallReadyNotification(apkFile)
                        appendDebug("APK preparado para instalación con el instalador del sistema: ${apkFile.name}")
                    }
                    else -> {
                        updateStatus("Instalando mediante Shizuku…")
                        val installResult = ShizukuInstaller.installApkViaCmd(apkFile)
                        if (installResult.isSuccess) {
                            finalStatus = DownloadRepository.COMPLETED
                            appendDebug("Instalación Shizuku completada")
                            if (AppSettings.isDeleteApkAfterInstall(this@DownloadForegroundService)) {
                                appendDebug("Limpieza del APK: deleted=${apkFile.delete()}")
                            }
                        } else {
                            val reason = installResult.exceptionOrNull()?.message ?: "error desconocido"
                            errorMessage = "Shizuku no pudo instalar: $reason"
                            finalStatus = DownloadRepository.INSTALLER_OPENED
                            appendDebug("$errorMessage · el APK queda listo para el instalador del sistema")
                            postInstallReadyNotification(apkFile)
                        }
                    }
                }
                if (finalStatus == DownloadRepository.INSTALLER_OPENED) {
                    _state.value = _state.value.copy(mainStatus = "APK listo para instalar", progressLabel = "Toca la notificación para continuar")
                } else {
                    updateStatus("Instalación completada")
                }
            } catch (cancelled: CancellationException) {
                finalStatus = if (partFile.exists() && partFile.length() > 0L) DownloadRepository.PAUSED else DownloadRepository.CANCELLED
                errorMessage = if (finalStatus == DownloadRepository.PAUSED) "Descarga pausada por el usuario." else "Descarga cancelada."
                appendDebug(errorMessage!!)
                throw cancelled
            } catch (failure: Throwable) {
                finalStatus = DownloadRepository.FAILED
                errorMessage = failure.message ?: failure.javaClass.simpleName
                appendDebug("ERROR tarea #${task.id}: $errorMessage")
                _state.value = _state.value.copy(mainStatus = "Error: $errorMessage", progressLabel = "La tarea no pudo completarse")
            } finally {
                DownloadRepository.updateStatus(this@DownloadForegroundService, task.id, finalStatus, errorMessage, finalFile.takeIf { it.exists() }?.absolutePath)
                val partialLength = partFile.takeIf { it.exists() }?.length() ?: 0L
                _state.value = _state.value.copy(
                    isRunning = false,
                    isCancelling = false,
                    hasPartial = partialLength > 0L,
                    partialBytes = partialLength,
                    queuedCount = DownloadRepository.queuedCount(this@DownloadForegroundService)
                )
                currentJob = null
                if (DownloadRepository.queuedCount(this@DownloadForegroundService) > 0) {
                    startNextQueued()
                } else {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    private fun refreshPartialState() {
        val paused = DownloadRepository.getAll(this).firstOrNull { it.status == DownloadRepository.PAUSED }
        val partFile = _state.value.pendingPartPath?.let(::File) ?: paused?.let {
            val name = "mcpe_${it.channel.prefix}_${it.version}_v${it.variant}.apk.part"
            File(AppSettings.apkCacheDir(this), name)
        }
        val length = partFile?.takeIf { it.exists() }?.length() ?: 0L
        _state.value = _state.value.copy(
            hasPartial = length > 0L && !_state.value.isRunning,
            partialBytes = length,
            pendingQuery = paused?.let { ParsedQuery(it.channel, it.version) } ?: _state.value.pendingQuery,
            pendingPartPath = partFile?.absolutePath ?: _state.value.pendingPartPath,
            queuedCount = DownloadRepository.queuedCount(this)
        )
    }

    private fun updateStatus(status: String) {
        _state.value = _state.value.copy(mainStatus = status)
        updateNotification(status, -1)
        appendDebug(status)
    }

    private fun appendDebug(line: String) {
        AppLog.append(this, line)
        val updated = (_state.value.debugLines + line).takeLast(250)
        _state.value = _state.value.copy(debugLines = updated)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Descargas de MCPE Installer", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Notificaciones de descargas y procesos de instalación"
                }
            )
        }
    }


    private fun postInstallReadyNotification(apkFile: File) {
        val installIntent = Intent(this, AndroidInstallActivity::class.java).apply {
            putExtra(AndroidInstallActivity.EXTRA_APK_PATH, apkFile.absolutePath)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this, apkFile.absolutePath.hashCode(), installIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("MCPE Installer · APK listo")
            .setContentText("Toca para abrir el instalador de Android")
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setOngoing(false)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val readyNotificationId = 10_000 + (apkFile.absolutePath.hashCode() and 0x3fffffff)
        manager.notify(readyNotificationId, notification)
    }

    private fun buildNotification(contentText: String, progressPercent: Int): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("MCPE Installer")
            .setContentText(contentText)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        if (progressPercent in 0..100) builder.setProgress(100, progressPercent, false)
        else builder.setProgress(0, 0, true)
        return builder.build()
    }

    private fun updateNotification(text: String, progress: Int) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIF_ID, buildNotification(text, progress))
    }

    companion object {
        const val CHANNEL_ID = "mcpe_download_channel"
        const val NOTIF_ID = 2048
        const val ACTION_START = "com.nixsys.mcpeinstaller.action.START"
        const val ACTION_PROCESS_QUEUE = "com.nixsys.mcpeinstaller.action.PROCESS_QUEUE"
        const val ACTION_CANCEL = "com.nixsys.mcpeinstaller.action.CANCEL"
        const val ACTION_CLEAR_LOGS = "com.nixsys.mcpeinstaller.action.CLEAR_LOGS"
        const val ACTION_REFRESH_CACHE = "com.nixsys.mcpeinstaller.action.REFRESH_CACHE"

        private val _state = MutableStateFlow(ServiceUiState())
        val state: StateFlow<ServiceUiState> = _state.asStateFlow()

        fun startTask(context: Context, query: ParsedQuery, variant: Int): Long {
            val taskId = DownloadRepository.enqueue(context, query, variant)
            _state.value = _state.value.copy(queuedCount = DownloadRepository.queuedCount(context))
            startQueueService(context)
            return taskId
        }

        fun startQueueService(context: Context) {
            if (DownloadRepository.queuedCount(context) == 0) return
            val intent = Intent(context, DownloadForegroundService::class.java).apply { action = ACTION_PROCESS_QUEUE }
            ContextCompat.startForegroundService(context, intent)
        }

        fun sendAction(context: Context, actionName: String) {
            when (actionName) {
                ACTION_START, ACTION_PROCESS_QUEUE -> startQueueService(context)
                ACTION_CANCEL -> {
                    if (!_state.value.isRunning) return
                    val intent = Intent(context, DownloadForegroundService::class.java).apply { action = ACTION_CANCEL }
                    ContextCompat.startForegroundService(context, intent)
                }
                else -> {
                    val intent = Intent(context, DownloadForegroundService::class.java).apply { action = actionName }
                    context.startService(intent)
                }
            }
        }
    }
}
