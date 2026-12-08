package com.yourfinanceapp.app.core

import android.util.Log
import kotlin.coroutines.cancellation.CancellationException

/**
 * Runs work that must never close the app: an unexpected exception is logged and [fallback] is returned.
 * Only the exception class is logged, never its message, which may carry the user's data. Cancellation is
 * passed on, so stopped work stops.
 */
inline fun <T> guarded(where: String, fallback: T, block: () -> T): T = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Log.w("YourFinanceApp", "$where failed: ${e.javaClass.name}")
    fallback
}
