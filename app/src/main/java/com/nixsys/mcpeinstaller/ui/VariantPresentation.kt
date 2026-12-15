package com.nixsys.mcpeinstaller.ui

import com.nixsys.mcpeinstaller.data.LatestVersions
import com.nixsys.mcpeinstaller.data.McpeScraper
import com.nixsys.mcpeinstaller.data.ParsedQuery
import com.nixsys.mcpeinstaller.data.ReleaseChannel

object VariantPresentation {

    fun cleanTitle(variant: Int): String {
        return when(variant) {
            1 -> "Recomendado (64-bit)"
            2 -> "64-bit (Sin Música)"
            3 -> "64-bit (Paquete Cambiado)"
            4 -> "64-bit (Paquete Cambiado / Sin Música)"
            5 -> "Estándar (32-bit)"
            6 -> "32-bit (Sin Música)"
            7 -> "32-bit (Paquete Cambiado)"
            8 -> "32-bit (Paquete Cambiado / Sin Música)"
            9 -> "x86_64 (Para emuladores)"
            else -> "Variante $variant"
        }
    }

    fun cleanDescription(variant: Int): String = when (variant) {
        1 -> "La versión oficial completa. Ideal si solo tienes un Minecraft."
        2 -> "Versión completa pero sin sonidos. Ahorra espacio en tu dispositivo."
        3 -> "Permite tener 2 Minecraft instalados a la vez en el mismo teléfono."
        4 -> "Igual que la anterior, pero optimizado para ahorrar espacio sin sonidos."
        5 -> "Versión oficial para dispositivos más antiguos o arquitecturas de 32-bits."
        6 -> "Versión de 32-bits sin sonidos, para máximo ahorro de recursos."
        7 -> "Permite instalar un segundo Minecraft en dispositivos de 32-bits."
        8 -> "Segundo Minecraft para 32-bits, sin sonidos ni texturas pesadas."
        9 -> "Variante x86_64 para dispositivos Intel y emuladores compatibles."
        else -> "Opción de instalación alternativa."
    }

    fun suggestQuery(rawInput: String, latest: LatestVersions): ParsedQuery? {
        val cleaned = normalizeVersion(rawInput).lowercase()
        if (cleaned.isEmpty()) return null
        if (cleaned.startsWith("r:") || cleaned.startsWith("b:")) {
            return McpeScraper.parseStrictQuery(cleaned).getOrNull()
        }
        val versionLike = cleaned.matches(Regex("""^\d+(\.\d+){1,4}$"""))
        if (!versionLike) return null

        val channel = when {
            latest.latestBeta == cleaned -> ReleaseChannel.BETA
            latest.latestRelease == cleaned -> ReleaseChannel.RELEASE
            cleaned.split('.').size >= 3 -> ReleaseChannel.BETA
            else -> ReleaseChannel.RELEASE
        }
        return ParsedQuery(channel, cleaned)
    }

    fun normalizeVersion(raw: String): String =
        raw.trim().removePrefix("1.").removeSuffix("/")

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
        return Result.failure(IllegalArgumentException("Formato inválido. Usa '26.70', 'beta 27.0.20' o el prefijo b:27.0.20."))
    }
}
