package com.yourfinanceapp.app.notifications.domain

import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.NotificationPreferenceEntity
import com.yourfinanceapp.app.notifications.data.CallOutcome
import com.yourfinanceapp.app.notifications.data.NotificationApi
import com.yourfinanceapp.rules.notification.NotificationType
import java.time.LocalDate
import java.time.ZoneId

/** Where this installation's push token and the signed-in account come from. */
interface PushIdentity {
    /** The push token of this installation, or null while there is none. */
    suspend fun pushToken(): String?

    /** Id of the signed-in account, or null when nobody is signed in. */
    fun accountId(): String?

    /** DEC-159: drops this installation's push token, so pushes sent to it no longer arrive. */
    suspend fun deleteToken() = Unit
}

/** Small values kept between runs: the installation id and what was last registered. */
interface DeviceMemo {
    fun installationId(): String
    fun lastRegistration(): String?
    fun rememberRegistration(value: String)
}

/**
 * Brings the notification settings to the device and keeps this device registered for pushes with its
 * current time zone (ADR-0012). Both run after each download of changes, when there is a connection.
 */
class NotificationSync(
    private val db: AppDatabase,
    private val api: NotificationApi,
    private val identity: PushIdentity,
    private val memo: DeviceMemo,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val today: () -> LocalDate = LocalDate::now,
) {
    /** Settings changed here and not uploaded yet stay as the user left them. False when the server could not be reached. */
    suspend fun refreshPreferences(): Boolean {
        seedDefaults()
        val waiting = db.outbox().all().any { it.entityId == NotificationUseCases.PREFERENCES }
        if (waiting) return true
        val remote = api.preferences() ?: return false
        db.notifications().savePreferences(remote)
        return true
    }

    /**
     * Registers this device when its token, time zone or account changed, and at least once a day.
     * False only when the server could not be reached.
     */
    suspend fun registerDevice(): Boolean {
        val account = identity.accountId() ?: return true
        val token = identity.pushToken()
        val zoneId = zone().id
        val registration = listOf(account, token.orEmpty(), zoneId, today().toString()).joinToString("|")
        if (memo.lastRegistration() == registration) return true
        return when (api.registerDevice(memo.installationId(), token, zoneId)) {
            CallOutcome.DONE -> true.also { memo.rememberRegistration(registration) }
            CallOutcome.SIGNED_OUT -> true
            CallOutcome.FAILED -> false
        }
    }

    /** Defaults shown before the first download (BR-NOT-001: every type on; BR-NOT-005: default times). */
    private suspend fun seedDefaults() {
        if (db.notifications().preferences().isNotEmpty()) return
        db.notifications().savePreferences(
            NotificationType.entries.mapIndexed { index, type ->
                NotificationPreferenceEntity(type.code, type.enabledByDefault, type.defaultTime?.toString(), index)
            },
        )
    }
}
