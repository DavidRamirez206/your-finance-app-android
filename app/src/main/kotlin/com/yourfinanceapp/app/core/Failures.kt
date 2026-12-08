package com.yourfinanceapp.app.core

import android.util.Log
import com.yourfinanceapp.rules.RuleResult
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

/**
 * A use case never throws to its caller (the screens of phase 6): an unexpected error (a full disk, a
 * broken invariant) is logged by class and answered as a rejection BR-XCT-008, which the screens show as
 * "the change could not be saved". Cancellation is passed on.
 */
inline fun <T> safely(where: String, block: () -> RuleResult<T>): RuleResult<T> = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Log.w("YourFinanceApp", "$where failed: ${e.javaClass.name}")
    RuleResult.rejected("BR-XCT-008", "unexpected error")
}
