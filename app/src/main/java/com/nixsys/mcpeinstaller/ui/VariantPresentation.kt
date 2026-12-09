package com.nixsys.mcpeinstaller.ui

import com.nixsys.mcpeinstaller.data.LatestVersions
import com.nixsys.mcpeinstaller.data.McpeScraper
import com.nixsys.mcpeinstaller.data.ParsedQuery
import com.nixsys.mcpeinstaller.data.ReleaseChannel
import com.nixsys.mcpeinstaller.data.VariantCatalog

object VariantPresentation {

    fun cleanTitle(variant: Int): String {
        val raw = VariantCatalog.descriptions[variant]?.trim().orEmpty()
        return if (raw.isNotEmpty()) "Variante $variant · $raw" else "Variante $variant"
    }

    fun cleanDescription(variant: Int): String = when (variant) {
        1 -> "Edición estándar oficial lista para instalar con Shizuku."
        2 -> "Variante alternativa de paquete/firma según disponibilidad del origen."
        3 -> "Compilación orientada a compatibilidad o arquitectura específica."
        4 -> "Paquete modificado 64-bit optimizado y sin audio/música adicional."
        else -> "Variante $variant del catálogo disponible para este canal/versión."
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
            return Result.failure(IllegalArgumentException("Escribe una versión (ej. release 26.70 o beta 27.0.20)"))
        }
        McpeScraper.parseStrictQuery(trimmed).onSuccess { return Result.success(it) }

        val suggested = suggestQuery(trimmed, latest)
        if (suggested != null) {
            return Result.success(suggested)
        }
        return Result.failure(IllegalArgumentException("Usa release/beta + versión o un número de versión válido"))
    }
}
