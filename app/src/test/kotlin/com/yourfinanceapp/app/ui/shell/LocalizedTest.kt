package com.yourfinanceapp.app.ui.shell

import android.app.Activity
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.yourfinanceapp.app.R
import kotlin.test.assertEquals
import kotlin.test.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What the language layer changes for the screens, and what it leaves. */
@RunWith(RobolectricTestRunner::class)
class LocalizedTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `BR-SET-008 a screen in any language finds the activity that Google needs to sign in again before deleting`() {
        var found: Activity? = null
        var outside: Any? = null
        var text = ""
        compose.setContent {
            outside = LocalContext.current
            Localized("es") { found = LocalActivity.current; text = stringResource(R.string.menu_home) }
        }
        compose.waitForIdle()
        assertSame(compose.activity, outside)
        assertSame(compose.activity, found)
        assertEquals("Inicio", text)
    }
}
