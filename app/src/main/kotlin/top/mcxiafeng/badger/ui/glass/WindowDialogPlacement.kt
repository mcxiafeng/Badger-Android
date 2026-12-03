package top.mcxiafeng.badger.ui.glass

import android.util.Log
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.yukonga.miuix.kmp.layout.DialogDefaults

@Immutable
internal data class WindowDialogSpec(
    val title: String?, val titleColor: Color, val summary: String?, val summaryColor: Color,
    val background: Color, val outside: DpSize, val inside: DpSize,
    val defaultInsets: Boolean, val dim: Boolean, val guard: Dp, val cornerRadius: Dp,
)

/**
 * Dialog enter/exit motion (2026-12-03 user spec): the whole dialog slides up from the bottom
 * of the screen and slides back down on exit — no fade, no scale, no settle bounce, just the
 * monotonic 239ms non-linear tween. The old light rise + fade read as a mere appearance; the
 * full slide reads as a physical sheet rising from the bottom edge.
 */
@Composable
internal fun WindowDialogPlacement(
    motion: PopupMotionState, spec: WindowDialogSpec, modifier: Modifier,
    onDismiss: (() -> Unit)?, content: @Composable () -> Unit,
) {
    val size = LocalWindowInfo.current.containerDpSize
    val large = size.width >= BadgerSize.dialogExpandedWidth && size.height >= BadgerSize.dialogExpandedHeight
    val insets = if (spec.defaultInsets) WindowInsets.systemBars.union(WindowInsets.displayCutout).union(WindowInsets.ime)
        else WindowInsets.statusBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top)
    val horizontal = maxOf(spec.outside.width, spec.guard)
    val bottom = maxOf(spec.outside.height, spec.guard)
    val dismissTap = if (motion.visible && onDismiss != null) Modifier.pointerInput(onDismiss) {
        detectTapGestures {
            Log.d("WindowDialogPlacementTester", "Outside dialog tap dismissed; mergePanelSemantics=false")
            onDismiss()
        }
    } else Modifier
    Box(Modifier.fillMaxSize().then(dismissTap)
        .windowInsetsPadding(insets).padding(horizontal = horizontal).padding(bottom = bottom),
        contentAlignment = if (large) Alignment.Center else Alignment.BottomCenter) {
        Column(modifier.widthIn(max = (DialogDefaults.MaxWidth - spec.guard * 2).coerceAtLeast(Dp.Hairline))
            .heightIn(max = if (large) size.height * BadgerSize.DIALOG_LARGE_HEIGHT_FRACTION - spec.guard * 2 else Dp.Unspecified)
            .graphicsLayer {
                // 滑入滑出：整面板从屏幕底部升起/落回，无渐隐无缩放；239ms 非线性在
                // popupMotionSpec 的缓动里，这里只做位移映射。
                val progress = motion.progress.value
                translationY = (1f - progress) * size.height.toPx()
            }
            .pointerInput(Unit) { detectTapGestures { } },
            content = { content() })
    }
}
