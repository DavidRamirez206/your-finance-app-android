package com.yourfinanceapp.app.social.domain

import androidx.annotation.StringRes
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.UserMessages
import com.yourfinanceapp.app.social.data.SocialAnswer

/** The social actions that end with a message to the user. */
enum class SocialAction(@StringRes val done: Int) {
    SEND_REQUEST(R.string.msg_soc_request_sent),
    ACCEPT(R.string.msg_soc_request_accepted),
    DECLINE(R.string.msg_soc_request_declined),
    CANCEL(R.string.msg_soc_request_cancelled),
    UNFRIEND(R.string.msg_soc_unfriended),
    BLOCK(R.string.msg_soc_blocked),
    UNBLOCK(R.string.msg_soc_unblocked),
    REPORT(R.string.msg_soc_reported),
    ACCEPT_TERMS(R.string.msg_soc_terms_accepted),
}

/** BR-XCT-017: what the user reads after a social action, success or not. */
object SocialMessages {
    @StringRes
    fun of(action: SocialAction, answer: SocialAnswer<*>): Int = when (answer) {
        is SocialAnswer.Done -> action.done
        is SocialAnswer.Refused -> UserMessages.refusal(answer.ruleId, answer.reason)
        SocialAnswer.Offline -> UserMessages.offline
        SocialAnswer.NoConnection -> UserMessages.noAnswer
    }

    /** Searching and opening a profile show results, not a success text: only what went wrong. */
    @StringRes
    fun problem(answer: SocialAnswer<*>): Int? = when (answer) {
        is SocialAnswer.Done -> null
        is SocialAnswer.Refused -> UserMessages.refusal(answer.ruleId, answer.reason)
        SocialAnswer.Offline -> UserMessages.offline
        SocialAnswer.NoConnection -> UserMessages.noAnswer
    }
}
