package com.nixsys.mcpeinstaller.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

data class DownloadProgress(
    val percent: Int,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val resumed: Boolean = false
)

object McpeScraper {

    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 15; TECNO KN3) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    private val queryRegex = Regex("""^(r|b):(\d+(?:\.\d+)+)$""", RegexOption.IGNORE_CASE)

    fun parseStrictQuery(rawInput: String): Result<ParsedQuery> {
        val cleaned = rawInput.trim()
        val match = queryRegex.matchEntire(cleaned)
            ?: return Result.failure(
                IllegalArgumentException(
                    "Sintaxis inválida. Usa exactamente r:<versión> o b:<versión> (ej. r:26.70 o b:27.0.20), sin espacios."
                )
            )
        val channel = if (match.groupValues[1].lowercase() == "r") {
            ReleaseChannel.RELEASE
        } else {
            ReleaseChannel.BETA
        }
        val version = match.groupValues[2]
        return Result.success(ParsedQuery(channel, version))
    }

    suspend fun fetchLatestVersions(onDebug: (String) -> Unit = {}): Result<LatestVersions> =
        withContext(Dispatchers.IO) {
            var lastErr: Throwable = IOException("No se pudo consultar mcpelife.com")
            for (attempt in 1..2) {
                coroutineContext.ensureActive()
                try {
                    onDebug("GET https://mcpelife.com/ (intento $attempt/2)")
                    val html = fetchHtml("https://mcpelife.com/", onDebug)

                    val peMatches = Regex("""https?://mcpelife\.com/minecraft-pe-([0-9]+(?:-[0-9]+)+)/?""")
                        .findAll(html)
                        .map { it.groupValues[1].replace("-", ".") }
                        .distinct()
                        .toList()

                    val betaMatches = Regex("""https?://mcpelife\.com/minecraft-([0-9]+(?:-[0-9]+)+)/?""")
                        .findAll(html)
                        .map { it.groupValues[1].replace("-", ".") }
                        .filterNot { ver -> peMatches.contains(ver) }
                        .distinct()
                        .toList()

                    onDebug("Parsed releases=${peMatches.take(3)} | betas=${betaMatches.take(3)}")
                    return@withContext Result.success(
                        LatestVersions(
                            latestRelease = peMatches.firstOrNull(),
                            latestBeta = betaMatches.firstOrNull()
                        )
                    )
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    lastErr = t
                    onDebug("fetchLatestVersions intento $attempt falló: ${t.message}")
                    if (attempt < 2) delay(1200L)
                }
            }
            Result.failure(lastErr)
        }

    suspend fun resolveApkUrl(
        query: ParsedQuery,
        variant: Int,
        onDebug: (String) -> Unit = {}
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val dlUrl = query.downloadPageUrl(variant)
            onDebug("GET $dlUrl")
            val html = fetchHtml(dlUrl, onDebug)

            val apkRegex = Regex("""https?://[^\s"'<>]+\.apk(?:\?[^\s"'<>]*)?""", RegexOption.IGNORE_CASE)
            val candidates = apkRegex.findAll(html).map { it.value }.distinct().toList()
            onDebug("APK candidates found: ${candidates.size}")

            val chosen = candidates.firstOrNull { it.contains("dl.minecraftandroid.net", ignoreCase = true) }
                ?: candidates.firstOrNull()
                ?: throw IllegalStateException("No se encontró enlace .apk directo en $dlUrl")

            onDebug("Resolved APK URL: $chosen")
            chosen
        }
    }

    suspend fun downloadApk(
        apkUrl: String,
        partFile: File,
        finalFile: File,
        allowResume: Boolean,
        maxRetries: Int = 5,
        onDebug: (String) -> Unit = {},
        onProgress: (DownloadProgress) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        partFile.parentFile?.mkdirs()
        var lastError: Throwable = IOException("Error desconocido al descargar")

        for (attempt in 1..maxRetries) {
            coroutineContext.ensureActive()
            var conn: HttpURLConnection? = null
            try {
                val existingBytes = if (allowResume && partFile.exists() && partFile.length() > 0L) {
                    partFile.length()
                } else {
                    if (attempt == 1 && !allowResume && partFile.exists()) partFile.delete()
                    if (partFile.exists()) partFile.length() else 0L
                }

                conn = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 20000
                    readTimeout = 30000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", USER_AGENT)
                    setRequestProperty("Referer", "https://mcpelife.com/")
                    if (existingBytes > 0L) {
                        setRequestProperty("Range", "bytes=$existingBytes-")
                        onDebug("Intento $attempt/$maxRetries -> Range: bytes=$existingBytes-")
                    } else {
                        onDebug("Intento $attempt/$maxRetries -> GET completo")
                    }
                }

                conn.connect()
                val code = conn.responseCode
                onDebug("Download HTTP status: $code")

                if (code == HttpURLConnection.HTTP_UNAVAILABLE || code in 500..599) {
                    throw IOException("HTTP $code temporal del servidor")
                }

                val appendMode: Boolean
                val startOffset: Long
                val totalBytes: Long

                when {
                    code == HttpURLConnection.HTTP_PARTIAL && existingBytes > 0L -> {
                        appendMode = true
                        startOffset = existingBytes
                        val remaining = conn.contentLengthLong
                        totalBytes = if (remaining > 0L) startOffset + remaining else -1L
                        onDebug("Reanudando desde $startOffset bytes (total=$totalBytes)")
                    }
                    code in 200..299 -> {
                        if (existingBytes > 0L) {
                            onDebug("Servidor devolvió $code en vez de 206; escribiendo desde 0")
                        }
                        appendMode = false
                        startOffset = 0L
                        totalBytes = conn.contentLengthLong
                    }
                    else -> {
                        throw IOException("Error HTTP $code al descargar APK")
                    }
                }

                var downloaded = startOffset
                val buffer = ByteArray(64 * 1024)

                conn.inputStream.use { input ->
                    FileOutputStream(partFile, appendMode).use { output ->
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            val pct = if (totalBytes > 0L) {
                                ((downloaded * 100) / totalBytes).toInt().coerceIn(0, 100)
                            } else {
                                -1
                            }
                            onProgress(
                                DownloadProgress(
                                    percent = pct,
                                    downloadedBytes = downloaded,
                                    totalBytes = totalBytes,
                                    resumed = appendMode && startOffset > 0L
                                )
                            )
                        }
                        output.flush()
                    }
                }

                if (!partFile.exists() || partFile.length() < 1_000_000L) {
                    throw IOException("Archivo incompleto o inválido (${partFile.length()} bytes)")
                }

                if (finalFile.exists()) finalFile.delete()
                if (!partFile.renameTo(finalFile)) {
                    partFile.copyTo(finalFile, overwrite = true)
                    partFile.delete()
                }

                onDebug("APK guardado: ${finalFile.absolutePath} (${finalFile.length()} bytes)")
                return@withContext Result.success(finalFile)
            } catch (c: CancellationException) {
                onDebug("Descarga cancelada (parcial=${if (partFile.exists()) partFile.length() else 0} bytes)")
                throw c
            } catch (t: Throwable) {
                lastError = t
                onDebug("Intento $attempt/$maxRetries falló: ${t.javaClass.simpleName}: ${t.message}")
                if (attempt < maxRetries) {
                    val waitMs = (attempt * 1500L).coerceAtMost(6000L)
                    onDebug("Reintentando en ${waitMs}ms...")
                    delay(waitMs)
                }
            } finally {
                conn?.disconnect()
            }
        }

        Result.failure(lastError)
    }

    private fun fetchHtml(targetUrl: String, onDebug: (String) -> Unit): String {
        val conn = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15000
            readTimeout = 20000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
        }
        try {
            conn.connect()
            val code = conn.responseCode
            onDebug("HTTP $code <- $targetUrl")
            if (code !in 200..299) {
                throw IOException("HTTP $code en $targetUrl")
            }
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
