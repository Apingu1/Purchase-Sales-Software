package com.apingu.purchasesales.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InvoiceItemWrappingTest {
    private fun wrap(value: String, width: Int) =
        wrapInvoiceItem(value, width.toFloat()) { it.length.toFloat() }

    @Test fun shortItemUnchanged() {
        assertEquals(listOf("iPhone 16"), wrap("iPhone 16", 20))
    }

    @Test fun longNameWrapsWithoutLosingWords() {
        val name = "Apple iPhone 16 Pro Max 256GB Desert Titanium Unlocked Excellent Condition"
        val lines = wrap(name, 20)
        assertTrue(lines.size > 1)
        assertTrue(lines.all { it.length <= 20 })
        assertEquals(name, lines.joinToString(" "))
    }

    @Test fun longUnbrokenModelNumberIsNotTruncated() {
        val value = "ABC0123456789XYZ0123456789"
        val lines = wrap(value, 7)
        assertTrue(lines.all { it.length <= 7 })
        assertEquals(value, lines.joinToString(""))
    }

    @Test fun usesMeasuredWidthRatherThanCharacterCount() {
        val lines = wrapInvoiceItem("WWWW iiiiiiii", 8f) { text ->
            text.fold(0f) { width, char -> width + if (char == 'W') 2f else 1f }
        }
        assertEquals(listOf("WWWW", "iiiiiiii"), lines)
    }
}
