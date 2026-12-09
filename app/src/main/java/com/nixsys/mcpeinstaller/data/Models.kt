package com.nixsys.mcpeinstaller.data

enum class ReleaseChannel(val prefix: String, val label: String) {
    RELEASE("r", "Release"),
    BETA("b", "Beta")
}

data class ParsedQuery(
    val channel: ReleaseChannel,
    val version: String
) {
    fun pageUrl(): String {
        val slug = version.trim().replace(".", "-")
        return when (channel) {
            ReleaseChannel.RELEASE -> "https://mcpelife.com/minecraft-pe-$slug/"
            ReleaseChannel.BETA -> "https://mcpelife.com/minecraft-$slug/"
        }
    }

    fun downloadPageUrl(variant: Int): String {
        require(variant in 1..9) { "Variante inválida: $variant" }
        return "${pageUrl().trimEnd('/')}/download/$variant/"
    }
}

data class LatestVersions(
    val latestRelease: String?,
    val latestBeta: String?
)

object VariantCatalog {
    val descriptions = mapOf(
        1 to "1 — Full 64-bit",
        2 to "2 — 64-bit sin música",
        3 to "3 — Package cambiado 64-bit",
        4 to "4 — Package cambiado 64-bit sin música",
        5 to "5 — Full 32-bit",
        6 to "6 — 32-bit sin música",
        7 to "7 — Package cambiado 32-bit",
        8 to "8 — Package cambiado 32-bit sin música",
        9 to "9 — x86 Full"
    )
}
