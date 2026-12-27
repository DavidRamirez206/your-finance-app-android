package com.yourfinanceapp.app.ui.settings

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.view.MotionEvent
import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.guarded
import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.AppIcon
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.widget.MoneyWidgets
import com.yourfinanceapp.app.widget.WidgetKind
import com.yourfinanceapp.app.widget.WidgetSize
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.launch

/** The size each widget is shown with in the settings, close to the one it takes on the phone. */
private fun sizeOf(kind: WidgetKind) = when (kind) {
    WidgetKind.SUMMARY -> WidgetSize(256, 204)
    WidgetKind.RECORD -> WidgetSize(256, 64)
    WidgetKind.FLOW -> WidgetSize(256, 180)
    WidgetKind.BUDGET -> WidgetSize(256, 160)
    WidgetKind.GOAL -> WidgetSize(172, 180)
    WidgetKind.PAYMENTS -> WidgetSize(256, 204)
}

@HiltViewModel
class WidgetsViewModel @Inject constructor(private val widgets: MoneyWidgets) : ViewModel() {
    /** Each widget drawn with the user's own figures; one that cannot be drawn is offered without its picture. */
    var drawn by mutableStateOf<Map<WidgetKind, RemoteViews>>(emptyMap())
        private set

    fun load() = viewModelScope.launch {
        drawn = guardedSuspend("widget previews", emptyMap()) { widgets.scene().let { scene -> WidgetKind.entries.associateWith { widgets.draw(it, scene, size = sizeOf(it)) } } }
    }
}

/** UI-HOM-009: the widgets, seen before choosing; [onAdd] is null when the phone only lets the user add them by hand. */
@Composable
fun WidgetSection(drawn: Map<WidgetKind, RemoteViews> = emptyMap(), onAdd: ((WidgetKind) -> Unit)?) {
    Text(stringResource(R.string.widget_section), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = Spacing.s))
    Text(
        stringResource(if (onAdd == null) R.string.widget_by_hand else R.string.widget_section_hint), Modifier.testTag(if (onAdd == null) "widget-by-hand" else "widget-hint"),
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("widgets"), horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
        WidgetKind.entries.forEach { kind -> WidgetOption(kind, drawn[kind], onAdd?.let { add -> { add(kind) } }) }
    }
}

@Composable
private fun WidgetOption(kind: WidgetKind, drawn: RemoteViews?, onClick: (() -> Unit)?) {
    AppCard(Modifier.width(304.dp).testTag("widget-${kind.tag}"), onClick = onClick) {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Box(Modifier.fillMaxWidth().height(220.dp).clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                if (drawn == null) AppIcon(kind.icon, null, tint = MaterialTheme.colorScheme.primary)
                else sizeOf(kind).let { size ->
                    // Only a picture: its name and its description, below, are what a screen reader says.
                    AndroidView({ Still(it) }, Modifier.size(size.width.dp, size.height.dp).clearAndSetSemantics {}, update = { it.show(drawn) })
                }
            }
            Text(stringResource(kind.title), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            Text(stringResource(kind.description), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A widget whose own buttons do nothing: touching it chooses it. */
private class Still(context: Context) : FrameLayout(context) {
    fun show(views: RemoteViews) = guarded("widget preview", Unit) { removeAllViews(); addView(views.apply(context.applicationContext, this)) }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean = false
}

/** The phone asks where to put it and confirms by itself. */
@Composable
fun WidgetSectionRoute(model: WidgetsViewModel = viewModel()) {
    val context = LocalContext.current.applicationContext
    val manager = remember(context) { AppWidgetManager.getInstance(context) }
    val supported = remember(manager) { guarded("widget support", false) { manager?.isRequestPinAppWidgetSupported == true } }
    LaunchedEffect(Unit) { model.load() }
    WidgetSection(model.drawn, if (supported) { kind -> guarded("add widget", Unit) { manager.requestPinAppWidget(ComponentName(context, kind.provider), null, null) } } else null)
}
