package com.example.ui.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Formatters {

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes o"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.FRANCE, "%.1f Ko", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.FRANCE, "%.1f Mo", mb)
        val gb = mb / 1024.0
        return String.format(Locale.FRANCE, "%.2f Go", gb)
    }

    fun formatUnixTimestamp(unixSeconds: Long): String {
        if (unixSeconds <= 0L) return "Date inconnue"
        val formatter = SimpleDateFormat("dd MMM yyyy · HH:mm", Locale.FRENCH)
        return formatter.format(Date(unixSeconds * 1000L))
    }
}
