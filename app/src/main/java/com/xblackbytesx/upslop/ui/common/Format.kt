// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui.common

import java.util.Locale
import kotlin.math.abs

object Format {
    /** "0 KB", "840 KB", "4.2 MB". */
    fun bytes(n: Long): String = when {
        n < 1024 * 1024 -> "${(n + 1023) / 1024} KB"
        else -> String.format(Locale.US, "%.1f MB", n / (1024.0 * 1024.0))
    }

    /** "now", "4m", "3h", "2d", "5w", "8mo", "3y". */
    fun age(createdSec: Long, nowMs: Long = System.currentTimeMillis()): String {
        val s = (nowMs / 1000 - createdSec).coerceAtLeast(0)
        return when {
            s < 60 -> "now"
            s < 3600 -> "${s / 60}m"
            s < 86_400 -> "${s / 3600}h"
            s < 7 * 86_400 -> "${s / 86_400}d"
            s < 30 * 86_400 -> "${s / (7 * 86_400)}w"
            s < 365 * 86_400 -> "${s / (30 * 86_400)}mo"
            else -> "${s / (365 * 86_400)}y"
        }
    }

    /** 999, 1.2k, 12k, 1.2M. */
    fun count(n: Int): String {
        val a = abs(n)
        val sign = if (n < 0) "-" else ""
        return when {
            a < 1000 -> n.toString()
            a < 10_000 -> sign + String.format(Locale.US, "%.1fk", a / 1000.0).replace(".0k", "k")
            a < 1_000_000 -> sign + "${a / 1000}k"
            else -> sign + String.format(Locale.US, "%.1fM", a / 1_000_000.0).replace(".0M", "M")
        }
    }

    /** 0:31, 12:05, 1:02:03. */
    fun duration(seconds: Long): String {
        val s = seconds.coerceAtLeast(0)
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, sec) else String.format(Locale.US, "%d:%02d", m, sec)
    }

    private val mdLink = Regex("""\[([^\]]*)]\([^)]*\)""")
    private val mdMarks = Regex("""(^|\s)[#>]+\s|[*_~`]+|&gt;!|!&lt;|>!|!<|\^""", RegexOption.MULTILINE)
    private val spaces = Regex("""\s+""")

    /** Markdown flattened to plain text for a card preview: links keep their text, marks go. */
    fun preview(markdown: String, max: Int = 320): String {
        val flat = markdown.take(max * 3)
            .replace(mdLink, "$1")
            .replace(mdMarks, " ")
            .replace(spaces, " ")
            .trim()
        return if (flat.length > max) flat.take(max).trimEnd() + "…" else flat
    }
}
