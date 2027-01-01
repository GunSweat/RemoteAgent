package dev.gunsweat.remoteagent.data

enum class ThemeMode { SYSTEM, DARK, LIGHT }

data class RecentConnection(
    val baseUrl: String,
    val label: String,
    val token: String,
    val lastUsed: Long,
)
