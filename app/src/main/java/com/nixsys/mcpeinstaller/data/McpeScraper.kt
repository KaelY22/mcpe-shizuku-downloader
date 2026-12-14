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

data class VersionDetails(
    val title: String,
    val description: String,
    val sourceUrl: String
)

object McpeScraper {
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    private const val HOME_URL = "https://mcpelife.com/"
    private val queryRegex = Regex("""^(r|b):(\d+(?:\.\d+)+)$""", RegexOption.IGNORE_CASE)

    fun parseStrictQuery(rawInput: String): Result<ParsedQuery> {
        val match = queryRegex.matchEntire(rawInput.trim())
            ?: return Result.failure(IllegalArgumentException("Usa r:<versión> o b:<versión>, por ejemplo r:26.70 o b:27.0.20."))
        val channel = if (match.groupValues[1].equals("r", true)) ReleaseChannel.RELEASE else ReleaseChannel.BETA
        return Result.success(ParsedQuery(channel, match.groupValues[2]))
    }

    suspend fun fetchLatestVersions(onDebug: (String) -> Unit = {}): Result<LatestVersions> =
        withContext(Dispatchers.IO) {
            var lastError: Throwable = IOException("No se pudo consultar mcpelife.com")
            repeat(2) { index ->
                coroutineContext.ensureActive()
                val attempt = index + 1
                try {
                    onDebug("Consultando catálogo de versiones (intento $attempt/2)")
                    val html = fetchHtml(HOME_URL, onDebug)
                    val releaseRegex = Regex("""https?://mcpelife\.com/minecraft-pe-([0-9]+(?:-[0-9]+)+)/?""", RegexOption.IGNORE_CASE)
                    val betaRegex = Regex("""https?://mcpelife\.com/minecraft-([0-9]+(?:-[0-9]+)+)/?""", RegexOption.IGNORE_CASE)
                    val releases = releaseRegex.findAll(html).map { it.groupValues[1].replace('-', '.') }.distinct().toList()
                    val betas = betaRegex.findAll(html).map { it.groupValues[1].replace('-', '.') }
                        .filterNot { it in releases }.distinct().toList()
                    onDebug("Catálogo parseado: ${releases.size} releases, ${betas.size} betas")
                    if (releases.isEmpty() && betas.isEmpty()) throw IOException("La página respondió, pero no se reconocieron versiones.")
                    val versionComparator = Comparator<String> { left, right -> compareVersions(left, right) }
                    val latestRelease = releases.maxWithOrNull(versionComparator)
                    val latestBeta = betas.maxWithOrNull(versionComparator)
                    onDebug("Versiones más recientes: release=$latestRelease, beta=$latestBeta")
                    return@withContext Result.success(LatestVersions(latestRelease, latestBeta))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Throwable) {
                    lastError = failure
                    onDebug("Fallo al consultar versiones: ${failure.message}")
                    if (attempt < 2) delay(1000L)
                }
            }
            Result.failure(lastError)
        }

    suspend fun fetchVersionDetails(query: ParsedQuery): Result<VersionDetails> = withContext(Dispatchers.IO) {
        try {
            val pageUrl = query.pageUrl()
            val html = fetchHtml(pageUrl) {}
            val title = extractFirst(
                html,
                listOf(
                    Regex("""(?is)<meta[^>]+property=[\"']og:title[\"'][^>]+content=[\"']([^\"']+)[\"']"""),
                    Regex("""(?is)<title[^>]*>(.*?)</title>""")
                )
            ).ifBlank { "Minecraft ${query.version}" }
            val description = extractFirst(
                html,
                listOf(
                    Regex("""(?is)<meta[^>]+name=[\"']description[\"'][^>]+content=[\"']([^\"']+)[\"']"""),
                    Regex("""(?is)<meta[^>]+property=[\"']og:description[\"'][^>]+content=[\"']([^\"']+)[\"']""")
                )
            ).ifBlank { "Página de descarga de ${query.channel.label.lowercase()} para Minecraft Bedrock." }
            val build = Regex("""(?is)\bBuild\s+([0-9]+(?:\.[0-9]+)+)""").find(html)?.groupValues?.getOrNull(1)
            val detailedDescription = listOfNotNull(build?.let { "Build $it" }, cleanHtml(description))
                .joinToString("\n\n")
            Result.success(VersionDetails(cleanHtml(title), detailedDescription, pageUrl))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            Result.failure(failure)
        }
    }

