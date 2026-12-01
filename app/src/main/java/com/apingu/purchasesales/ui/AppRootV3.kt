package com.apingu.purchasesales.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.apingu.purchasesales.PurchaseSalesApplication
import com.apingu.purchasesales.data.*
import com.apingu.purchasesales.util.*

private val PendingReceiptStatusesV3 = setOf("RECEIPT_PENDING", "PARTIALLY_RECEIVED")

@Composable
fun PurchaseSalesRootV3(workspace: BusinessWorkspace? = null) {
    val context = LocalContext.current
    val app = context.applicationContext as PurchaseSalesApplication
    val selectedWorkspace = workspace ?: app.workspaces.workspace(LEGACY_BUSINESS)
    val vm: AppViewModel = viewModel(key = "business:" + selectedWorkspace.id, factory = AppViewModel.factory(app, selectedWorkspace))
    val nav = rememberNavController()
    val scheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
    val message by vm.message.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            vm.clearMessage()
        }
    }

    MaterialTheme(colorScheme = scheme) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            contentWindowInsets = WindowInsets(0, 0, 0, 0)
        ) { outer ->
            Box(Modifier.padding(outer).consumeWindowInsets(outer).fillMaxSize()) { AppNavigationV3(nav, vm, app, selectedWorkspace.id) }
        }
    }
}

private data class BottomItemV3(val route: String, val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)
private val bottomItemsV3 = listOf(
    BottomItemV3("dashboard", "Home", Icons.Default.Home),
    BottomItemV3("purchases", "Purchases", Icons.Default.ShoppingCart),
    BottomItemV3("inventory", "Inventory", Icons.Default.Inventory2),
    BottomItemV3("sales", "Sales", Icons.Default.ReceiptLong),
    BottomItemV3("expenses", "Expenses", Icons.Default.Payments),
    BottomItemV3("more", "More", Icons.Default.MoreHoriz)
)

