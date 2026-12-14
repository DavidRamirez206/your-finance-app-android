package com.yourfinanceapp.app.ui.feedback

import org.junit.Assert.assertEquals
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
class SoundOfTest {
    @Test
    fun `ADR-0034 every message that is not an error sounds as what it says`() {
        assertEquals(SoundEvent.SAVE, soundOf("msg_done_acc_created"))
        assertEquals(SoundEvent.DELETE, soundOf("msg_done_trx_deleted"))
        assertEquals(SoundEvent.DELETE, soundOf("msg_done_hom_card_removed"))
        assertEquals(SoundEvent.NOTICE, soundOf("msg_aut_verification_sent"))
        assertEquals(SoundEvent.NOTICE, soundOf(""))
    }

    @Test
    fun `ADR-0037 sounds play in silent and vibrate mode, only the app's switch silences them`() {
        assertEquals(true, SoundPolicy.allowed(true, android.media.AudioManager.RINGER_MODE_SILENT))
        assertEquals(true, SoundPolicy.allowed(true, android.media.AudioManager.RINGER_MODE_VIBRATE))
        assertEquals(false, SoundPolicy.allowed(false, android.media.AudioManager.RINGER_MODE_NORMAL))
    }
}
