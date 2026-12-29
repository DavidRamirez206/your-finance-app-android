package com.yourfinanceapp.app.auth

import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.notifications.domain.DeviceMemo
import com.yourfinanceapp.app.notifications.domain.LocalPush
import com.yourfinanceapp.app.notifications.domain.PushIdentity
import com.yourfinanceapp.app.settings.domain.DeviceLock

/**
 * DEC-159: everything of an account this device keeps outside its database. The server forgets the
 * installation and the push token is dropped while the session still exists; then the app lock, the
 * registration kept for its email, the notifications shown and the state held in memory go.
 */
class DeviceAccountTraces(
    private val api: ApiClient,
    private val memo: DeviceMemo,
    private val push: PushIdentity,
    private val lock: DeviceLock,
    private val store: AuthDeviceStore,
    private val notifications: LocalPush,
    private val memory: List<() -> Unit>,
    private val context: android.content.Context? = null,
) : AccountTraces {
    override suspend fun forgetCredentials() {
        val ctx = context ?: return
        androidx.credentials.CredentialManager.create(ctx).clearCredentialState(androidx.credentials.ClearCredentialStateRequest())
    }

    override suspend fun forgetDevice() {
        api.delete("/v1/devices/${memo.installationId()}")
        push.deleteToken()
    }

    override suspend fun silence() {
        notifications.clearAll()
        push.deleteToken()
    }

    override fun clearLocal() {
        lock.turnOff()
        store.savePending(null)
        store.saveResends(emptyList())
        notifications.clearAll()
        memory.forEach { it() }
        // The photos seen and the pictures shared or taken: those of this account and of its friends.
        context?.let { ctx -> FOLDERS.forEach { java.io.File(ctx.cacheDir, it).deleteRecursively() } }
    }

    companion object {
        const val PHOTOS = "photos"
        const val SHARED = "shared"
        private val FOLDERS = listOf(PHOTOS, SHARED)
    }
}