@Composable
private fun AppNavigationV3(nav: NavHostController, vm: AppViewModel, app: PurchaseSalesApplication, businessId: String) {
    val currentRoute = nav.currentBackStackEntryFlow.collectAsState(initial = nav.currentBackStackEntry).value?.destination?.route
    val showNavigation = currentRoute in bottomItemsV3.map { it.route }
    val density = LocalDensity.current
    val keyboardVisible = WindowInsets.ime.getBottom(density) > 0
    fun navigateTo(item: BottomItemV3) {
        nav.navigate(item.route) {
            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp
        val compact = maxWidth < 480.dp || density.fontScale > 1.15f
        val veryCompact = maxWidth < 360.dp || density.fontScale > 1.25f
        fun displayLabel(item: BottomItemV3): String = when {
            !compact && !useRail -> item.label
            item.route == "purchases" -> if (veryCompact) "Buy" else "Purch."
            item.route == "inventory" -> "Stock"
            item.route == "expenses" && veryCompact -> "Costs"
            else -> item.label
        }
        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = { if (showNavigation) BusinessWorkspaceSelector(app, vm, businessId) },
            bottomBar = {
                if (showNavigation && !useRail && !keyboardVisible) {
                    NavigationBar(Modifier.testTag("main-navigation"), windowInsets = WindowInsets(0, 0, 0, 0)) {
                        bottomItemsV3.forEach { item ->
                            NavigationBarItem(
                                modifier = Modifier.testTag("nav-" + item.route),
                                selected = currentRoute == item.route,
                                onClick = { navigateTo(item) },
                                icon = { Icon(item.icon, item.label) },
                                label = { Text(displayLabel(item), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                                alwaysShowLabel = true
                            )
                        }
                    }
                }
            }
        ) { padding ->
            Row(Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize()) {
                if (showNavigation && useRail && !keyboardVisible) {
                    Surface(Modifier.width(88.dp).fillMaxHeight(), color = MaterialTheme.colorScheme.surfaceContainer) {
                        Column(Modifier.fillMaxSize().testTag("main-navigation").verticalScroll(rememberScrollState()),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            bottomItemsV3.forEach { item ->
                                NavigationRailItem(
                                    modifier = Modifier.testTag("nav-" + item.route),
                                    selected = currentRoute == item.route,
                                    onClick = { navigateTo(item) },
                                    icon = { Icon(item.icon, item.label) },
                                    label = { Text(displayLabel(item), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                                    alwaysShowLabel = true
                                )
                            }
                        }
                    }
                }
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                    NavHost(nav, startDestination = "dashboard",
                        modifier = Modifier.widthIn(max = 1000.dp).fillMaxSize()) {
            composable("dashboard") { DashboardScreenV3(vm, nav) }
            composable("purchases") { PurchasesScreenV3(vm, nav) }
            composable("purchase/new") { PurchaseOrderEditorV3(vm, nav, 0L) }
            composable("purchase/duplicate/{id}") { PurchaseOrderEditorV3(vm, nav, 0L, it.arguments?.getString("id")?.toLongOrNull() ?: 0L) }
            composable("purchase/{id}") { PurchaseOrderEditorV3(vm, nav, it.arguments?.getString("id")?.toLongOrNull() ?: 0L) }
            composable("inventory") { InventoryScreenV3(vm) }
            composable("sales") { SalesScreen(vm, nav) }
            composable("sale/new") { SaleEditor(vm, nav, 0L) }
            composable("sale/{id}") { SaleEditor(vm, nav, it.arguments?.getString("id")?.toLongOrNull() ?: 0L) }
            composable("credit-note/{saleId}") { CreditNoteEditor(vm, nav, saleId = it.arguments?.getString("saleId")?.toLongOrNull() ?: 0L) }
            composable("credit-note/edit/{creditNoteId}") { CreditNoteEditor(vm, nav, creditNoteId = it.arguments?.getString("creditNoteId")?.toLongOrNull() ?: 0L) }
            composable("more") { MoreScreen(nav) }
            composable("customers") { CustomersScreen(vm, nav) }
            composable("expenses") { ExpensesScreen(vm, nav) }
            composable("expense/new") { ExpenseEditor(vm, nav, 0L) }
            composable("expense/{id}") { ExpenseEditor(vm, nav, it.arguments?.getString("id")?.toLongOrNull() ?: 0L) }
            composable("reports") { ReportsScreen(vm, nav) }
            composable("documents") { DocumentsScreen(vm, nav) }
            composable("invoice-finder") { InvoiceFinderScreen(vm, nav) }
            composable("invoice-finder/expenses") { ExpenseInvoiceFinderScreen(vm, nav) }
            composable("email-accounts") { ConnectedEmailAccountsScreen(vm, nav) }
            composable("invoice-finder/purchase/{id}") {
                InvoicePurchaseDetailScreen(vm, nav,
                    it.arguments?.getString("id")?.toLongOrNull() ?: 0L)
            }
            composable("business") { BusinessScreen(vm, nav) }
                    }
                }
            }
        }
    }
}

@Composable
private fun DashboardScreenV3(vm: AppViewModel, nav: NavHostController) {
    val summary by vm.summary.collectAsStateWithLifecycle()
    val orders by vm.purchaseOrders.collectAsStateWithLifecycle()
    val purchaseLines by vm.purchases.collectAsStateWithLifecycle()
    val period by vm.selectedAccountingPeriod.collectAsStateWithLifecycle()
    val periodOrders = if (period == null) emptyList() else orders.filter { it.purchaseDateEpochDay in period!!.startEpochDay..period!!.endEpochDay }
    val pendingOrders = periodOrders.count { order ->
        purchaseOrderStatusV3(purchaseLines.filter { it.purchaseOrderId == order.id }) in PendingReceiptStatusesV3
    }

    ScreenScaffold("Overview") { inner ->
        LazyColumn(
            Modifier.padding(inner).fillMaxSize().testTag("dashboard-list").padding(horizontal = 12.dp),
            contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                AccountingPeriodSelector(vm)
            }
            item { ResponsiveMetricPair("Net sales", formatMoney(summary.salesNet), "Net profit", formatMoney(summary.netProfit)) }
            item { ResponsiveMetricPair("Inventory", formatMoney(summary.inventoryValue), "Refunds pending", formatMoney(summary.refundsPending)) }
            item { ResponsiveMetricPair("Purchase delivery (gross)", formatMoney(summary.deliveryGross), "Delivery expense (net)", formatMoney(summary.deliveryNet)) }
            item {
                val vatLabel = if (summary.vatPosition >= 0) "VAT due to HMRC" else "VAT refund expected"
                ElevatedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text(vatLabel, style = MaterialTheme.typography.labelLarge)
                        Text(formatMoney(kotlin.math.abs(summary.vatPosition)), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        Text("Output ${formatMoney(summary.outputVat)} • Input ${formatMoney(summary.inputVat)} • Reverse VAT nets to £0", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item { Text("Quick actions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
            item {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    if (maxWidth < 300.dp || LocalDensity.current.fontScale > 1.2f) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button({ nav.navigate("purchase/new") }, Modifier.fillMaxWidth()) { Icon(Icons.Default.AddShoppingCart, null); Spacer(Modifier.width(6.dp)); Text("Purchase") }
                            Button({ nav.navigate("sale/new") }, Modifier.fillMaxWidth()) { Icon(Icons.Default.PointOfSale, null); Spacer(Modifier.width(6.dp)); Text("Sale") }
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button({ nav.navigate("purchase/new") }, Modifier.weight(1f)) { Icon(Icons.Default.AddShoppingCart, null); Spacer(Modifier.width(6.dp)); Text("Purchase") }
                            Button({ nav.navigate("sale/new") }, Modifier.weight(1f)) { Icon(Icons.Default.PointOfSale, null); Spacer(Modifier.width(6.dp)); Text("Sale") }
                        }
                    }
                }
            }
            item {
                ElevatedCard(Modifier.fillMaxWidth(), onClick = { nav.navigate("purchases") }) {
                    Row(Modifier.padding(16.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.LocalShipping, null)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Pending receipts", fontWeight = FontWeight.SemiBold)
                            Text("$pendingOrders purchase order${if (pendingOrders == 1) "" else "s"} in this accounting period need attention")
                        }
                        Icon(Icons.Default.ChevronRight, null)
                    }
                }
            }
        }
    }
}

@Composable
private fun ResponsiveMetricPair(label1: String, value1: String, label2: String, value2: String) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 320.dp || LocalDensity.current.fontScale > 1.15f) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricCard(label1, value1, Modifier.fillMaxWidth())
                MetricCard(label2, value2, Modifier.fillMaxWidth())
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricCard(label1, value1, Modifier.weight(1f))
                MetricCard(label2, value2, Modifier.weight(1f))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PurchasesScreenV3(vm: AppViewModel, nav: NavHostController) {
    val orders by vm.purchaseOrders.collectAsStateWithLifecycle()
    val allLines by vm.purchases.collectAsStateWithLifecycle()
    val period by vm.selectedAccountingPeriod.collectAsStateWithLifecycle()
    var tab by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }

    val periodOrders = if (period == null) emptyList() else orders.filter { it.purchaseDateEpochDay in period!!.startEpochDay..period!!.endEpochDay }
    val rows = periodOrders.map { order -> order to allLines.filter { it.purchaseOrderId == order.id } }
    val pendingCount = rows.count { (_, lines) -> purchaseOrderStatusV3(lines) in PendingReceiptStatusesV3 }
    val receivedCount = rows.count { (_, lines) -> purchaseOrderStatusV3(lines) == "RECEIVED" }
    val cancelledRefundedCount = rows.count { (_, lines) -> isCancelledOrRefundedOrderV3(lines) }
    val filtered = rows.filter { (order, lines) ->
        val status = purchaseOrderStatusV3(lines)
        val statusMatches = when (tab) {
            0 -> status in PendingReceiptStatusesV3
            1 -> status == "RECEIVED"
            2 -> isCancelledOrRefundedOrderV3(lines)
            else -> true
        }
        val q = query.trim()
        val queryMatches = q.isBlank() || order.supplier.contains(q, true) || order.orderNumber.contains(q, true) || lines.any { it.item.contains(q, true) || it.notes.contains(q, true) }
        statusMatches && queryMatches
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { TopAppBar(title = { ScreenTitle("Purchases") }, windowInsets = WindowInsets(0, 0, 0, 0)) },
        floatingActionButton = { FloatingActionButton({ nav.navigate("purchase/new") }) { Icon(Icons.Default.Add, "New purchase") } }
    ) { inner ->
        LazyColumn(Modifier.padding(inner).fillMaxSize().testTag("purchases-list"),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 88.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
              Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            AccountingPeriodSelector(vm, Modifier.padding(vertical = 4.dp))
            OutlinedButton(
                onClick = { nav.navigate("invoice-finder") },
                modifier = Modifier.fillMaxWidth()
            ) { Icon(Icons.Default.FindInPage, null); Text(" Invoice Finder") }
            ScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
                Tab(tab == 0, { tab = 0 }, text = { Text("Pending receipts") })
                Tab(tab == 1, { tab = 1 }, text = { Text("Received") })
                Tab(tab == 2, { tab = 2 }, text = { Text("Cancelled / refunded") })
                Tab(tab == 3, { tab = 3 }, text = { Text("All") })
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Filter by supplier, item or order") },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = { if (query.isNotBlank()) IconButton({ query = "" }) { Icon(Icons.Default.Close, "Clear filter") } },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                singleLine = true
            )
            Text(
                when (tab) {
                    0 -> "Showing ${filtered.size} of $pendingCount pending receipt order${if (pendingCount == 1) "" else "s"}"
                    1 -> "Showing ${filtered.size} of $receivedCount received order${if (receivedCount == 1) "" else "s"}"
                    2 -> "Showing ${filtered.size} of $cancelledRefundedCount cancelled/refunded order${if (cancelledRefundedCount == 1) "" else "s"}"
                    else -> "Showing ${filtered.size} of ${rows.size} total order${if (rows.size == 1) "" else "s"}"
                },
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
            )
              }
            }
            if (filtered.isEmpty()) item {
                Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                    EmptyState("No purchase orders in this accounting period match this view")
                }
            }
            items(filtered, key = { it.first.id }) { (order, lines) -> PurchaseOrderCardV3(order, lines, nav, vm) }
        }
    }
}

