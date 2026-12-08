package com.yourfinanceapp.app.sharing.domain

import androidx.annotation.StringRes
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.UserMessages
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.rules.sharing.LeaveWarning

/** The sharing actions that end with a message to the user. */
enum class SharingAction(@StringRes val done: Int) {
    INVITE(R.string.msg_shr_invited),
    ACCEPT(R.string.msg_shr_accepted),
    DECLINE(R.string.msg_shr_declined),
    CANCEL(R.string.msg_shr_cancelled),
    LEAVE(R.string.msg_shr_left),
    REMOVE(R.string.msg_shr_removed),
}

/** BR-XCT-017: what the user reads after a sharing action, success or not. */
object SharingMessages {
    @StringRes
    fun of(action: SharingAction, answer: SocialAnswer<*>): Int = when (answer) {
        is SocialAnswer.Done -> action.done
        is SocialAnswer.Refused ->
            // DEC-129: the thing was deleted and its invitation with it.
            if (action in ANSWERS && answer.ruleId == "BR-SHR-001" && answer.reason == "not_found") R.string.msg_shr_invitation_gone
            else UserMessages.refusal(answer.ruleId, answer.reason)
        SocialAnswer.Offline -> UserMessages.offline
        SocialAnswer.NoConnection -> UserMessages.noAnswer
    }

    /** BR-SHR-009: the warning shown before confirming the departure; format it with the thing's name. */
    @StringRes
    fun leaveWarning(warning: LeaveWarning?): Int? = warning?.let { R.string.msg_shr_leave_last }

    private val ANSWERS = setOf(SharingAction.ACCEPT, SharingAction.DECLINE)
}
