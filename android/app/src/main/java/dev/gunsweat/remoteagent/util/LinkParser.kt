package dev.gunsweat.remoteagent.util

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URLDecoder

sealed interface ParsedLink {
    val baseUrl: String

    /** A one-time pairing link. [fallbackToken] is an optional password/token carried alongside it. */
    data class Pairing(
        override val baseUrl: String,
        val code: String,
        val fallbackToken: String? = null,
    ) : ParsedLink

    /** A plain server URL with an optional password/token. */
    data class Server(
        override val baseUrl: String,
        val password: String? = null,
    ) : ParsedLink
}

object LinkParser {
    private val urlRegex = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
    private val pairCodeRegex = Regex("""^[A-Za-z0-9_-]+$""")

    /**
     * Accepts pairing links (…/auth/connect/CODE), web links with credentials
     * (?password= / ?auth_token= / #token= / #pair=), and plain server URLs.
     */
    fun parse(rawInput: String): ParsedLink {
        var raw = rawInput.trim()
        if (raw.isEmpty()) throw IllegalArgumentException("Scan the code or paste the link from “remoteagent pair”")

        // Users often paste a line from a chat that contains surrounding text.
        if (raw.any { it.isWhitespace() }) {
            val match = urlRegex.find(raw)
            if (match != null) raw = match.value.trimEnd('.', ',', ')', ']')
        }
        if (raw.isEmpty()) throw IllegalArgumentException("That doesn't look like a link")

        val withScheme = if (raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true)) {
            raw
        } else {
            val lower = raw.lowercase()
            val hostPart = lower.substringBefore('/').substringBefore('?').substringBefore('#')
            val host = if (hostPart.startsWith("[")) hostPart.substringBefore(']') + "]" else hostPart.substringBefore(':')
            val local = host == "localhost" || host == "[::1]" || host == "::1" ||
                host.startsWith("127.") || host.startsWith("10.") || host.startsWith("192.168.") ||
                host.startsWith("169.254.") || host.endsWith(".local") || host.endsWith(".localhost") ||
                (host.startsWith("172.") && host.split('.').getOrNull(1)?.toIntOrNull() in 16..31) ||
                (!host.contains('.') && !host.contains(':'))
            (if (local) "http://" else "https://") + raw
        }

        val parsed = withScheme.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("That doesn't look like a valid URL")

        val fragmentParams = parseParams(parsed.fragment ?: withScheme.substringAfter('#', ""))
        val queryToken = parsed.queryParameter("auth_token")?.takeIf { it.isNotBlank() }
        val queryPassword = parsed.queryParameter("password")?.takeIf { it.isNotBlank() }
        val fragmentToken = fragmentParams["token"]?.takeIf { it.isNotBlank() }
        val pairCode = fragmentParams["pair"]?.takeIf { it.isNotBlank() }
        val directToken = (fragmentToken ?: queryToken ?: queryPassword)?.trim()

        // The web client supports ?server= for reverse-proxy setups.
        parsed.queryParameter("server")?.takeIf { it.isNotBlank() }?.let { serverParam ->
            val override = parsePlainServer(serverParam)
            return resolveOnBase(override, pairCode, directToken)
        }

        val segments = parsed.pathSegments.filter { it.isNotEmpty() }
        val authIndex = segments.indices.firstOrNull { segments[it] == "auth" && segments.getOrNull(it + 1) == "connect" } ?: -1
        if (authIndex >= 0 && segments.size > authIndex + 2) {
            val code = segments[authIndex + 2]
            if (!pairCodeRegex.matches(code)) throw IllegalArgumentException("The pairing code in that link is invalid")
            val prefix = segments.take(authIndex).joinToString("/") { it }
            val base = buildBase(parsed.scheme, parsed.host, parsed.port, prefix)
            return ParsedLink.Pairing(base, code, fallbackToken = directToken)
        }
        if (!pairCode.isNullOrBlank()) {
            if (!pairCodeRegex.matches(pairCode)) throw IllegalArgumentException("The pairing code in that link is invalid")
            val base = baseOf(parsed)
            return ParsedLink.Pairing(base, pairCode, fallbackToken = directToken)
        }

        val base = baseOf(parsed)
        return ParsedLink.Server(base, directToken)
    }

    /** Normalizes a manually entered server URL, adding a scheme when missing. */
    fun parsePlainServer(rawInput: String): String {
        val raw = rawInput.trim().trimEnd('/')
        if (raw.isEmpty()) throw IllegalArgumentException("Server URL is required")
        val withScheme = if (raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true)) {
            raw
        } else {
            val lower = raw.lowercase()
            val host = lower.substringBefore('/').substringBefore(':')
            val local = host == "localhost" || host.startsWith("127.") || host.startsWith("10.") ||
                host.startsWith("192.168.") || host.endsWith(".local") || !host.contains('.')
            (if (local) "http://" else "https://") + raw
        }
        val parsed = withScheme.toHttpUrlOrNull() ?: throw IllegalArgumentException("Invalid server URL")
        return baseOf(parsed)
    }

    private fun resolveOnBase(
        targetBase: String,
        pairCode: String?,
        token: String?,
    ): ParsedLink {
        // If ?server= was used, credentials still come from the pasted URL; pairing codes in the
        // path are resolved against the target itself.
        if (!pairCode.isNullOrBlank()) {
            if (!pairCodeRegex.matches(pairCode)) throw IllegalArgumentException("The pairing code in that link is invalid")
            return ParsedLink.Pairing(targetBase, pairCode, fallbackToken = token)
        }
        val target = targetBase.toHttpUrlOrNull()!!
        val segments = target.pathSegments.filter { it.isNotEmpty() }
        for (i in 0 until segments.size - 2) {
            if (segments[i] == "auth" && segments[i + 1] == "connect") {
                val code = segments[i + 2]
                if (!pairCodeRegex.matches(code)) throw IllegalArgumentException("The pairing code in that link is invalid")
                val base = buildBase(target.scheme, target.host, target.port, segments.take(i).joinToString("/"))
                return ParsedLink.Pairing(base, code, fallbackToken = token)
            }
        }
        return ParsedLink.Server(targetBase, token)
    }

    private fun baseOf(url: okhttp3.HttpUrl): String {
        val prefix = url.pathSegments.filter { it.isNotEmpty() }.joinToString("/")
        return buildBase(url.scheme, url.host, url.port, prefix)
    }

    private fun buildBase(scheme: String, host: String, port: Int, pathPrefix: String): String {
        val defaultPort = (scheme == "http" && port == 80) || (scheme == "https" && port == 443)
        val authority = (if (host.contains(':')) "[$host]" else host) + if (defaultPort) "" else ":$port"
        val prefix = pathPrefix.trim('/').let { if (it.isEmpty()) "" else "/$it" }
        return "$scheme://$authority$prefix"
    }

    private fun parseParams(raw: String): Map<String, String> {
        if (raw.isBlank()) return emptyMap()
        return raw.split('&').mapNotNull { part ->
            if (part.isEmpty()) return@mapNotNull null
            val key = part.substringBefore('=').let { decode(it) }
            val value = if ('=' in part) decode(part.substringAfter('=')) else ""
            key to value
        }.toMap()
    }

    private fun decode(value: String): String = try {
        URLDecoder.decode(value.replace("+", "%2B"), Charsets.UTF_8.name())
    } catch (_: Exception) {
        value
    }
}
