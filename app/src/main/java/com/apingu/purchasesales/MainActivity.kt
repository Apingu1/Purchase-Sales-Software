package com.apingu.purchasesales

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.apingu.purchasesales.data.BusinessWorkspaces
import com.apingu.purchasesales.data.LEGACY_BUSINESS
import com.apingu.purchasesales.ui.BusinessWorkspaceHost
import com.apingu.purchasesales.cloud.CloudAccountGate

class PurchaseSalesApplication : Application() {
    val workspaces by lazy { BusinessWorkspaces(this) }
    // Legacy access remains the shared library for existing email OAuth callbacks.
    val database get() = workspaces.sharedDatabase
    val repository get() = workspaces.workspace(LEGACY_BUSINESS).repository
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as PurchaseSalesApplication
        setContent {
            if (BuildConfig.CLOUD_BACKUP_ENABLED) CloudAccountGate(app) { BusinessWorkspaceHost(app) }
            else BusinessWorkspaceHost(app)
        }
    }
}
