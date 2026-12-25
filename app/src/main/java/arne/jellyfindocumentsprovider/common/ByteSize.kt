package arne.jellyfindocumentsprovider.common

import java.util.Locale

private val units = arrayOf("B", "KB", "MB", "GB", "TB")

val Long.readable: String
    get() {
        if (this < 1024) return "$this B"
        var value = toDouble()
        var index = 0
        while (value >= 1024 && index < units.lastIndex) {
            value /= 1024
            index++
        }
        return String.format(Locale.US, "%.2f %s", value, units[index])
    }
