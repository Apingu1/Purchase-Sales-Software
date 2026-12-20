package com.apingu.purchasesales.util

import android.graphics.Paint
import android.graphics.Typeface

/** Wrap within the existing Item column, leaving the quantity column untouched. */
internal fun wrapInvoiceItem(value: String, maxWidth: Float, measure: (String) -> Float): List<String> {
    require(maxWidth > 0)
    val result = mutableListOf<String>()
    value.lines().forEach { paragraph ->
        var current = ""
        paragraph.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.forEach { word ->
            val joined = if (current.isEmpty()) word else "$current $word"
            if (measure(joined) <= maxWidth) {
                current = joined
            } else {
                if (current.isNotEmpty()) result += current
                current = ""
                // A model number or identifier may have no spaces. Split at code-point boundaries.
                var offset = 0
                while (offset < word.length) {
                    val next = offset + Character.charCount(word.codePointAt(offset))
                    val part = word.substring(offset, next)
                    if (current.isNotEmpty() && measure(current + part) > maxWidth) {
                        result += current
                        current = ""
                    }
                    current += part
                    offset = next
                }
            }
        }
        if (current.isNotEmpty()) result += current
    }
    return result.ifEmpty { listOf("") }
}

internal fun invoiceItemLines(value: String, bold: Boolean): List<String> {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 9f
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }
    // Item starts at x=40; Qty heading starts at x=330. Keep a 10 point gutter.
    return wrapInvoiceItem(value, 280f) { paint.measureText(it) }
}
