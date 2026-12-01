package com.apingu.purchasesales.cloud

import com.apingu.purchasesales.data.databaseNameFor
import com.apingu.purchasesales.data.validBusinessId
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class BackupSafetyTest {
    @Test fun legacyDatabaseNameIsUnchanged() {
        assertEquals("purchase-sales.db",databaseNameFor("legacy"))
        val id="550e8400-e29b-41d4-a716-446655440000"
        assertTrue(validBusinessId(id))
        assertEquals("purchase-sales-$id.db",databaseNameFor(id))
        assertFalse(validBusinessId("../legacy"))
    }
    @Test fun restorePathTraversalRejected() {
        assertTrue(safeBackupPath("businesses/legacy/documents/test.pdf"))
        listOf("../secret","/absolute","businesses/../secret","foo//bar","foo\\bar",".","").forEach {
            assertFalse(it,safeBackupPath(it))
        }
    }
    @Test fun sha256IsDeterministic() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",sha256("abc".toByteArray()))
    }
}
