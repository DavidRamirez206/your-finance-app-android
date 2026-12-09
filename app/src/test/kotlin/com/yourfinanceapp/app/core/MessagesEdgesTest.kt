package com.yourfinanceapp.app.core

import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.sharing.domain.SharingAction
import com.yourfinanceapp.app.sharing.domain.SharingMessages
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.social.domain.SocialMessages
import org.junit.Test
import kotlin.test.assertEquals

/** BR-XCT-017: every answer of social and sharing actions has its words. */
class MessagesEdgesTest {
    @Test
    fun `BR-XCT-017 searching and profiles only speak of what went wrong`() {
        assertEquals(null, SocialMessages.problem(SocialAnswer.Done(Unit)))
        assertEquals(UserMessages.refusal("BR-SOC-002", "unavailable"), SocialMessages.problem(SocialAnswer.Refused("BR-SOC-002", "unavailable")))
        assertEquals(UserMessages.offline, SocialMessages.problem(SocialAnswer.Offline))
        assertEquals(UserMessages.noAnswer, SocialMessages.problem(SocialAnswer.NoConnection))
    }

    @Test
    fun `DEC-129 an invitation to something deleted says so, other refusals name their rule`() {
        assertEquals(SharingAction.ACCEPT.done, SharingMessages.of(SharingAction.ACCEPT, SocialAnswer.Done(Unit)))
        assertEquals(R.string.msg_shr_invitation_gone, SharingMessages.of(SharingAction.DECLINE, SocialAnswer.Refused("BR-SHR-001", "not_found")))
        assertEquals(UserMessages.refusal("BR-SHR-001", "not_found"), SharingMessages.of(SharingAction.LEAVE, SocialAnswer.Refused("BR-SHR-001", "not_found")))
        assertEquals(UserMessages.refusal("BR-SHR-002", "not_found"), SharingMessages.of(SharingAction.ACCEPT, SocialAnswer.Refused("BR-SHR-002", "not_found")))
        assertEquals(UserMessages.refusal("BR-SHR-001", "full"), SharingMessages.of(SharingAction.ACCEPT, SocialAnswer.Refused("BR-SHR-001", "full")))
        assertEquals(UserMessages.offline, SharingMessages.of(SharingAction.REMOVE, SocialAnswer.Offline))
        assertEquals(UserMessages.noAnswer, SharingMessages.of(SharingAction.REMOVE, SocialAnswer.NoConnection))
    }
}
