package com.yourfinanceapp.app.ui.feedback

import org.junit.Assert.assertEquals
import org.junit.Test

class SoundOfTest {
    @Test
    fun `ADR-0034 every message that is not an error sounds as what it says`() {
        assertEquals(SoundEvent.SAVE, soundOf("msg_done_acc_created"))
        assertEquals(SoundEvent.DELETE, soundOf("msg_done_trx_deleted"))
        assertEquals(SoundEvent.DELETE, soundOf("msg_done_hom_card_removed"))
        assertEquals(SoundEvent.NOTICE, soundOf("msg_aut_verification_sent"))
        assertEquals(SoundEvent.NOTICE, soundOf(""))
    }
}