@Composable
private fun PurchaseOrderCardV3(order: PurchaseOrderEntity, lines: List<PurchaseEntity>, nav: NavHostController, vm: AppViewModel) {
    val status = purchaseOrderStatusV3(lines)
    val isPending = status in PendingReceiptStatusesV3
    val canDuplicate = isPending || status == "RECEIVED"
    var menuExpanded by remember(order.id) { mutableStateOf(false) }
    var confirmDelete by remember(order.id) { mutableStateOf(false) }
    val totalGross = lines.sumOf { it.grossPence } + order.deliveryGrossPence
    val totalQty = lines.sumOf { it.quantity }
    val received = lines.sumOf { it.receivedQty }
    val returned = lines.sumOf { it.returnedQty }
    val partialCredits = lines.filter { it.partialRefund }.sumOf { it.refundNetPence + it.refundVatPence }
    val itemText = when {
        lines.isEmpty() -> "No items"
        lines.size == 1 -> "${lines.first().item} × ${lines.first().quantity}"
        else -> lines.take(2).joinToString(" • ") { "${it.item} × ${it.quantity}" } + if (lines.size > 2) " • +${lines.size - 2} more" else ""
    }

    ElevatedCard(Modifier.fillMaxWidth(), onClick = { nav.navigate("purchase/${order.id}") }) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(order.supplier, fontWeight = FontWeight.SemiBold)
                    Text(buildString { append(displayDate(order.purchaseDateEpochDay)); if (order.orderNumber.isNotBlank()) append(" • ${order.orderNumber}") }, style = MaterialTheme.typography.bodySmall)
                }
                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "Purchase order actions")
                    }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        if (canDuplicate) {
                            DropdownMenuItem(
                                text = { Text("Duplicate order") },
                                leadingIcon = { Icon(Icons.Default.ContentCopy, null) },
                                onClick = {
                                    menuExpanded = false
                                    nav.navigate("purchase/duplicate/${order.id}")
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Delete purchase") },
                            leadingIcon = { Icon(Icons.Default.DeleteOutline, null) },
                            onClick = {
                                menuExpanded = false
                                confirmDelete = true
                            }
                        )
                    }
                }
            }
            Text(status.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() },
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            Text(itemText)
            Text("${lines.size} item line${if (lines.size == 1) "" else "s"} • Qty $totalQty • ${formatMoney(totalGross)} • ${VatTypes.label(order.vatType)}", style = MaterialTheme.typography.bodySmall)
            if (order.deliveryGrossPence > 0) Text("Includes delivery ${formatMoney(order.deliveryGrossPence)} (non-inventory)", style = MaterialTheme.typography.bodySmall)
            Text("Received $received • Returned $returned", style = MaterialTheme.typography.bodySmall)
            if (partialCredits > 0) Text("Partial refund credits ${formatMoney(partialCredits)}", style = MaterialTheme.typography.bodySmall)
            if (isPending) {
                TextButton({ vm.markReceivedAllOrder(order.id) }) {
                    Icon(Icons.Default.CheckCircle, null)
                    Spacer(Modifier.width(5.dp))
                    Text("Receive all remaining items")
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this purchase?") },
            text = {
                Text("This permanently removes the purchase and its item lines from the app and future Excel exports. It can only be deleted if none of its stock has been used on a sales invoice.")
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.deletePurchaseOrder(order.id)
                    confirmDelete = false
                }) { Text("Delete") }
            },
            dismissButton = { TextButton({ confirmDelete = false }) { Text("Cancel") } }
        )
    }
}

