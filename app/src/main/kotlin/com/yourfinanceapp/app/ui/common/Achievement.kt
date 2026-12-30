package com.yourfinanceapp.app.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.ui.accounts.safeHex
import com.yourfinanceapp.app.ui.components.inkOn
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.FormSheet
import com.yourfinanceapp.app.ui.components.IconBadge
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.theme.Spacing
import kotlinx.coroutines.launch

/**
 * DEC-211: a reached goal or a kept budget, shared as an image. [amount] is left out when amounts are
 * hidden (FR-SET-003), so the image never carries it.
 */
data class Achievement(val title: Int, val name: String, val icon: String, val color: String?, val detail: String, val amount: String?)

/** DEC-211: the card as it is shared, and the button that shares it. */
@Composable
fun AchievementSheet(achievement: Achievement, onDismiss: () -> Unit) {
    val keep = keepLanguage()
    val layer = rememberGraphicsLayer()
    val context = LocalContext.current
    val notice = LocalNotice.current
    val scope = rememberCoroutineScope()
    val shareTitle = stringResource(R.string.ach_share)
    FormSheet(onDismiss, dirty = false) {
        keep {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).padding(bottom = Spacing.l)) {
                AchievementCard(achievement, Modifier.fillMaxWidth().recordedIn(layer))
                PrimaryButton(shareTitle, {
                    scope.launch {
                        val bitmap = runCatching { layer.toImageBitmap().asAndroidBitmap() }.getOrNull()
                        val intent = bitmap?.let { runCatching { ShareImage.intent(context, it, shareTitle) }.getOrNull() }
                        if (intent == null || runCatching { context.startActivity(intent) }.isFailure) notice.show(R.string.msg_c_share_failed, true)
                    }
                }, Modifier.fillMaxWidth().padding(top = Spacing.m).testTag("achievement-share"), icon = "act_share")
            }
        }
    }
}

@Composable
fun AchievementCard(a: Achievement, modifier: Modifier = Modifier) {
    val color = colorOf(a.color, MaterialTheme.colorScheme.primary)
    AppCard(modifier.testTag("achievement")) {
        Column(Modifier.fillMaxWidth().padding(vertical = Spacing.m), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            IconBadge(a.icon, color, inkOn(safeHex(a.color.orEmpty())).color, Modifier.size(72.dp))
            Text(stringResource(a.title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.tertiary, textAlign = TextAlign.Center)
            Text(a.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            Text(a.detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            a.amount?.let { Text(it, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center, modifier = Modifier.testTag("achievement-amount")) }
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Draws as usual and records the drawing in [layer], the image that is shared (FR-HOM-013). */
fun Modifier.recordedIn(layer: GraphicsLayer): Modifier =
    this.then(Modifier.drawWithContent {
        layer.record { this@drawWithContent.drawContent() }
        drawLayer(layer)
    })
