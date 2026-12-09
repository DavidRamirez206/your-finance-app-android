package com.yourfinanceapp.app.streaks.domain

import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.streaks.data.StreakApi
import com.yourfinanceapp.app.streaks.data.StreakNumbers

/** Reading streaks, which the server computes when asked (BR-STK-003); offline there is nothing to show. */
class StreakUseCases(private val api: StreakApi, private val isOnline: () -> Boolean) {
    suspend fun mine(): SocialAnswer<StreakNumbers> = online { api.mine() }

    /** FR-STK-002: only the two people of a one-to-one chat get its streak. */
    suspend fun chat(conversationId: String): SocialAnswer<StreakNumbers> = online { api.chat(conversationId) }

    private suspend fun online(call: suspend () -> SocialAnswer<StreakNumbers>): SocialAnswer<StreakNumbers> =
        if (!isOnline()) SocialAnswer.Offline else guardedSuspend("streak", SocialAnswer.NoConnection) { call() }
}