private data class PurchaseLineFormV3(
    val id: Long = 0,
    val item: String = "",
    val quantity: String = "1",
    val gross: String = "",
    val notes: String = "",
    val received: String = "",
    val cancelled: String = "",
    val returned: String = "",
    val refundExpected: String = "",
    val refundReceived: String = "",
    val partialRefund: Boolean = false,
    val refundNet: String = "",
    val refundVat: String = ""
)

@Composable
private fun PurchaseOrderEditorV3(vm: AppViewModel, nav: NavHostController, id: Long, duplicateFromId: Long = 0L) {
    val orders by vm.purchaseOrders.collectAsStateWithLifecycle()
    val allLines by vm.purchases.collectAsStateWithLifecycle()
    val order = orders.firstOrNull { it.id == id }
    val duplicateOrder = orders.firstOrNull { it.id == duplicateFromId }
    val sourceOrder = order ?: duplicateOrder
    val sourceLines = allLines.filter { it.purchaseOrderId == (if (id > 0) id else duplicateFromId) }.sortedBy { it.id }
    val isDuplicate = duplicateFromId > 0L

    if (id > 0 && (order == null || sourceLines.isEmpty())) { LoadingScreen(); return }
    if (isDuplicate && (duplicateOrder == null || sourceLines.isEmpty())) { LoadingScreen(); return }

    var date by remember(sourceOrder?.id, isDuplicate) { mutableStateOf(editDate(sourceOrder?.purchaseDateEpochDay ?: epochDayToday())) }
    var supplier by remember(sourceOrder?.id, isDuplicate) { mutableStateOf(sourceOrder?.supplier.orEmpty()) }
    var orderNo by remember(sourceOrder?.id, isDuplicate) { mutableStateOf(if (isDuplicate) "" else sourceOrder?.orderNumber.orEmpty()) }
    var account by remember(sourceOrder?.id, isDuplicate) { mutableStateOf(sourceOrder?.accountUsername.orEmpty()) }
    var vatType by remember(sourceOrder?.id, isDuplicate) { mutableStateOf(sourceOrder?.vatType ?: VatTypes.STANDARD) }
    var deliveryCharge by remember(sourceOrder?.id, isDuplicate) { mutableStateOf(formatMoneyPlain(if (isDuplicate) 0L else sourceOrder?.deliveryGrossPence ?: 0L)) }
    var payment by remember(sourceOrder?.id, isDuplicate) { mutableStateOf(sourceOrder?.paymentMethod.orEmpty()) }
    var orderNotes by remember(sourceOrder?.id, isDuplicate) { mutableStateOf(if (isDuplicate) "" else sourceOrder?.notes.orEmpty()) }
    var attachment by remember { mutableStateOf<Uri?>(null) }

    val forms = remember(sourceOrder?.id, sourceLines.size, isDuplicate) {
        mutableStateListOf<PurchaseLineFormV3>().apply {
            if (sourceLines.isNotEmpty()) sourceLines.forEach { line ->
                val legacyDuplicatedOrderNote = sourceOrder?.notes?.trim().orEmpty()
                add(PurchaseLineFormV3(
                    id = if (isDuplicate) 0L else line.id,
                    item = line.item,
                    quantity = line.quantity.toString(),
                    gross = formatMoneyPlain(unitGrossFromStoredLineV3(line.grossPence, line.quantity)),
                    // IMEI/serial notes are unit-specific, so deliberately clear them on a duplicate.
                    notes = if (isDuplicate) "" else line.notes.trim().takeUnless { it.isNotBlank() && it == legacyDuplicatedOrderNote }.orEmpty(),
                    received = if (isDuplicate) "" else line.receivedQty.takeIf { it > 0 }?.toString().orEmpty(),
                    cancelled = if (isDuplicate) "" else line.cancelledQty.takeIf { it > 0 }?.toString().orEmpty(),
                    returned = if (isDuplicate) "" else line.returnedQty.takeIf { it > 0 }?.toString().orEmpty(),
                    refundExpected = if (isDuplicate) "" else line.refundExpectedPence.takeIf { it > 0 && !line.partialRefund }?.let(::formatMoneyPlain).orEmpty(),
                    refundReceived = if (isDuplicate) "" else line.refundReceivedPence.takeIf { it > 0 && !line.partialRefund }?.let(::formatMoneyPlain).orEmpty(),
                    partialRefund = if (isDuplicate) false else line.partialRefund,
                    refundNet = if (isDuplicate) "" else line.refundNetPence.takeIf { it > 0 && line.partialRefund }?.let(::formatMoneyPlain).orEmpty(),
                    refundVat = if (isDuplicate) "" else line.refundVatPence.takeIf { it > 0 && line.partialRefund }?.let(::formatMoneyPlain).orEmpty()
                ))
            } else add(PurchaseLineFormV3())
        }
    }

    var scanningItem by remember(sourceOrder?.id, isDuplicate) { mutableIntStateOf(-1) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { attachment = it }
    val deliveryPence = runCatching { moneyToPence(deliveryCharge.ifBlank { "0" }) }.getOrNull()
    val deliveryValid = deliveryPence != null && deliveryPence >= 0
    val itemBreakdowns = forms.map { form ->
        val unitGross = runCatching { moneyToPence(form.gross) }.getOrDefault(0)
        val quantity = (form.quantity.toIntOrNull() ?: 0).coerceAtLeast(0)
        breakdownFromGross(unitGross * quantity.toLong(), vatType)
    }
    val deliveryBreakdown = breakdownFromGross(deliveryPence?.coerceAtLeast(0) ?: 0L, vatType)
    val totalBreakdown = VatBreakdown(
        itemBreakdowns.sumOf { it.netPence } + deliveryBreakdown.netPence,
        itemBreakdowns.sumOf { it.vatPence } + deliveryBreakdown.vatPence,
        itemBreakdowns.sumOf { it.grossPence } + deliveryBreakdown.grossPence,
        itemBreakdowns.sumOf { it.reverseVatPence } + deliveryBreakdown.reverseVatPence
    )
    val totalQty = forms.sumOf { it.quantity.toIntOrNull() ?: 0 }
    val extraImeis = forms.any { form ->
        ImeiBarcodeRules.existingIdentifiers(form.notes).size > (form.quantity.toIntOrNull() ?: 0)
    }
    val title = when { isDuplicate -> "Duplicate purchase"; id == 0L -> "New purchase"; else -> "Edit purchase" }

    // Keep the purchase editor's unsaved fields in memory while the scanner is open.
    if (scanningItem in forms.indices) {
        val target = forms[scanningItem]
        PurchaseImeiScannerScreen(
            itemName = target.item,
            initialCodes = ImeiBarcodeRules.existingIdentifiers(target.notes),
            codesOnOtherItems = forms.filterIndexed { index, _ -> index != scanningItem }
                .flatMap { ImeiBarcodeRules.existingIdentifiers(it.notes) }.toSet(),
            onApply = { scanned ->
                val current = forms[scanningItem]
                forms[scanningItem] = current.copy(
                    notes = ImeiBarcodeRules.replaceIdentifiersInNotes(current.notes, scanned)
                )
                scanningItem = -1
            },
            onDismiss = { scanningItem = -1 }
        )
        return
    }

    ScreenScaffold(title, onBack = { nav.popBackStack() }) { inner ->
        Column(Modifier.padding(inner).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (isDuplicate) {
                ElevatedCard(Modifier.fillMaxWidth()) {
                    Text(
                        "Copied from ${duplicateOrder?.orderNumber.orEmpty().ifBlank { "the original order" }}. Order number, order notes, item IMEI/serial notes, receipt/refund fields, delivery charge and invoice attachment are intentionally blank. Enter the new order-specific details before saving.",
                        Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
            Text("Purchase details", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            FormField("Purchase date (DD/MM/YYYY)", date, { date = it })
            FormField("Supplier / Store", supplier, { supplier = it })
            FormField("Order number", orderNo, { orderNo = it })
            FormField("Email / Username", account, { account = it })
            VatSelector(vatType) { vatType = it }
            FormField("Payment method", payment, { payment = it })

            HorizontalDivider()
            Text("Items purchased", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("Enter the gross purchase cost for one unit. The app multiplies it by Quantity to calculate the line total, net amount and VAT.", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
            Text("Use the scan button on each purchase item to capture IMEIs with the camera. Scan the primary IMEI per handset; match the number of devices to Quantity. Item notes and identifiers also follow stock into the sales invoice.", style = MaterialTheme.typography.bodySmall)

            forms.forEachIndexed { index, form ->
                PurchaseLineCardV3(index, form, vatType, forms.size > 1, { forms[index] = it }, { if (forms.size > 1) forms.removeAt(index) }, { scanningItem = index })
            }

            OutlinedButton({ forms.add(PurchaseLineFormV3()) }, Modifier.fillMaxWidth()) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(6.dp)); Text("Add another item") }

            HorizontalDivider()
            Text("Order delivery", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            DecimalFieldV3("Delivery charge (gross £)", deliveryCharge, Modifier.fillMaxWidth()) { deliveryCharge = it }
            Text("Defaults to £0.00. Uses the purchase VAT treatment selected above; included in purchase totals and VAT reports, never in stock or IMEI quantities.", style = MaterialTheme.typography.bodySmall)
            if (!deliveryValid) Text("Enter a valid delivery charge of £0.00 or more.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            if ((deliveryPence ?: 0L) > 0) Text("Delivery net ${formatMoney(deliveryBreakdown.netPence)} • VAT ${formatMoney(deliveryBreakdown.vatPence)}", style = MaterialTheme.typography.bodySmall)

            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Purchase total", style = MaterialTheme.typography.labelLarge)
                    Text(formatMoney(totalBreakdown.grossPence), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text("${forms.size} item line${if (forms.size == 1) "" else "s"} • $totalQty total units • Delivery ${formatMoney(deliveryBreakdown.grossPence)}")
                    Text("Net ${formatMoney(totalBreakdown.netPence)} • VAT ${formatMoney(totalBreakdown.vatPence)}", style = MaterialTheme.typography.bodySmall)
                }
            }

            FormField("Order notes (optional - not carried to sales invoice)", orderNotes, { orderNotes = it }, singleLine = false)
            OutlinedButton({ picker.launch("*/*") }, Modifier.fillMaxWidth()) {
                Icon(Icons.Default.AttachFile, null); Spacer(Modifier.width(6.dp))
                Text(if (attachment != null) "New invoice selected" else if (!isDuplicate && !order?.invoicePath.isNullOrBlank()) "Replace purchase invoice" else "Attach purchase invoice (optional)")
            }
            if (id > 0 && !isDuplicate) {
                OutlinedButton({ nav.navigate("invoice-finder/purchase/" + id) }, Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.width(6.dp))
                    Text("View / manage multiple invoices")
                }
            }

            if (extraImeis) {
                Text("There are more scanned IMEIs / serials than purchased units on at least one item. Adjust Quantity or remove the extra scans before saving.",
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            Button(
                onClick = {
                    vm.savePurchaseOrder(
                        value = PurchaseOrderDraft(
                            id = if (isDuplicate) 0L else id,
                            dateEpochDay = parseDateOrToday(date),
                            supplier = supplier,
                            orderNumber = orderNo,
                            accountUsername = account,
                            vatType = vatType,
                            paymentMethod = payment,
                            notes = orderNotes,
                            deliveryGrossPence = deliveryPence ?: 0L,
                            items = forms.map { form ->
                                val quantity = form.quantity.toIntOrNull() ?: 0
                                val unitGross = runCatching { moneyToPence(form.gross) }.getOrDefault(0)
                                PurchaseItemDraft(
                                    id = if (isDuplicate) 0L else form.id,
                                    item = form.item,
                                    quantity = quantity,
                                    grossPence = unitGross * quantity.coerceAtLeast(0).toLong(),
                                    receivedQty = form.received.toIntOrNull() ?: 0,
                                    cancelledQty = form.cancelled.toIntOrNull() ?: 0,
                                    returnedQty = form.returned.toIntOrNull() ?: 0,
                                    refundExpectedPence = if (form.partialRefund) 0 else runCatching { moneyToPence(form.refundExpected) }.getOrDefault(0),
                                    refundReceivedPence = if (form.partialRefund) 0 else runCatching { moneyToPence(form.refundReceived) }.getOrDefault(0),
                                    partialRefund = form.partialRefund,
                                    refundNetPence = if (form.partialRefund) runCatching { moneyToPence(form.refundNet) }.getOrDefault(0) else 0,
                                    refundVatPence = if (form.partialRefund) runCatching { moneyToPence(form.refundVat) }.getOrDefault(0) else 0
                                )
                            },
                            existingInvoicePath = if (isDuplicate) null else order?.invoicePath
                        ),
                        attachmentUri = attachment,
                        itemNotes = forms.map { it.notes }
                    ) { nav.popBackStack() }
                },
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                enabled = deliveryValid && !extraImeis
            ) { Icon(Icons.Default.Save, null); Spacer(Modifier.width(6.dp)); Text("Save purchase") }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun PurchaseLineCardV3(index: Int, form: PurchaseLineFormV3, vatType: String, canDelete: Boolean, onChange: (PurchaseLineFormV3) -> Unit, onDelete: () -> Unit, onScan: () -> Unit) {
    val qty = form.quantity.toIntOrNull() ?: 0
    val unitGrossPence = runCatching { moneyToPence(form.gross) }.getOrDefault(0)
    val lineGrossPence = unitGrossPence * qty.coerceAtLeast(0).toLong()
    val refundNet = runCatching { moneyToPence(form.refundNet) }.getOrDefault(0)
    val refundVat = runCatching { moneyToPence(form.refundVat) }.getOrDefault(0)

    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Item ${index + 1}", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (canDelete) IconButton(onDelete) { Icon(Icons.Default.DeleteOutline, "Remove item") }
            }
            FormField("Item", form.item, { onChange(form.copy(item = it)) })
            ResponsiveMoneyQuantityFields(form, onChange)
            if (unitGrossPence > 0 && qty > 0) {
                Text("Line gross ${formatMoney(lineGrossPence)} • $qty × ${formatMoney(unitGrossPence)}", style = MaterialTheme.typography.bodySmall)
            }
            FormField("Item notes / IMEI / serial number", form.notes, { onChange(form.copy(notes = it)) }, singleLine = false)
            OutlinedButton(onClick = onScan, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.QrCodeScanner, null)
                Spacer(Modifier.width(8.dp))
                Text("Scan IMEI / serial barcodes")
            }
            val imeiCount = ImeiBarcodeRules.existingIdentifiers(form.notes).size
            if (imeiCount > 0) {
                Text("$imeiCount IMEI / serial identifier" + (if (imeiCount == 1) "" else "s") + " attached to this item",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                if (imeiCount != qty) {
                    Text("Quantity is $qty but there are $imeiCount scanned identifiers. Use one primary IMEI per phone and update Quantity to match before saving.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }

            HorizontalDivider()
            Text("Receipt / return / refund tracking", style = MaterialTheme.typography.labelLarge)
            Text("New order awaiting delivery? Leave Received, Cancelled, Returned and refund fields blank. The order will remain Pending Receipt.", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
            ResponsiveTrackingFields(form, onChange)

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(form.partialRefund, { onChange(form.copy(partialRefund = it)) })
                Column(Modifier.weight(1f)) {
                    Text("Partial refund / price adjustment", fontWeight = FontWeight.SemiBold)
                    Text("Use when you keep the item but the supplier refunds part of its price.", style = MaterialTheme.typography.bodySmall)
                }
            }

            if (form.partialRefund) {
                Text("Enter the refund exactly as credited. Net and VAT are separate because a supplier may refund net only with £0 VAT. Stock quantity is not reduced.", style = MaterialTheme.typography.bodySmall)
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    if (maxWidth < 340.dp || LocalDensity.current.fontScale > 1.15f) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            DecimalFieldV3("Refund net £", form.refundNet, Modifier.fillMaxWidth()) { onChange(form.copy(refundNet = it)) }
                            DecimalFieldV3("Refund VAT £", form.refundVat, Modifier.fillMaxWidth()) { onChange(form.copy(refundVat = it)) }
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DecimalFieldV3("Refund net £", form.refundNet, Modifier.weight(1f)) { onChange(form.copy(refundNet = it)) }
                            DecimalFieldV3("Refund VAT £", form.refundVat, Modifier.weight(1f)) { onChange(form.copy(refundVat = it)) }
                        }
                    }
                }
                Text("Total partial refund ${formatMoney(refundNet + refundVat)} • Net ${formatMoney(refundNet)} • VAT ${formatMoney(refundVat)}${if (vatType == VatTypes.REVERSE && refundNet > 0) " • reverse VAT adjustment ${formatMoney(breakdownFromGross(refundNet, VatTypes.REVERSE).reverseVatPence)}" else ""}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
            } else {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    if (maxWidth < 340.dp || LocalDensity.current.fontScale > 1.15f) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            DecimalFieldV3("Refund expected £", form.refundExpected, Modifier.fillMaxWidth()) { onChange(form.copy(refundExpected = it)) }
                            DecimalFieldV3("Refund received £", form.refundReceived, Modifier.fillMaxWidth()) { onChange(form.copy(refundReceived = it)) }
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DecimalFieldV3("Refund expected £", form.refundExpected, Modifier.weight(1f)) { onChange(form.copy(refundExpected = it)) }
                            DecimalFieldV3("Refund received £", form.refundReceived, Modifier.weight(1f)) { onChange(form.copy(refundReceived = it)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ResponsiveMoneyQuantityFields(form: PurchaseLineFormV3, onChange: (PurchaseLineFormV3) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 340.dp || LocalDensity.current.fontScale > 1.15f) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberFieldV3("Quantity", form.quantity, Modifier.fillMaxWidth()) { onChange(form.copy(quantity = it)) }
                DecimalFieldV3("Unit gross £", form.gross, Modifier.fillMaxWidth()) { onChange(form.copy(gross = it)) }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberFieldV3("Quantity", form.quantity, Modifier.weight(1f)) { onChange(form.copy(quantity = it)) }
                DecimalFieldV3("Unit gross £", form.gross, Modifier.weight(2f)) { onChange(form.copy(gross = it)) }
            }
        }
    }
}

@Composable
private fun ResponsiveTrackingFields(form: PurchaseLineFormV3, onChange: (PurchaseLineFormV3) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 390.dp || LocalDensity.current.fontScale > 1.15f) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberFieldV3("Received", form.received, Modifier.fillMaxWidth()) { onChange(form.copy(received = it)) }
                NumberFieldV3("Cancelled", form.cancelled, Modifier.fillMaxWidth()) { onChange(form.copy(cancelled = it)) }
                NumberFieldV3("Returned", form.returned, Modifier.fillMaxWidth()) { onChange(form.copy(returned = it)) }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                NumberFieldV3("Received", form.received, Modifier.weight(1f)) { onChange(form.copy(received = it)) }
                NumberFieldV3("Cancelled", form.cancelled, Modifier.weight(1f)) { onChange(form.copy(cancelled = it)) }
                NumberFieldV3("Returned", form.returned, Modifier.weight(1f)) { onChange(form.copy(returned = it)) }
            }
        }
    }
}

@Composable
private fun NumberFieldV3(label: String, value: String, modifier: Modifier, onValue: (String) -> Unit) {
    OutlinedTextField(value, onValue, label = { Text(label) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = modifier, singleLine = true)
}

@Composable
private fun DecimalFieldV3(label: String, value: String, modifier: Modifier, onValue: (String) -> Unit) {
    OutlinedTextField(value, onValue, label = { Text(label) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = modifier, singleLine = true)
}

@Composable
private fun InventoryScreenV3(vm: AppViewModel) {
    val inv by vm.inventory.collectAsStateWithLifecycle()
    val pending by vm.pendingInventory.collectAsStateWithLifecycle()
    var tab by remember { mutableIntStateOf(0) }
    val available = inv.filter { it.available > 0 }
    ScreenScaffold("Inventory") { inner ->
        Column(Modifier.padding(inner).fillMaxSize()) {
            TabRow(selectedTabIndex = tab) {
                Tab(tab == 0, { tab = 0 }, text = { Text("In Stock") })
                Tab(tab == 1, { tab = 1 }, text = { Text("Pending Receipt") })
            }
            if (tab == 0) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item {
                        ElevatedCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text("Inventory purchase cost · " + available.sumOf { it.available } + " units",
                                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Text("Gross purchase value  " + formatMoney(available.sumOf { it.inventoryGrossCostPence }),
                                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                                Text("Net purchase value  " + formatMoney(available.sumOf { it.inventoryNetCostPence }),
                                    style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    if (available.isEmpty()) item { EmptyState("No available inventory") }
                    items(available, key = { it.item.lowercase() }) { row ->
                        ElevatedCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(row.item, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                    Text("Qty " + row.available, fontWeight = FontWeight.Medium)
                                }
                                Text("Gross cost  " + formatMoney(row.inventoryGrossCostPence) +
                                    "  •  Net cost  " + formatMoney(row.inventoryNetCostPence),
                                    style = MaterialTheme.typography.bodyMedium)
                                Text("Purchased " + row.purchased + " • Received " + row.received +
                                    " • Sold " + row.sold + " • Supplier returns " + row.supplierReturned,
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            } else {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item {
                        ElevatedCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text("Pending inventory · " + pending.sumOf { it.quantity } + " units",
                                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Text("Gross purchase value  " + formatMoney(pending.sumOf { it.grossCostPence }),
                                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                                Text("Net purchase value  " + formatMoney(pending.sumOf { it.netCostPence }),
                                    style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    if (pending.isEmpty()) item { EmptyState("No stock awaiting receipt") }
                    items(pending, key = { it.item.lowercase() }) { row ->
                        ElevatedCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(row.item, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                    Text("Pending " + row.quantity, fontWeight = FontWeight.Medium)
                                }
                                Text("Gross cost  " + formatMoney(row.grossCostPence) +
                                    "  •  Net cost  " + formatMoney(row.netCostPence),
                                    style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun unitGrossFromStoredLineV3(lineGrossPence: Long, quantity: Int): Long {
    if (quantity <= 1) return lineGrossPence
    return (lineGrossPence + quantity / 2L) / quantity.toLong()
}

private fun isCancelledOrRefundedOrderV3(lines: List<PurchaseEntity>): Boolean {
    if (lines.isEmpty() || purchaseOrderStatusV3(lines) in PendingReceiptStatusesV3) return false
    return lines.any { line ->
        line.cancelledQty > 0 ||
            line.returnedQty > 0 ||
            line.partialRefund ||
            line.refundExpectedPence > 0 ||
            line.refundReceivedPence > 0 ||
            line.status in setOf("CANCELLED", "RETURNED", "REFUND_PENDING", "REFUND_RECEIVED")
    }
}

private fun purchaseOrderStatusV3(lines: List<PurchaseEntity>): String {
    if (lines.isEmpty()) return "RECEIPT_PENDING"
    if (lines.any { it.status == "REFUND_PENDING" }) return "REFUND_PENDING"
    val receiptPending = lines.any { it.status in PendingReceiptStatusesV3 }
    if (receiptPending) return if (lines.any { it.receivedQty > 0 }) "PARTIALLY_RECEIVED" else "RECEIPT_PENDING"
    if (lines.all { it.status == "CANCELLED" }) return "CANCELLED"
    if (lines.any { it.status == "RETURNED" }) return "RETURNED"
    if (lines.any { it.status == "REFUND_RECEIVED" }) return "REFUND_RECEIVED"
    return "RECEIVED"
}
