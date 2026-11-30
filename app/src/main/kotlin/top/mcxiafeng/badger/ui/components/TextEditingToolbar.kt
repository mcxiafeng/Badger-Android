package top.mcxiafeng.badger.ui.components

import android.os.Build
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuItem
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuSession
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.CompletableDeferred
import top.mcxiafeng.badger.ui.designsystem.BadgerRadius
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.roundToInt

private const val TAG = "TextEditingToolbarTester"
private val colorOsManufacturers = setOf("oppo", "realme", "oneplus")

internal fun needsTextEditingToolbar(sdk: Int, manufacturer: String, brand: String): Boolean =
    sdk >= Build.VERSION_CODES.BAKLAVA &&
        (manufacturer.lowercase() in colorOsManufacturers || brand.lowercase() in colorOsManufacturers)

@Composable
internal fun ProvideTextEditingToolbar(
    enabled: Boolean = needsTextEditingToolbar(Build.VERSION.SDK_INT, Build.MANUFACTURER, Build.BRAND),
    content: @Composable () -> Unit,
) {
    if (!enabled) {
        content()
        return
    }
    val toolbar = remember { TextEditingToolbarProvider() }
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null, neverEqualPolicy()) }
    DisposableEffect(toolbar) { onDispose { toolbar.session?.close() } }
    CompositionLocalProvider(LocalTextContextMenuToolbarProvider provides toolbar) {
        content()
        Box(Modifier.size(0.dp).onGloballyPositioned { coordinates = it }) {
            val session = toolbar.session
            if (session != null && coordinates?.isAttached == true) {
                key(session) { TextEditingPopup(session) { coordinates } }
            }
        }
    }
}

private class TextEditingToolbarProvider : TextContextMenuProvider {
    var session by mutableStateOf<TextEditingSession?>(null)
        private set

    override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) {
        session?.close()
        val request = TextEditingSession(dataProvider)
        session = request
        Log.d(TAG, "Opened compatible editing toolbar")
        try {
            request.closed.await()
        } finally {
            if (session === request) session = null
            Log.d(TAG, "Closed compatible editing toolbar")
        }
    }
}

private class TextEditingSession(val source: TextContextMenuDataProvider) : TextContextMenuSession {
    val closed = CompletableDeferred<Unit>()

    override fun close() {
        closed.complete(Unit)
    }

    fun run(item: TextContextMenuItem) {
        if (closed.isCompleted) return
        Log.d(TAG, "Selected ${editingActionName(item)}")
        item.onClick(this)
    }
}

@Composable
private fun TextEditingPopup(session: TextEditingSession, coordinates: () -> LayoutCoordinates?) {
    val items = session.source.data().components.filterIsInstance<TextContextMenuItem>()
    if (items.isEmpty()) {
        LaunchedEffect(session) { session.close() }
        return
    }
    val position = rememberTextEditingPosition(session.source, coordinates)
    BackHandler(onBack = session::close)
    Popup(
        popupPositionProvider = position,
        onDismissRequest = session::close,
        properties = PopupProperties(focusable = false, dismissOnBackPress = false),
    ) {
        TextEditingActions(items, session::run)
    }
}

@Composable
private fun rememberTextEditingPosition(
    source: TextContextMenuDataProvider,
    coordinates: () -> LayoutCoordinates?,
): PopupPositionProvider {
    val density = LocalDensity.current
    val margin = with(density) { BadgerSpacing.sm.roundToPx() }
    val keyboardInset = WindowInsets.ime.getBottom(density)
    val containerHeight = LocalWindowInfo.current.containerSize.height
    // A dialog can leave the keyboard out of its visible window frame.
    val keyboardTop = if (keyboardInset > 0 && containerHeight > 0) {
        (containerHeight - keyboardInset).coerceAtLeast(0)
    } else null
    return remember(source, coordinates, margin, keyboardTop) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ): IntOffset {
                val layout = coordinates()?.takeIf { it.isAttached }
                val selection = layout?.let(source::contentBounds) ?: Rect.Zero
                return textEditingPopupPosition(selection, anchorBounds, windowSize, popupContentSize, margin, keyboardTop)
            }
        }
    }
}

@Composable
private fun TextEditingActions(items: List<TextContextMenuItem>, onAction: (TextContextMenuItem) -> Unit) {
    Card(cornerRadius = BadgerRadius.surface) {
        FlowRow(Modifier.padding(horizontal = BadgerSpacing.xs)) {
            items.forEach { item ->
                Box(
                    modifier = Modifier.heightIn(min = BadgerSize.minimumTouchTarget)
                        .clickable(role = Role.Button, onClick = { onAction(item) })
                        .padding(horizontal = BadgerSpacing.md, vertical = BadgerSpacing.sm),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(item.label, style = MiuixTheme.textStyles.body2)
                }
            }
        }
    }
}

private fun editingActionName(item: TextContextMenuItem): String = when (item.key) {
    TextContextMenuKeys.CopyKey -> "Copy"
    TextContextMenuKeys.CutKey -> "Cut"
    TextContextMenuKeys.PasteKey -> "Paste"
    TextContextMenuKeys.SelectAllKey -> "SelectAll"
    TextContextMenuKeys.AutofillKey -> "Autofill"
    else -> "additional action"
}

internal fun textEditingPopupPosition(
    selection: Rect,
    anchor: IntRect,
    window: IntSize,
    popup: IntSize,
    margin: Int,
    keyboardTop: Int? = null,
): IntOffset {
    val maxX = (window.width - popup.width).coerceAtLeast(0)
    val visibleBottom = minOf(window.height, keyboardTop ?: window.height)
    val maxY = (visibleBottom - popup.height).coerceAtLeast(0)
    val x = anchor.left + selection.center.x.roundToInt() - popup.width / 2
    val above = anchor.top + selection.top.roundToInt() - popup.height - margin
    val below = anchor.top + selection.bottom.roundToInt() + margin
    val y = if (above >= 0 || below > maxY) above else below
    return IntOffset(x.coerceIn(0, maxX), y.coerceIn(0, maxY))
}
