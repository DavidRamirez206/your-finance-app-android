package com.yourfinanceapp.app.e2e

import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Every flow of one person done from beginning to end without connection: the server accepts all of it at once, in order, and reaches the same. */
@RunWith(RobolectricTestRunner::class)
class OfflineFlowTest : EveryFlowTest() {
    override val offline = true
}

/** The same for what is taken back before the server ever knew of it. */
@RunWith(RobolectricTestRunner::class)
class OfflineUndoneFlowTest : UndoneFlowTest() {
    override val offline = true
}
