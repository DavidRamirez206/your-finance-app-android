package com.yourfinanceapp.app.sharing.domain

import androidx.annotation.StringRes
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.UserMessages
import com.yourfinanceapp.app.social.data.SocialAnswer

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
        is SocialAnswer.Refused -> UserMessages.refusal(answer.ruleId, answer.reason)
        SocialAnswer.Offline -> UserMessages.offline
        SocialAnswer.NoConnection -> UserMessages.noAnswer
    }
}