    suspend fun resolveApkUrl(
        query: ParsedQuery,
        variant: Int,
        onDebug: (String) -> Unit = {}
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            require(variant in 1..9) { "Variante inválida: $variant" }
            val pageUrl = query.downloadPageUrl(variant)
            onDebug("Buscando enlace de descarga para ${query.version}, variante $variant")
            val html = fetchHtml(pageUrl, onDebug)
            val apkRegex = Regex("""https?://[^\s\"'<>]+?\.apk(?:\?[^\s\"'<>]*)?""", RegexOption.IGNORE_CASE)
            val candidates = apkRegex.findAll(html)
                .map { it.value.replace("&amp;", "&").trimEnd('.', ',', ')', ']') }
                .distinct().toList()
            val chosen = candidates.firstOrNull { it.contains("dl.minecraftandroid.net", true) }
                ?: candidates.firstOrNull()
                ?: throw IOException("No se encontró un enlace APK para la variante $variant.")
            require(chosen.startsWith("https://", true)) { "El servidor devolvió un enlace de descarga no seguro." }
            onDebug("Enlace APK encontrado en ${URL(chosen).host}")
            Result.success(chosen)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            Result.failure(failure)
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
        var lastError: Throwable = IOException("No se pudo completar la descarga")
        var forceFresh = !allowResume
        val attempts = maxRetries.coerceIn(1, 8)

        for (attempt in 1..attempts) {
            coroutineContext.ensureActive()
            var connection: HttpURLConnection? = null
            try {
                val existingBytes = if (!forceFresh && partFile.isFile) partFile.length() else 0L
                connection = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 20_000
                    readTimeout = 30_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", USER_AGENT)
                    setRequestProperty("Referer", HOME_URL)
                    setRequestProperty("Accept", "application/vnd.android.package-archive,application/octet-stream,*/*")
                    if (existingBytes > 0L) setRequestProperty("Range", "bytes=$existingBytes-")
                }
                connection.connect()
                val responseCode = connection.responseCode
                onDebug("Descarga HTTP $responseCode · intento $attempt/$attempts")

                if (responseCode == 416 && existingBytes > 0L) {
                    onDebug("El servidor rechazó el rango; se descarta el parcial y se reintenta desde cero")
                    partFile.delete()
                    forceFresh = true
                    if (attempt < attempts) continue
                    throw IOException("El servidor rechazó la reanudación de la descarga (HTTP 416).")
                }
                if (responseCode in 500..599) throw IOException("Error temporal del servidor (HTTP $responseCode).")

                val append: Boolean
                val startOffset: Long
                val totalBytes: Long
                when {
                    responseCode == HttpURLConnection.HTTP_PARTIAL && existingBytes > 0L -> {
                        val rangeHeader = connection.getHeaderField("Content-Range")
                            ?: throw IOException("Respuesta 206 sin cabecera Content-Range.")
                        val range = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE).find(rangeHeader)
                            ?: throw IOException("Cabecera Content-Range inválida: $rangeHeader")
                        val rangeStart = range.groupValues[1].toLongOrNull() ?: -1L
                        if (rangeStart != existingBytes) throw IOException("El servidor reanudó desde un desplazamiento inesperado.")
                        append = true
                        startOffset = existingBytes
                        totalBytes = range.groupValues[3].toLongOrNull() ?: -1L
                    }
                    responseCode == HttpURLConnection.HTTP_OK -> {
                        append = false
                        startOffset = 0L
                        totalBytes = connection.contentLengthLong
                        if (existingBytes > 0L) onDebug("El servidor no admite Range; la descarga se reinicia desde cero")
                    }
                    else -> throw IOException("Respuesta HTTP inesperada al descargar el APK: $responseCode")
                }

                var downloaded = startOffset
                val buffer = ByteArray(64 * 1024)
                connection.inputStream.use { input ->
                    FileOutputStream(partFile, append).use { output ->
                        while (true) {
                            coroutineContext.ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (count == 0) continue
                            output.write(buffer, 0, count)
                            downloaded += count
                            val percent = if (totalBytes > 0L) ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100) else -1
                            onProgress(DownloadProgress(percent, downloaded, totalBytes, append))
                        }
                        output.fd.sync()
                    }
                }

