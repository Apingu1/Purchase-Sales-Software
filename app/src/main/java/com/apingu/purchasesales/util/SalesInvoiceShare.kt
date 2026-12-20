package com.apingu.purchasesales.util

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import java.util.UUID

/** Shares only a temporary copy of the selected invoice, never the business storage directory. */
internal fun salesInvoiceShareIntent(context: Context, source: File): Intent {
    val root = File(context.cacheDir, "shared_invoices").apply { mkdirs() }
    val cutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1000
    root.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.deleteRecursively() }
    val directory = File(root, UUID.randomUUID().toString()).apply { mkdirs() }
    val copy = source.copyTo(File(directory, source.name))
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.invoice-share", copy)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "application/pdf"
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri(copy.name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    return Intent.createChooser(send, "Share invoice")
}
