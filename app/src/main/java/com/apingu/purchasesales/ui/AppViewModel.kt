package com.apingu.purchasesales.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.apingu.purchasesales.PurchaseSalesApplication
import com.apingu.purchasesales.data.*
import com.apingu.purchasesales.cloud.CloudMutationGate
import com.apingu.purchasesales.util.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.io.File

class AppViewModel(app: Application, private val repo: AppRepository, private val workspace: BusinessWorkspace = (app as PurchaseSalesApplication).workspaces.workspace(LEGACY_BUSINESS)) : AndroidViewModel(app) {
    val storageContext: Context get() = workspace.context
    private val context: Context get() = storageContext
    private val dao = workspace.database.dao()
    private val sharedDao = workspace.sharedDatabase.dao()

    val business = repo.business.map { it ?: BusinessEntity() }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), BusinessEntity())
    val accountingPeriods = repo.accountingPeriods.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val customers = repo.customers.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val purchaseOrders = repo.purchaseOrders.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val purchases = repo.purchases.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val purchaseInvoices = repo.purchaseInvoices.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val pendingInvoiceCandidates = repo.pendingInvoiceCandidates.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val emailAccounts = repo.emailAccounts.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val _finderProgress = MutableStateFlow("")
    val finderProgress: StateFlow<String> = _finderProgress
    private val _finderRunning = MutableStateFlow(false)
    val finderRunning: StateFlow<Boolean> = _finderRunning

    private val _connectingImap = MutableStateFlow(false)
    val connectingImap: StateFlow<Boolean> = _connectingImap

    /** Verify password with Gmail over TLS BEFORE persisting it or marking account connected. */
    fun connectGmailAppPassword(address: String, inputPassword: String, onSuccess: () -> Unit = {}) {
        if (_connectingImap.value) return
        viewModelScope.launch {
            _connectingImap.value = true
            val email = address.trim().lowercase(java.util.Locale.ROOT)
            try {
                val password = com.apingu.purchasesales.mail.GmailImapCredentials
                    .requireAppPassword(inputPassword)
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    com.apingu.purchasesales.mail.GmailImapSession(email, password).use { }
                    com.apingu.purchasesales.mail.GmailImapCredentials.save(context, email, password)
                }
                try {
                    CloudMutationGate.mutate(context) { saveConnectedMailbox(email, "GMAIL_IMAP") }
                } catch (ex: Exception) {
                    com.apingu.purchasesales.mail.GmailImapCredentials.remove(context, email)
                    throw ex
                }
                _message.value = "Gmail connected: " + email
                onSuccess()
            } catch (ex: Exception) {
                _message.value = ex.message ?: "Unable to connect to Gmail IMAP"
            } finally {
                _connectingImap.value = false
            }
        }
    }

    fun connectGmailToken(token: String, expectedAddress: String = "") = action("Gmail account connected") {
        val email = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.apingu.purchasesales.mail.MailOAuth.verifiedGmailAddress(token)
        }
        require(expectedAddress.isBlank() || email.equals(expectedAddress.trim(), ignoreCase = true)) {
            "Google authenticated " + email + " rather than requested " + expectedAddress
        }
        saveConnectedMailbox(email, "GMAIL")
    }

    fun completeMicrosoftConnection(data: android.content.Intent) = action("Microsoft mailbox connected") {
        val (address, provider) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.apingu.purchasesales.mail.MailOAuth.completeMicrosoft(context, data)
        }
        saveConnectedMailbox(address, provider)
    }

    private suspend fun saveConnectedMailbox(email: String, provider: String) {
        val existing = sharedDao.getEmailAccount(email)
        require(existing == null || existing.provider == provider ||
            setOf(existing.provider, provider) == setOf("GMAIL", "GMAIL_IMAP")) {
            "This email is already linked using another provider"
        }
        val entry = EmailAccountEntity(
            id = existing?.id ?: 0,
            emailAddress = email, provider = provider,
            displayName = email, isEnabled = true, connectionState = "CONNECTED"
        )
        if (existing == null) sharedDao.insertEmailAccount(entry) else sharedDao.updateEmailAccount(entry)
    }

    fun disconnectMailbox(account: EmailAccountEntity) = action("Email account disconnected") {
        if (account.provider == "GMAIL_IMAP") {
            com.apingu.purchasesales.mail.GmailImapCredentials.remove(context, account.emailAddress)
        } else {
            com.apingu.purchasesales.mail.MailCredentialVault.remove(context, account.emailAddress)
        }
        sharedDao.updateEmailAccount(account.copy(isEnabled = false, connectionState = "DISCONNECTED"))
    }

    fun reportMailboxError(error: String) { _message.value = error }

    fun runInvoiceFinder() {
        if (_finderRunning.value) return
        viewModelScope.launch {
            _finderRunning.value = true
            _finderProgress.value = "Searching eligible connected purchasing mailboxes..."
            try {
                val result = CloudMutationGate.mutate(context) {
                    com.apingu.purchasesales.mail.InvoiceEmailFinder(
                        context, workspace.database, workspace.sharedDatabase
                    ).scan()
                }
                val summary = "Checked " + result.purchasesChecked + " purchases • " +
                    result.newCandidates + " new invoice(s) • " + result.skippedPurchases + " skipped"
                val detail = if (result.errors.isEmpty()) "" else
                    "\n" + result.errors.take(3).joinToString("\n")
                _finderProgress.value = summary + detail
                _message.value = summary
            } catch (ex: Exception) {
                _finderProgress.value = ex.message ?: "Invoice scan failed"
                _message.value = _finderProgress.value
            } finally {
                _finderRunning.value = false
            }
        }
    }

    val sales = repo.sales.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val saleLines = repo.saleLines.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val allocations = repo.allocations.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val creditNotes = repo.creditNotes.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val saleReturns = repo.saleReturns.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val returnAllocations = repo.returnAllocations.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val creditNoteImeis = repo.creditNoteImeis.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val expenses = repo.expenses.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val expenseInvoices = repo.expenseInvoices.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val pendingExpenseInvoiceCandidates = repo.pendingExpenseInvoiceCandidates
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val selectedAccountingPeriod = combine(business, accountingPeriods) { b, periods ->
        periods.firstOrNull { it.id == b.selectedAccountingPeriodId }
            ?: periods.maxByOrNull { it.startEpochDay }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val inventory = combine(purchases, allocations, returnAllocations) { p, a, r -> buildInventory(p, a, r) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val pendingInventory = purchases.map(::buildPendingInventory)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private data class FinancePart(
        val p: List<PurchaseEntity>, val s: List<SaleEntity>, val l: List<SaleLineEntity>,
        val a: List<SaleAllocationEntity>, val r: List<SaleReturnEntity>
    )
    private data class FinancePart2(val f: FinancePart, val ra: List<SaleReturnAllocationEntity>, val e: List<ExpenseEntity>, val orders: List<PurchaseOrderEntity>)

    private val financePart = combine(purchases, sales, saleLines, allocations, saleReturns) { p, s, l, a, r -> FinancePart(p, s, l, a, r) }
    private val financePart2 = combine(financePart, returnAllocations, expenses, purchaseOrders) { f, ra, e, orders -> FinancePart2(f, ra, e, orders) }
    val summary = combine(selectedAccountingPeriod, financePart2) { period, d ->
        if (period == null) FinanceSummary()
        else buildFinanceSummary(period.startEpochDay, period.endEpochDay, d.f.p, d.f.s, d.f.l, d.f.a, d.f.r, d.ra, d.e, d.orders)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), FinanceSummary())

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()
    fun clearMessage() { _message.value = null }

    init { viewModelScope.launch { CloudMutationGate.mutate(context) { repo.ensureBusinessDefaults() } } }

    fun saveBusiness(value: BusinessEntity, onSuccess: () -> Unit = {}) = action("Business details saved", onSuccess) { repo.saveBusiness(value) }
    fun saveAccountingPeriod(value: AccountingPeriodEntity, onSuccess: () -> Unit = {}) = action("Accounting period saved", onSuccess) { repo.saveAccountingPeriod(value) }
    fun selectAccountingPeriod(value: AccountingPeriodEntity) = action("Accounting period changed") { repo.selectAccountingPeriod(value.id) }
    fun deleteAccountingPeriod(value: AccountingPeriodEntity, withData: Boolean = false, onSuccess: () -> Unit = {}) =
        action(if (withData) "Accounting period and transactions deleted (backup saved)" else "Accounting period deleted", onSuccess) {
            if (withData) repo.deleteAccountingPeriodWithData(value) else repo.deleteAccountingPeriod(value)
        }

    fun accountingPeriodDeletionPreview(value: AccountingPeriodEntity,
        onResult: (AccountingPeriodDeletionImpact) -> Unit) {
        viewModelScope.launch {
            runCatching { repo.accountingPeriodDeletionImpact(value) }
                .onSuccess(onResult)
                .onFailure { _message.value = it.message ?: "Unable to inspect accounting period" }
        }
    }

    fun saveCustomer(value: CustomerEntity, onSuccess: () -> Unit = {}) = action("Customer saved", onSuccess) { repo.addCustomer(value) }
    fun deleteCustomer(value: CustomerEntity) = action("Customer deleted") { repo.deleteCustomer(value) }

    fun savePurchaseOrder(
        value: PurchaseOrderDraft,
        attachmentUri: Uri?,
        itemNotes: List<String> = emptyList(),
        onSuccess: () -> Unit
    ) = action("Purchase saved", onSuccess) {
        val orderId = repo.savePurchaseOrder(value, attachmentUri)
        if (itemNotes.isNotEmpty()) persistPurchaseItemNotes(orderId, value.items, itemNotes)
        repo.enqueueSync()
        orderId
    }

    private suspend fun persistPurchaseItemNotes(orderId: Long, drafts: List<PurchaseItemDraft>, notes: List<String>) {
        val savedLines = dao.getPurchasesForOrder(orderId)
        val existingById = savedLines.associateBy { it.id }
        val requestedExistingIds = drafts.mapNotNull { it.id.takeIf { id -> id > 0 } }.toSet()
        val newLines = savedLines.filter { it.id !in requestedExistingIds }.sortedBy { it.id }.iterator()
        val now = System.currentTimeMillis()

        drafts.forEachIndexed { index, draft ->
            val target = if (draft.id > 0) existingById[draft.id] else if (newLines.hasNext()) newLines.next() else null
            if (target != null) {
                dao.updatePurchase(target.copy(notes = notes.getOrNull(index).orEmpty().trim(), updatedAtMillis = now))
            }
        }
    }

    fun markReceivedAllOrder(orderId: Long) = action("Purchase received") { repo.markReceivedAllOrder(orderId) }
    fun deletePurchaseOrder(orderId: Long) = action("Purchase deleted") { repo.deletePurchaseOrder(orderId) }

    fun addPurchaseInvoices(orderId: Long, uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            var added = 0
            var errors = 0
            var lastError = ""
            uris.distinct().forEach { uri ->
                runCatching { CloudMutationGate.mutate(context) { repo.attachAdditionalPurchaseInvoice(orderId, uri) } }
                    .onSuccess { added++ }
                    .onFailure { errors++; lastError = it.message ?: "Attachment could not be added" }
            }
            _message.value = when {
                errors == 0 -> "$added invoice${if (added == 1) "" else "s"} attached"
                added > 0 -> "$added invoices attached; $errors failed: $lastError"
                else -> "No invoice attached: $lastError"
            }
        }
    }

    fun setInvoiceWaived(orderId: Long, waived: Boolean) =
        action(if (waived) "Invoice waived" else "Invoice waiver removed") {
            repo.setInvoiceWaived(orderId, waived)
        }

    fun deletePurchaseInvoice(invoiceId: Long) =
        action("Invoice removed") { repo.removePurchaseInvoiceDocument(invoiceId) }

    fun rejectFoundInvoice(candidateId: Long) =
        action("Invoice suggestion rejected") { repo.rejectInvoiceCandidate(candidateId) }

    fun approveFoundInvoice(candidateId: Long) =
        action("Invoice approved and attached") { repo.approveInvoiceCandidate(candidateId) }

    fun savePurchase(value: PurchaseDraft, attachmentUri: Uri?, onSuccess: () -> Unit) = action("Purchase saved", onSuccess) { repo.savePurchase(value, attachmentUri) }
    fun markReceivedAll(value: PurchaseEntity) = action("Purchase received") { repo.markReceivedAll(value) }

    fun saveSale(value: SaleDraft, onSuccess: () -> Unit) {
        viewModelScope.launch {
            runCatching { prepareImeiSelectionGroups(value) }
                .onSuccess { groups ->
                    val choiceGroups = groups.filter { it.requiredQuantity < it.totalAvailableQuantity }
                    if (choiceGroups.isEmpty()) {
                        val automatic = groups.associate { group ->
                            group.key to group.candidates.take(group.requiredQuantity)
                        }
                        completeSale(value, automatic, onSuccess)
                    } else {
                        ImeiSelectionCoordinator.show(
                            ImeiSelectionRequest(groups = choiceGroups) { selectedIds ->
                                val resolved = groups.associate { group ->
                                    val identifiers = if (group.requiredQuantity < group.totalAvailableQuantity) {
                                        selectedIds[group.key].orEmpty()
                                    } else {
                                        group.candidates.take(group.requiredQuantity).map { it.identifier }.toSet()
                                    }
                                    group.key to group.candidates.filter { it.identifier in identifiers }
                                }
                                completeSale(value, resolved, onSuccess)
                            }
                        )
                    }
                }
                .onFailure { _message.value = it.message ?: "Something went wrong" }
        }
    }

    private fun completeSale(
        value: SaleDraft,
        selectedByItem: Map<String, List<ImeiCandidate>>,
        onSuccess: () -> Unit
    ) {
        viewModelScope.launch {
            runCatching { CloudMutationGate.mutate(context) {
                val oldLineIds = if (value.id > 0) dao.getSaleLinesForSale(value.id).map { it.id } else emptyList()
                val saleId = repo.saveSale(value)
                oldLineIds.forEach { ImeiAssignmentStore.clear(context, it) }
                applyImeiSelections(saleId, selectedByItem)
                refreshTraceableInvoice(saleId)
                repo.enqueueSync()
                saleId
            } }.onSuccess {
                _message.value = "Invoice generated"
                onSuccess()
            }.onFailure {
                _message.value = it.message ?: "Something went wrong"
            }
        }
    }

    private suspend fun prepareImeiSelectionGroups(value: SaleDraft): List<ImeiSelectionGroup> {
        val allPurchases = dao.getPurchases()
        val allOrders = dao.getPurchaseOrders().associateBy { it.id }
        val allAllocations = dao.getSaleAllocations()
        val allReturnAllocations = dao.getSaleReturnAllocations()
        val allReturns = dao.getSaleReturns()
        val allCreditImeis = dao.getCreditNoteImeis()
        val currentLines = if (value.id > 0) dao.getSaleLinesForSale(value.id) else emptyList()
        val currentLineIds = currentLines.map { it.id }.toSet()

        val returnedByAllocation = allReturnAllocations.groupBy { it.saleAllocationId }
            .mapValues { (_, rows) -> rows.sumOf { it.quantity } }
        val allocationsOutsideCurrent = allAllocations.filter { it.saleLineId !in currentLineIds }
        val netSoldByPurchase = allocationsOutsideCurrent.groupBy { it.purchaseId }.mapValues { (_, rows) ->
            rows.sumOf { allocation ->
                (allocation.quantity - (returnedByAllocation[allocation.id] ?: 0)).coerceAtLeast(0)
            }
        }

        val restockedReturns = allReturns.filter { it.restock && it.saleLineId !in currentLineIds }
        val restockedByLine = restockedReturns
            .groupBy { it.saleLineId }
            .mapValues { (_, rows) -> rows.sumOf { it.quantity } }
        val restockedReturnIds = restockedReturns.map { it.id }.toSet()
        val exactRestockedByLine = allCreditImeis
            .filter { it.saleReturnId in restockedReturnIds }
            .groupBy { it.saleLineId }
            .mapValues { (_, rows) -> rows.map { it.identifier }.toSet() }

        val exactUsedIdentifiers = mutableSetOf<String>()
        dao.getSaleLines().filter { it.id !in currentLineIds }.forEach { line ->
            val assigned = ImeiAssignmentStore.get(context, line.id)
            val exactRestocked = exactRestockedByLine[line.id].orEmpty()
            val remainingAssigned = assigned.filter { it !in exactRestocked }
            val totalRestocked = (restockedByLine[line.id] ?: 0).coerceAtMost(assigned.size)
            val legacyRestocked = (totalRestocked - exactRestocked.size).coerceAtLeast(0).coerceAtMost(remainingAssigned.size)
            exactUsedIdentifiers += if (legacyRestocked > 0) remainingAssigned.dropLast(legacyRestocked) else remainingAssigned
        }

        val candidatesByItem = mutableMapOf<String, MutableList<ImeiCandidate>>()
        val availableByItem = mutableMapOf<String, Int>()

        allPurchases.forEach { purchase ->
            if (purchase.receivedQty <= 0) return@forEach
            val key = normalizeItemKey(purchase.item)
            val netSold = netSoldByPurchase[purchase.id] ?: 0
            val stockCapacity = (purchase.receivedQty - purchase.returnedQty - netSold).coerceAtLeast(0)
            if (stockCapacity <= 0) return@forEach
            availableByItem[key] = (availableByItem[key] ?: 0) + stockCapacity

            val orderNote = allOrders[purchase.purchaseOrderId]?.notes.orEmpty()
            val identifiers = trackedIdentifiers(purchase, orderNote)
            if (identifiers.isEmpty()) return@forEach

            val exactUsedHere = identifiers.filter { it in exactUsedIdentifiers }.toSet()
            val legacyConsumedCount = (netSold - exactUsedHere.size).coerceAtLeast(0)
            val legacyReserved = identifiers.filter { it !in exactUsedHere }.take(legacyConsumedCount).toSet()
            val availableIdentifiers = identifiers
                .filter { it !in exactUsedHere && it !in legacyReserved }
                .take(stockCapacity)

            availableIdentifiers.forEach { identifier ->
                val sourceOrder = allOrders[purchase.purchaseOrderId]
                candidatesByItem.getOrPut(key) { mutableListOf() } += ImeiCandidate(
                    identifier = identifier,
                    purchaseId = purchase.id,
                    supplier = sourceOrder?.supplier?.ifBlank { purchase.supplier } ?: purchase.supplier,
                    orderDateEpochDay = sourceOrder?.purchaseDateEpochDay ?: purchase.purchaseDateEpochDay
                )
            }
        }

        val requestedByItem = value.lines.groupBy { normalizeItemKey(it.item) }
            .mapValues { (_, rows) -> rows.sumOf { it.quantity.coerceAtLeast(0) } }

        val previousSelectionsByItem = mutableMapOf<String, MutableSet<String>>()
        currentLines.forEach { line ->
            previousSelectionsByItem.getOrPut(normalizeItemKey(line.item)) { mutableSetOf() }
                .addAll(ImeiAssignmentStore.get(context, line.id))
        }

        return requestedByItem.mapNotNull { (key, requested) ->
            if (requested <= 0) return@mapNotNull null
            val available = availableByItem[key] ?: 0
            val candidates = candidatesByItem[key].orEmpty().distinctBy { it.identifier }
            if (available <= 0 || candidates.size < requested) return@mapNotNull null
            val itemName = value.lines.firstOrNull { normalizeItemKey(it.item) == key }?.item?.trim().orEmpty()
            ImeiSelectionGroup(
                key = key,
                item = itemName,
                requiredQuantity = requested,
                totalAvailableQuantity = available,
                candidates = candidates,
                preselected = previousSelectionsByItem[key].orEmpty().filter { previous -> candidates.any { it.identifier == previous } }.toSet()
            )
        }
    }

    private suspend fun applyImeiSelections(
        saleId: Long,
        selectedByItem: Map<String, List<ImeiCandidate>>
    ) {
        if (selectedByItem.isEmpty()) return
        val lines = dao.getSaleLinesForSale(saleId)
        val purchaseMap = dao.getPurchases().associateBy { it.id }
        val existingAllocations = dao.getAllocationsForSale(saleId)
        val queues = selectedByItem.mapValues { (_, values) -> values.toMutableList() }.toMutableMap()
        val replacementLineIds = mutableSetOf<Long>()
        val replacementAllocations = mutableListOf<SaleAllocationEntity>()

        lines.forEach { line ->
            val key = normalizeItemKey(line.item)
            val queue = queues[key] ?: return@forEach
            if (queue.size < line.quantity) return@forEach

            val chosen = buildList {
                repeat(line.quantity) { add(queue.removeAt(0)) }
            }
            replacementLineIds += line.id
            ImeiAssignmentStore.put(context, line.id, chosen.map { it.identifier })

            chosen.groupBy { it.purchaseId }.forEach { (purchaseId, selected) ->
                val purchase = purchaseMap[purchaseId] ?: return@forEach
                val effectiveNet = (purchase.netPence - if (purchase.partialRefund) purchase.refundNetPence else 0).coerceAtLeast(0)
                val unitNetCost = if (purchase.quantity > 0) effectiveNet / purchase.quantity else 0
                replacementAllocations += SaleAllocationEntity(
                    saleLineId = line.id,
                    purchaseId = purchaseId,
                    quantity = selected.size,
                    unitNetCostPence = unitNetCost
                )
            }
        }

        if (replacementLineIds.isEmpty()) return
        val preserved = existingAllocations.filter { it.saleLineId !in replacementLineIds }
        dao.deleteAllocationsForSale(saleId)
        preserved.forEach { dao.insertSaleAllocation(it.copy(id = 0)) }
        replacementAllocations.forEach { dao.insertSaleAllocation(it) }
    }

    private fun normalizeItemKey(value: String): String = value.trim().lowercase()

    fun deleteSale(value: SaleEntity, onSuccess: () -> Unit = {}) = action("Sales invoice deleted", onSuccess) {
        val lineIds = dao.getSaleLinesForSale(value.id).map { it.id }
        repo.deleteSale(value.id)
        lineIds.forEach { ImeiAssignmentStore.clear(context, it) }
    }

    // Old PDFs were cached with names truncated to 48 characters. Refresh only affected
    // invoices on explicit access; leave other already-issued PDFs untouched.
    private val invoicePdfVersions get() = context.getSharedPreferences("purchase_sales_business_settings", Context.MODE_PRIVATE)

    private suspend fun existingSaleInvoice(saleId: Long): File? {
        val sale = dao.getSale(saleId) ?: error("Sales invoice not found")
        val file = sale.pdfPath?.let(::File)?.takeIf { it.isFile } ?: return null
        val versionKey = "wrapped_sales_pdf_v1_$saleId"
        if (invoicePdfVersions.getLong(versionKey, -1L) == file.lastModified()) return file
        val needsWrap = dao.getSaleLinesForSale(saleId).any {
            it.item.length > 48 || invoiceItemLines(it.item, bold = true).size > 1
        }
        return if (needsWrap) null else file
    }

    // Call while holding the mutation gate if a cached PDF needs to be replaced.
    private suspend fun ensureSaleInvoice(saleId: Long): File {
        existingSaleInvoice(saleId)?.let { return it }
        refreshTraceableInvoice(saleId)
        return requireNotNull(dao.getSale(saleId)?.pdfPath?.let(::File)?.takeIf { it.isFile }) {
            "Sales invoice PDF is not available"
        }
    }

    private suspend fun saleInvoiceForRead(saleId: Long): File =
        existingSaleInvoice(saleId) ?: CloudMutationGate.mutate(context) { ensureSaleInvoice(saleId) }

    fun prepareSaleInvoicePreview(saleId: Long, onReady: (String) -> Unit) {
        viewModelScope.launch {
            runCatching { onReady(saleInvoiceForRead(saleId).absolutePath) }
                .onFailure { _message.value = it.message ?: "Unable to preview sales invoice" }
        }
    }

    fun shareSaleInvoice(saleId: Long, launch: (android.content.Intent) -> Unit) {
        viewModelScope.launch {
            runCatching {
                val source = saleInvoiceForRead(saleId)
                val intent = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    salesInvoiceShareIntent(context.applicationContext, source)
                }
                launch(intent)
            }.onFailure { _message.value = it.message ?: "Unable to share sales invoice" }
        }
    }

    fun exportSaleInvoice(saleId: Long, uri: Uri) = action("Sales invoice downloaded") {
        val sourceFile = ensureSaleInvoice(saleId)
        context.contentResolver.openOutputStream(uri).use { out ->
            requireNotNull(out) { "Unable to open download location" }
            sourceFile.inputStream().use { it.copyTo(out) }
        }
    }

    private suspend fun refreshTraceableInvoice(saleId: Long) {
        val sale = dao.getSale(saleId) ?: return
        val customer = sharedDao.getCustomer(sale.customerId) ?: error("Customer not found")
        val business = dao.getBusiness() ?: BusinessEntity()
        val lines = dao.getSaleLinesForSale(saleId)
        val lineIds = lines.map { it.id }.toSet()
        val allocations = dao.getAllocationsForSale(saleId).filter { it.saleLineId in lineIds }
        val purchaseMap = dao.getPurchases().associateBy { it.id }
        val orderMap = dao.getPurchaseOrders().associateBy { it.id }

        val preciseNotes = lines.mapNotNull { line ->
            val assigned = ImeiAssignmentStore.get(context, line.id)
            if (assigned.isEmpty()) null else line.id to assigned.joinToString("\n")
        }.toMap()

        val legacyNotes = allocations.groupBy { it.saleLineId }.mapValues { (_, lineAllocations) ->
            lineAllocations.mapNotNull { allocation ->
                val purchase = purchaseMap[allocation.purchaseId] ?: return@mapNotNull null
                val note = purchase.notes.trim()
                val legacyOrderNote = orderMap[purchase.purchaseOrderId]?.notes?.trim().orEmpty()
                note.takeIf { it.isNotBlank() && it != legacyOrderNote }
            }.distinct().joinToString("\n")
        }.filterValues { it.isNotBlank() }

        val sourceNotes = legacyNotes + preciseNotes
        val pdfPath = TraceableInvoicePdf.create(context, business, customer, sale, lines, sourceNotes)
        dao.updateSale(sale.copy(pdfPath = pdfPath, updatedAtMillis = System.currentTimeMillis()))
        invoicePdfVersions.edit().putLong("wrapped_sales_pdf_v1_$saleId", File(pdfPath).lastModified()).apply()
    }

    fun saveCreditNote(value: CreditNoteDraft, onSuccess: () -> Unit = {}) =
        action(if (value.id > 0) "Credit note updated" else "Credit note issued", onSuccess) {
            repo.saveCreditNote(value)
        }

    fun deleteCreditNote(value: CreditNoteEntity, onSuccess: () -> Unit = {}) =
        action("Credit note deleted", onSuccess) {
            val returns = dao.getSaleReturnsForCreditNote(value.id)
            val restockedReturnIds = returns.filter { it.restock }.map { it.id }.toSet()
            val returnedIdentifiers = dao.getCreditNoteImeisForCreditNote(value.id)
                .filter { it.saleReturnId in restockedReturnIds }
                .map { it.identifier }
                .toSet()

            if (returnedIdentifiers.isNotEmpty()) {
                val originalLineIds = dao.getSaleLinesForSale(value.saleId).map { it.id }.toSet()
                val reused = dao.getSaleLines()
                    .asSequence()
                    .filter { it.id !in originalLineIds }
                    .flatMap { line -> ImeiAssignmentStore.get(context, line.id).asSequence() }
                    .firstOrNull { it in returnedIdentifiers }
                require(reused == null) {
                    "This credit note cannot be deleted because returned IMEI/serial $reused has since been sold. Correct the later sale first."
                }
            }

            repo.deleteCreditNote(value.id)
        }

    fun exportCreditNote(creditNoteId: Long, uri: Uri) = action("Credit note downloaded") {
        val credit = dao.getCreditNote(creditNoteId) ?: error("Credit note not found")
        val source = credit.pdfPath?.let(::File)?.takeIf { it.exists() } ?: error("Credit note PDF is not available")
        context.contentResolver.openOutputStream(uri).use { out ->
            requireNotNull(out) { "Unable to open download location" }
            source.inputStream().use { it.copyTo(out) }
        }
    }

    fun recordReturn(lineId: Long, day: Long, qty: Int, restock: Boolean, notes: String, onSuccess: () -> Unit = {}) = action("Customer return recorded", onSuccess) { repo.recordCustomerReturn(lineId, day, qty, restock, notes) }
    fun saveExpense(value: ExpenseDraft, attachmentUri: Uri?, onSuccess: () -> Unit) =
        action("Expense saved", onSuccess) { repo.saveExpense(value, attachmentUri) }

    fun saveExpenseWithInvoices(value: ExpenseDraft, attachments: List<Uri>, onSuccess: () -> Unit) =
        action("Expense and invoices saved", onSuccess) {
            val expenseId = repo.saveExpense(value)
            attachments.forEach { repo.attachAdditionalExpenseInvoice(expenseId, it) }
        }

    fun addExpenseInvoices(expenseId: Long, attachments: List<Uri>) =
        action("Expense invoice(s) attached") {
            attachments.forEach { repo.attachAdditionalExpenseInvoice(expenseId, it) }
        }

    fun deleteExpenseInvoice(invoiceId: Long) =
        action("Expense invoice removed") { repo.removeExpenseInvoice(invoiceId) }

    fun waiveExpenseInvoice(expenseId: Long, waived: Boolean) =
        action(if (waived) "Expense invoice waived" else "Waiver removed") {
            repo.setExpenseInvoiceWaived(expenseId, waived)
        }

    fun approveExpenseInvoice(candidateId: Long) =
        action("Expense invoice approved") { repo.approveExpenseInvoiceCandidate(candidateId) }

    fun rejectExpenseInvoice(candidateId: Long) =
        action("Expense invoice suggestion rejected") { repo.rejectExpenseInvoiceCandidate(candidateId) }

    fun deleteExpense(expenseId: Long, onSuccess: () -> Unit = {}) =
        action("Expense deleted", onSuccess) { repo.deleteExpense(expenseId) }
    fun syncNow() = action("Dropbox sync queued") { repo.enqueueSync() }

    fun exportExcel(uri: Uri) = action("Excel workbook exported") {
        val period = selectedAccountingPeriod.value ?: error("Set an accounting period first")
        val data = repo.getFullData()
        val summary = buildFinanceSummary(period.startEpochDay, period.endEpochDay, data.purchases, data.sales, data.saleLines, data.allocations, data.saleReturns, data.returnAllocations, data.expenses, data.purchaseOrders)
        val temp = File(context.cacheDir, "Business_Records_${safePeriodFileName(period.name)}.xlsx")
        XlsxExport.create(
            temp,
            data.purchases.filter { it.purchaseDateEpochDay in period.startEpochDay..period.endEpochDay && !isVoidedPurchaseForAccounting(it) },
            data.sales.filter { it.saleDateEpochDay in period.startEpochDay..period.endEpochDay },
            data.saleLines,
            data.saleReturns.filter { it.returnDateEpochDay in period.startEpochDay..period.endEpochDay },
            data.creditNotes.filter { it.creditDateEpochDay in period.startEpochDay..period.endEpochDay },
            data.customers,
            data.expenses.filter { it.expenseDateEpochDay in period.startEpochDay..period.endEpochDay },
            summary,
            data.purchaseOrders.filter { it.purchaseDateEpochDay in period.startEpochDay..period.endEpochDay }
        )
        context.contentResolver.openOutputStream(uri).use { out -> requireNotNull(out); temp.inputStream().use { it.copyTo(out) } }
    }

    fun exportDocuments(treeUri: Uri) = action("Documents exported") {
        val d = repo.getFullData()
        val count = DocumentStore.exportAllDocuments(context, treeUri, d.purchases, d.sales, d.creditNotes, d.expenses, dao.getAllPurchaseInvoices(), dao.getPurchaseOrders(), dao.getAllExpenseInvoices())
        _message.value = "$count documents exported"
    }

    private fun action(success: String, onSuccess: () -> Unit = {}, block: suspend () -> Any?) {
        viewModelScope.launch {
            runCatching { CloudMutationGate.mutate(context) { block() } }
                .onSuccess { _message.value = success; onSuccess() }
                .onFailure { _message.value = it.message ?: "Something went wrong" }
        }
    }

    private fun safePeriodFileName(value: String): String = value.replace(Regex("[^A-Za-z0-9._-]+"), "_").trim('_').ifBlank { "Accounting_Period" }

    companion object {
        fun factory(app: PurchaseSalesApplication, workspace: BusinessWorkspace = app.workspaces.workspace(LEGACY_BUSINESS)): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = AppViewModel(app, workspace.repository, workspace) as T
        }
    }
}

