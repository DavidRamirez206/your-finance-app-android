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

/**
 * A business rejection raised inside a use case's local transaction, so everything written in it is
 * rolled back; the use case answers [result].
 */
class RuleStop(val result: RuleResult.Rejected) : RuntimeException() {
    constructor(ruleId: String, detail: String) : this(RuleResult.Rejected(com.yourfinanceapp.rules.RuleViolation(ruleId, detail)))
}

fun <T> RuleResult<T>.orStop(): T = when (this) {
    is RuleResult.Ok -> value
    is RuleResult.Rejected -> throw RuleStop(this)
}
