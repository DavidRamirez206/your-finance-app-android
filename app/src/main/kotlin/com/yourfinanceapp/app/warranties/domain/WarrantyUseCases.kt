package com.yourfinanceapp.app.warranties.domain

import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.core.time.ServerClock
import com.yourfinanceapp.rules.warranty.Warranties
import com.yourfinanceapp.rules.warranty.WarrantyListItem
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** One warranty of the list: the expense, what it covers and how long it lasts (FR-WAR-002, FR-WAR-005). */
data class WarrantyRow(
    val transactionId: String,
    /** The product named with the warranty, or the expense's note (FR-WAR-005). */
    val product: String?,
    /** The expense's payee; null without one (FR-WAR-005). */
    val store: String?,
    val expiryDate: LocalDate,
    val daysLeft: Long,
    val active: Boolean,
)

/** The warranties of the user's own expenses, active first and soonest to expire first (FR-WAR-002, BR-WAR-002). */
class WarrantyUseCases(private val db: AppDatabase, private val clock: ServerClock) {

    suspend fun list(): List<WarrantyRow> = guardedSuspend("warranties.list", emptyList()) {
        val now = clock.now()
        val today = now.instant.atZone(ZoneId.of(now.zone)).toLocalDate()
        val rows = db.ledger().warranties().associate { expense ->
            val bought = Instant.ofEpochMilli(expense.recordedAt).atZone(ZoneId.of(expense.recordedZone)).toLocalDate()
            val expiry = Warranties.expiryDate(bought, expense.warrantyMonths!!)
            val store = expense.counterpartyId?.let { db.counterparties().counterparty(it) }?.let { "${it.firstName} ${it.lastName}".trim() }
            expense.id to WarrantyRow(
                expense.id, expense.warrantyProduct ?: expense.note, store, expiry, Warranties.daysLeft(expiry, today), Warranties.isActive(expiry, today),
            )
        }
        Warranties.listOrder(rows.values.map { WarrantyListItem(it.transactionId, it.expiryDate) }, today).map { rows.getValue(it.id) }
    }
}
