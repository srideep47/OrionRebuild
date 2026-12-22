package com.legion.orion.rebuild.ui

import java.net.URI

/** Web previews accept HTTPS and the local development server. Local documents use DocumentViewers. */
internal object PreviewPolicy {
    private val loopback = setOf("127.0.0.1", "localhost")

    fun accepts(value: String): Boolean {
        if (value.isBlank() || '\\' in value) return false
        val uri = runCatching { URI(value) }.getOrNull() ?: return false
        val host = uri.host?.lowercase() ?: return false
        if (uri.rawUserInfo != null || uri.port !in -1..65535) return false
        return when (uri.scheme?.lowercase()) {
            "https" -> true
            "http" -> host in loopback
            else -> false
        }
    }

    fun address(text: String): String? {
        val raw = text.trim()
        val url = when {
            "://" in raw -> raw
            raw.substringBefore(':').substringBefore('/').lowercase() in loopback -> "http://$raw"
            else -> "https://$raw"
        }
        return url.takeIf(::accepts)
    }

    /** What the address bar opens. Words that cannot be an address become a web search. */
    fun open(text: String): String? {
        val raw = text.trim()
        if (raw.isEmpty()) return null
        val host = raw.substringBefore('/').substringBefore(':').lowercase()
        val words = "://" !in raw && (raw.any(Char::isWhitespace) || ('.' !in host && host !in loopback))
        return if (words) "https://duckduckgo.com/?q=" + java.net.URLEncoder.encode(raw, "UTF-8") else address(raw)
    }
}
