package com.yourfinanceapp.app.core.crash

/**
 * ADR-0019, NFR-OBS-001: what a crash report may carry. Never a user id, an email, an amount or a text the
 * user typed: an exception's message can hold any of them, so it is dropped and only the type and where it
 * happened travel. The chain of causes is kept the same way.
 */
object CrashReports {
    /** An exception without messages: the original type in place of the message, the same stack trace. */
    class Scrubbed(val originalType: String, cause: Scrubbed?) : RuntimeException(originalType, cause)

    fun scrub(error: Throwable): Scrubbed = scrub(error, mutableSetOf())

    private fun scrub(error: Throwable, seen: MutableSet<Throwable>): Scrubbed {
        if (error is Scrubbed) return error
        seen += error
        val cause = error.cause?.takeIf { it !in seen }?.let { scrub(it, seen) }
        return Scrubbed(error.javaClass.name, cause).also { it.stackTrace = error.stackTrace }
    }

    /** The only keys a report carries besides the app's version, which the service adds itself. */
    fun keys(versionName: String, versionCode: Int, debug: Boolean): Map<String, String> =
        mapOf("version" to "$versionName ($versionCode)", "build" to if (debug) "debug" else "release")
}

/** Where the scrubbed reports go: Firebase Crashlytics in the app, a recorder in tests. */
interface CrashSink {
    fun enabled(on: Boolean)
    fun key(name: String, value: String)
}

/**
 * ADR-0019: installed first thing at start-up. Every uncaught exception reaches the crash service, and the
 * system after it, already scrubbed; the service never sees the original message. No user id is ever set.
 */
class CrashReporting(private val sink: CrashSink) {
    fun install(versionName: String, versionCode: Int, debug: Boolean) {
        // Debug builds report nothing: they are developers' phones.
        sink.enabled(!debug)
        CrashReports.keys(versionName, versionCode, debug).forEach { (name, value) -> sink.key(name, value) }
        val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            val scrubbed = runCatching { CrashReports.scrub(error) }.getOrNull() ?: CrashReports.Scrubbed(error.javaClass.name, null)
            next?.uncaughtException(thread, scrubbed)
        }
    }
}
