package dev.gunsweat.remoteagent.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions

@Serializable
private data class Connection(val baseUrl: String, val label: String, val token: String, val lastUsed: Long)

@Serializable
private data class Stored(val recents: List<Connection> = emptyList(), val theme: String = ThemeMode.SYSTEM.name)

/** Remembers the computers in a file that only this user can read. */
class SecureStore(private val file: File = defaultFile()) {
    private val json = Json { ignoreUnknownKeys = true }

    private fun read(): Stored = runCatching { json.decodeFromString<Stored>(file.readText()) }.getOrDefault(Stored())

    private fun write(stored: Stored) {
        file.parentFile.mkdirs()
        val fresh = File(file.parentFile, file.name + ".new")
        fresh.delete()
        fresh.createNewFile()
        // Windows keeps the user's folder private by itself.
        runCatching { Files.setPosixFilePermissions(fresh.toPath(), PosixFilePermissions.fromString("rw-------")) }
        fresh.writeText(json.encodeToString(stored))
        Files.move(fresh.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    fun loadRecents(): List<RecentConnection> =
        read().recents.map { RecentConnection(it.baseUrl, it.label, it.token, it.lastUsed) }.sortedByDescending { it.lastUsed }

    private fun change(edit: (List<Connection>) -> List<Connection>) {
        val stored = read()
        write(stored.copy(recents = edit(stored.recents).sortedByDescending { it.lastUsed }.take(8)))
    }

    fun saveRecent(baseUrl: String, label: String, token: String) =
        change { all -> all.filterNot { it.baseUrl == baseUrl } + Connection(baseUrl, label, token, System.currentTimeMillis()) }

    fun touchRecent(baseUrl: String) =
        change { all -> all.map { if (it.baseUrl == baseUrl) it.copy(lastUsed = System.currentTimeMillis()) else it } }

    fun removeRecent(baseUrl: String) = change { all -> all.filterNot { it.baseUrl == baseUrl } }

    fun themeMode(): ThemeMode = runCatching { ThemeMode.valueOf(read().theme) }.getOrDefault(ThemeMode.SYSTEM)

    fun saveThemeMode(mode: ThemeMode) = write(read().copy(theme = mode.name))

    private companion object {
        fun defaultFile(): File {
            val folder = System.getenv("APPDATA")?.takeIf { it.isNotBlank() }
                ?: System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() }
                ?: (System.getProperty("user.home") + "/.config")
            return File(folder, "remoteagent-app/store.json")
        }
    }
}
