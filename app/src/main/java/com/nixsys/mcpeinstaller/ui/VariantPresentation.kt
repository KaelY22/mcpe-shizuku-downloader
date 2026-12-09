package com.nixsys.mcpeinstaller.ui

import com.nixsys.mcpeinstaller.data.LatestVersions
import com.nixsys.mcpeinstaller.data.McpeScraper
import com.nixsys.mcpeinstaller.data.ParsedQuery
import com.nixsys.mcpeinstaller.data.ReleaseChannel
import com.nixsys.mcpeinstaller.data.VariantCatalog

object VariantPresentation {

    fun cleanTitle(variant: Int): String {
        return when(variant) {
            1 -> "Recomendado (64-bit)"
            2 -> "64-bit (Sin Música)"
            3 -> "64-bit (Modo Alterno)"
            4 -> "64-bit (Alterno Sin Música)"
            5 -> "32-bit Estándar"
            6 -> "32-bit (Sin Música)"
            7 -> "32-bit (Modo Alterno)"
            8 -> "32-bit (Alterno Sin Música)"
            9 -> "x86 (Emuladores)"
            else -> "Variante $variant"
        }
    }

    fun cleanDescription(variant: Int): String = when (variant) {
        1 -> "La experiencia completa de Minecraft sin fallos."
        2 -> "Optimizado para ahorrar espacio. Sin sonidos."
        3 -> "Úsalo si la versión normal no instala."
        4 -> "Máxima compatibilidad, sin sonidos ni texturas pesadas."
        5 -> "Para dispositivos más antiguos o de 32-bits."
        6 -> "32-bits optimizado para almacenamiento."
        7 -> "Solución de errores para arquitecturas 32-bits."
        8 -> "La opción más ligera para 32-bits."
        9 -> "Exclusivo para PC o emuladores (BlueStacks)."
        else -> "Opción de instalación alternativa."
    }

    fun suggestQuery(rawInput: String, latest: LatestVersions): ParsedQuery? {
        val cleaned = rawInput.trim().lowercase()
        if (cleaned.isEmpty()) return null
        if (cleaned.startsWith("r:") || cleaned.startsWith("b:")) {
            return McpeScraper.parseStrictQuery(cleaned).getOrNull()
        }
        val versionLike = cleaned.matches(Regex("""^\d+(\.\d+){1,4}$"""))
        if (!versionLike) return null

        val channel = when {
            latest.latestBeta == cleaned -> ReleaseChannel.BETA
            latest.latestRelease == cleaned -> ReleaseChannel.RELEASE
            cleaned.startsWith("27.") -> ReleaseChannel.BETA
            else -> ReleaseChannel.RELEASE
        }
        return ParsedQuery(channel, cleaned)
    }

    fun resolveInput(rawInput: String, latest: LatestVersions): Result<ParsedQuery> {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("Escribe una versión para buscar"))
        }
        McpeScraper.parseStrictQuery(trimmed).onSuccess { return Result.success(it) }

        val suggested = suggestQuery(trimmed, latest)
        if (suggested != null) {
            return Result.success(suggested)
        }
        return Result.failure(IllegalArgumentException("Formato inválido. Intenta con 'release 26.70' o solo '26.70'."))
    }
}
