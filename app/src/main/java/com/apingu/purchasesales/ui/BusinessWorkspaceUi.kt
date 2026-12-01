package com.apingu.purchasesales.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.apingu.purchasesales.PurchaseSalesApplication
import com.apingu.purchasesales.BuildConfig
import com.apingu.purchasesales.cloud.CloudMutationGate
import com.apingu.purchasesales.cloud.CloudBackupStatusDialog
import kotlinx.coroutines.launch

@Composable
fun BusinessWorkspaceHost(app: PurchaseSalesApplication) {
    val id by app.workspaces.active.collectAsStateWithLifecycle()
    val scheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
    val workspace = remember(id) { app.workspaces.workspace(id) }
    val orders by workspace.repository.purchaseOrders.collectAsStateWithLifecycle(initialValue = emptyList())
    val expenses by workspace.repository.expenses.collectAsStateWithLifecycle(initialValue = emptyList())
    val suppliers = remember(orders, expenses) {
        (orders.map { it.supplier } + expenses.map { it.supplier })
            .map { it.trim() }.filter { it.isNotBlank() }.distinctBy { it.lowercase() }.sortedBy { it.lowercase() }
    }
    MaterialTheme(colorScheme = scheme) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            // One owner of the Android status, navigation, cutout and keyboard insets.
            // Padding modifiers also consume the applied insets for descendant Scaffolds.
            Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
              Box(Modifier.fillMaxSize().testTag("app-safe-content")) {
                CompositionLocalProvider(LocalSupplierSuggestions provides suppliers) {
                    key(id) { PurchaseSalesRootV3(workspace) }
                }
                ImeiSelectionOverlay()
                WhatsNewNotice()
              }
            }
        }
    }
}

@Composable
fun BusinessWorkspaceSelector(app: PurchaseSalesApplication, vm: AppViewModel, id: String) {
    val business by vm.business.collectAsStateWithLifecycle()
    val available by app.workspaces.available.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var names by remember { mutableStateOf(emptyMap<String, String>()) }
    var add by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var archive by remember { mutableStateOf(false) }
    var cloud by remember { mutableStateOf(false) }
    var archivedMenu by remember { mutableStateOf(false) }
    var archivedNames by remember { mutableStateOf(emptyMap<String,String>()) }
    LaunchedEffect(menu, available) {
        if (menu) names = runCatching { app.workspaces.names() }.getOrElse { emptyMap() }
    }
    fun perform(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = ""
        scope.launch {
            try { CloudMutationGate.mutate(app) { block() } } catch (e: Exception) { error = e.message ?: "Unable to change business" }
            finally { busy = false }
        }
    }
    Surface(tonalElevation = 2.dp) {
        Row(Modifier.fillMaxWidth().testTag("business-selector").padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                TextButton(onClick = { menu = true }, enabled = !busy) {
                    Icon(Icons.Default.Business, null)
                    Spacer(Modifier.width(8.dp))
                    Text(business.businessName.ifBlank { names[id] ?: "Select business" }, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Icon(Icons.Default.ArrowDropDown, "Switch business")
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    available.forEach { other ->
                        DropdownMenuItem(
                            text = { Text(if (other == id) business.businessName.ifBlank { names[other] ?: "Existing business" }
                                else names[other] ?: "Business") },
                            leadingIcon = { Icon(Icons.Default.Business, null) },
                            trailingIcon = { if (other == id) Icon(Icons.Default.Check, "Selected") },
                            onClick = { menu = false; if (other != id) perform { app.workspaces.select(other) } }
                        )
                    }
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text("Add new business") }, leadingIcon = { Icon(Icons.Default.Add, null) },
                        onClick = { menu = false; name = ""; add = true })
                    if (available.size > 1) DropdownMenuItem(text = { Text("Archive current business") },
                        onClick = { menu = false; archive = true })
                    DropdownMenuItem(text = { Text("Archived businesses") }, onClick = {
                        menu=false; archivedMenu=true
                        scope.launch {
                            archivedNames=app.workspaces.archivedIds().associateWith {
                                app.workspaces.workspace(it).database.dao().getBusiness()?.businessName.orEmpty().ifBlank { "Archived business" }
                            }
                        }
                    })
                    if (BuildConfig.CLOUD_BACKUP_ENABLED) DropdownMenuItem(text = { Text("Cloud backup & account") },
                        leadingIcon = { Icon(Icons.Default.Cloud, null) },
                        onClick = { menu = false; cloud = true })
                }
            }
            if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        }
    }
    if(cloud) CloudBackupStatusDialog(app) { cloud=false }
    if(archivedMenu) AlertDialog(onDismissRequest={archivedMenu=false},title={Text("Archived businesses")},text={
        Column {
            if(archivedNames.isEmpty())Text("No archived businesses")
            archivedNames.forEach { (archivedId,label) ->
                TextButton(onClick={perform { app.workspaces.unarchive(archivedId);archivedMenu=false }}) { Text("Restore $label") }
            }
        }
    },confirmButton={TextButton({archivedMenu=false}){Text("Close")}})
    if (error.isNotBlank()) AlertDialog(onDismissRequest = { error = "" }, title = { Text("Business settings") },
        text = { Text(error) }, confirmButton = { TextButton({ error = "" }) { Text("OK") } })
    if (add) AlertDialog(onDismissRequest = { if (!busy) add = false }, title = { Text("Add new business") },
        text = { Column { Text("A new business starts with empty purchases, inventory, sales and expenses. Customers and email accounts remain shared.")
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(name, { name = it }, label = { Text("Business name") }, singleLine = true)
        } },
        confirmButton = { TextButton(enabled = name.isNotBlank() && !busy, onClick = {
            perform { app.workspaces.add(name); add = false }
        }) { Text("Create") } },
        dismissButton = { TextButton(enabled = !busy, onClick = { add = false }) { Text("Cancel") } })
    if (archive) AlertDialog(onDismissRequest = { if (!busy) archive = false }, title = { Text("Archive business?") },
        text = { Text("Records will not be deleted. The business will be hidden from the selector.") },
        confirmButton = { TextButton(enabled = !busy, onClick = { perform { app.workspaces.archive(id); archive = false } }) { Text("Archive") } },
        dismissButton = { TextButton(enabled = !busy, onClick = { archive = false }) { Text("Cancel") } })
}
