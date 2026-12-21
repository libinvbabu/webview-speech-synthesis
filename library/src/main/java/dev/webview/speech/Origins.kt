package dev.webview.speech

import java.net.URI
import java.util.Locale

/** Deliberately smaller than the set of URLs accepted by a browser. */
internal fun origin(input: String): String? {
    if (input.length !in 9..280 || input.any { it.code !in 33..126 }) return null
    val uri = try { URI(input) } catch (_: Exception) { return null }
    if (!uri.scheme.equals("https", true) || uri.rawUserInfo != null || uri.rawPath != "" ||
        uri.rawQuery != null || uri.rawFragment != null) return null
    val host = uri.host?.lowercase(Locale.ROOT) ?: return null
    if (host.length > 253 || host.endsWith('.') || host.contains(':') ||
        host.split('.').any { it.length !in 1..63 }) return null
    // Chromium interprets short, octal and hexadecimal numeric hosts as IPv4.
    if (host.substringAfterLast('.').matches(Regex("(?:[0-9]+|0x[0-9a-f]*)"))) {
        val parts = host.split('.')
        if (parts.size != 4 || parts.any { it.toIntOrNull() !in 0..255 || it.toInt().toString() != it })
            return null
    }
    val port = if (uri.port == -1) 443 else uri.port
    if (port !in 1..65535) return null
    if (!uri.rawAuthority.equals(host + if (uri.port == -1) "" else ":$port", true)) return null
    return "https://$host" + if (port == 443) "" else ":$port"
}
