package com.skydive.mobile.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * In-memory diagnostic logger with automatic API key / credential redaction (UR FR-12).
 */
object RedactingLogger {
    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm:ss")
    private val maxEntries = 120

    private val secretPatterns = listOf(
        Regex("(?i)(Bearer\\s+)[A-Za-z0-9._\\-]{8,}"),
        Regex("(?i)(\"(?:api_?key|authorization|x-api-key|token)\"\\s*:\\s*\")([^\"]+)(\")"),
        Regex("\\b(?:sk-ant-|sk-or-v1-|sk-|gsk_|AIza)[A-Za-z0-9_\\-]{10,}\\b")
    )

    private val _lines = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> = _lines.asStateFlow()

    fun redact(raw: String): String {
        var out = raw
        out = secretPatterns[0].replace(out, "$1***REDACTED***")
        out = secretPatterns[1].replace(out, "$1***REDACTED***$3")
        out = secretPatterns[2].replace(out, "***REDACTED***")
        return out
    }

    @Synchronized
    fun log(tag: String, message: String) {
        val ts = LocalTime.now().format(timeFmt)
        val clean = redact(message).replace("\n", " ").take(260)
        val entry = "[$ts][$tag] $clean"
        val next = (_lines.value + entry).takeLast(maxEntries)
        _lines.value = next
    }

    @Synchronized
    fun clear() {
        _lines.value = emptyList()
    }
}