                if (!partFile.isFile || partFile.length() < 1_000_000L) {
                    throw IOException("El archivo recibido parece incompleto (${partFile.length()} bytes).")
                }
                if (totalBytes > 0L && partFile.length() != totalBytes) {
                    throw IOException("Descarga incompleta: ${partFile.length()} de $totalBytes bytes.")
                }
                File(partFile.absolutePath).inputStream().use { input ->
                    val signature = ByteArray(4)
                    if (input.read(signature) != signature.size || signature[0] != 0x50.toByte() || signature[1] != 0x4b.toByte()) {
                        throw IOException("El archivo recibido no parece ser un APK válido (firma ZIP ausente).")
                    }
                }

                finalFile.parentFile?.mkdirs()
                if (finalFile.exists() && !finalFile.delete()) throw IOException("No se pudo reemplazar el APK anterior.")
                if (!partFile.renameTo(finalFile)) {
                    partFile.copyTo(finalFile, overwrite = true)
                    if (!partFile.delete()) onDebug("Aviso: no se pudo borrar el archivo parcial tras copiarlo")
                }
                onDebug("APK validado y guardado (${finalFile.length()} bytes)")
                return@withContext Result.success(finalFile)
            } catch (cancelled: CancellationException) {
                onDebug("Descarga pausada; se conserva el archivo parcial")
                throw cancelled
            } catch (failure: Throwable) {
                lastError = failure
                onDebug("Intento $attempt falló: ${failure.javaClass.simpleName}: ${failure.message}")
                if (attempt < attempts) delay((attempt * 1200L).coerceAtMost(6000L))
            } finally {
                connection?.disconnect()
            }
        }
        Result.failure(lastError)
    }

    private fun fetchHtml(targetUrl: String, onDebug: (String) -> Unit): String {
        val connection = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 20_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
        }
        try {
            connection.connect()
            val status = connection.responseCode
            onDebug("Página HTTP $status")
            if (status !in 200..299) throw IOException("HTTP $status al consultar la página de origen.")
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun compareVersions(left: String, right: String): Int {
        val a = left.split('.').map { it.toIntOrNull() ?: 0 }
        val b = right.split('.').map { it.toIntOrNull() ?: 0 }
        for (index in 0 until maxOf(a.size, b.size)) {
            val partA = a.getOrElse(index) { 0 }
            val partB = b.getOrElse(index) { 0 }
            if (partA != partB) return partA.compareTo(partB)
        }
        return 0
    }

    private fun extractFirst(html: String, patterns: List<Regex>): String {
        for (pattern in patterns) {
            val match = pattern.find(html) ?: continue
            return match.groupValues.getOrNull(1).orEmpty()
        }
        return ""
    }

    private fun cleanHtml(value: String): String = value
        .replace(Regex("(?is)<[^>]+>"), " ")
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#039;", "'")
        .replace("&nbsp;", " ")
        .replace(Regex("\\s+"), " ")
        .trim()
}
