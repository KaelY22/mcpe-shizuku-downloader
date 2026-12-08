package com.nixsys.mcpetool.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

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

    suspend fun fetchLatestVersions(): Result<LatestVersions> = withContext(Dispatchers.IO) {
        runCatching {
            val html = fetchHtml("https://mcpelife.com/")

            // Busca enlaces a páginas de versiones en la portada manteniendo orden de aparición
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

            LatestVersions(
                latestRelease = peMatches.firstOrNull(),
                latestBeta = betaMatches.firstOrNull()
            )
        }
    }

    suspend fun resolveApkUrl(query: ParsedQuery, variant: Int): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val dlUrl = query.downloadPageUrl(variant)
            val html = fetchHtml(dlUrl)

            val apkRegex = Regex("""https?://[^\s"'<>]+\.apk(?:\?[^\s"'<>]*)?""", RegexOption.IGNORE_CASE)
            val candidates = apkRegex.findAll(html).map { it.value }.distinct().toList()

            candidates.firstOrNull { it.contains("dl.minecraftandroid.net", ignoreCase = true) }
                ?: candidates.firstOrNull()
                ?: throw IllegalStateException("No se encontró enlace .apk directo en $dlUrl")
        }
    }

    suspend fun downloadApk(
        apkUrl: String,
        destFile: File,
        onProgress: (percent: Int, downloadedBytes: Long, totalBytes: Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 20000
                readTimeout = 30000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Referer", "https://mcpelife.com/")
            }
            conn.connect()
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("Error HTTP ${conn.responseCode} al descargar APK")
            }

            val total = conn.contentLengthLong
            var readTotal = 0L
            val buffer = ByteArray(16 * 1024)

            conn.inputStream.use { input ->
                FileOutputStream(destFile).use { output ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        readTotal += read
                        val pct = if (total > 0) ((readTotal * 100) / total).toInt().coerceIn(0, 100) else -1
                        onProgress(pct, readTotal, total)
                    }
                    output.flush()
                }
            }
            conn.disconnect()

            if (!destFile.exists() || destFile.length() < 1_000_000L) {
                throw IllegalStateException("El archivo descargado parece incompleto o inválido (${destFile.length()} bytes)")
            }
            destFile
        }
    }

    private fun fetchHtml(targetUrl: String): String {
        val conn = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15000
            readTimeout = 20000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
        }
        conn.connect()
        val code = conn.responseCode
        if (code !in 200..299) {
            conn.disconnect()
            throw IllegalStateException("HTTP $code en $targetUrl")
        }
        val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        conn.disconnect()
        return text
    }
}
