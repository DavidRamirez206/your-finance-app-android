package com.yourfinanceapp.app.core.sync

/**
 * One synchronization at a time, and none lost (FR-XCT-012). What asks for one while another is under way does not cut it short:
 * the page it was bringing would be thrown away and asked for again. It is remembered, and another follows the one under way.
 */
class SyncTurn {
    private var running = 0
    private var asked = false

    /** Asks for a synchronization; false when one has to be started for it, true when one will follow the one under way. */
    @Synchronized
    fun ask(): Boolean {
        if (running > 0) asked = true
        return running > 0
    }

    /** One begins: whatever was asked for before is in it. */
    @Synchronized
    fun begin() {
        running++
        asked = false
    }

    /** The one under way has read nothing yet, neither here nor from the server: whatever was asked for until now is in it too. */
    @Synchronized
    fun covers() {
        asked = false
    }

    /** One ends, well or not; true when another was asked for meanwhile and has to be started. */
    @Synchronized
    fun end(): Boolean {
        running--
        return (running == 0 && asked).also { if (it) asked = false }
    }
}
