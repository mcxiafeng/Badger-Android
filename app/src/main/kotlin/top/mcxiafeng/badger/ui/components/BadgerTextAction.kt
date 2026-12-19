package top.mcxiafeng.badger.ui.components

import android.util.Log
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.mcxiafeng.badger.ui.designsystem.BadgerDesignColors
import top.mcxiafeng.badger.ui.designsystem.BadgerMotion
import top.mcxiafeng.badger.ui.designsystem.BadgerRadius
import top.mcxiafeng.badger.ui.designsystem.BadgerShapes
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.mcxiafeng.badger.ui.designsystem.addG2RoundRect
import top.mcxiafeng.badger.ui.designsystem.continuousClip
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val textFeedbackShape = BadgerShapes.rounded(BadgerRadius.chip)

/** 热区接收输入；按压、悬停与焦点反馈只画在文字附近。 */
@Composable
internal fun BadgerTextAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: TextStyle = MiuixTheme.textStyles.body1,
    color: Color = MiuixTheme.colorScheme.primary,
    enabled: Boolean = true,
    minWidth: Dp = BadgerSize.minimumTouchTarget,
    contentPadding: PaddingValues = PaddingValues(BadgerSpacing.xs),
) {
    val interactions = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .clickable(interactionSource = interactions, indication = null, enabled = enabled, role = Role.Button) {
                Log.d("BadgerTextActionTester", "执行文字操作")
                onClick()
            }
            .sizeIn(minWidth = minWidth, minHeight = BadgerSize.minimumTouchTarget),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            modifier = Modifier.continuousClip(textFeedbackShape)
                .indication(interactions, LocalIndication.current)
                .padding(contentPadding),
            style = style,
            color = if (enabled) color else MiuixTheme.colorScheme.disabledOnSurface,
            textAlign = TextAlign.Center,
        )
    }
}

/** 胶囊动作面板承载的一条文字动作；[destructive] 动作（如删除）以错误色呈现并排在末尾。 */
internal data class BadgerTextActionEntry(
    val label: String,
    val onClick: () -> Unit,
    val destructive: Boolean = false,
)

/** 气泡指针规格：[belowAnchor] 为真表示锚点在面板下方（面板悬浮于锚点上方，指针朝下）。 */
internal data class BubblePointer(val belowAnchor: Boolean, val anchorFraction: Float)

/** 气泡进场从锚点侧 92% 起始，与 239ms 弹出层曲线共用同一无回弹语言。 */
private const val ACTION_BUBBLE_START_SCALE = 0.92f

/** 分隔线与 14sp 文字行高相当；深底上用白色 28% 细线分组。 */
private val ActionBubbleSeparatorHeight = 18.dp

/** 面板轮廓：阴影与面板共用同一 g2 形状（tooltip 的小圆角矩形，非胶囊）。 */
private val ActionBubblePanelShape = BadgerShapes.rounded(BadgerRadius.chip)

/**
 * 条目内边距：左右 8dp 即面板到文字的边距（左右对称），上下 8dp 让文字在 48dp 热区里居中。
 * 条目不设最小宽度、按文字收紧，避免短标签被撑宽后左右边距失衡、条目间隔虚大。
 */
private val ActionBubbleItemPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)

/**
 * 三角尾巴（tooltip 语言）：小三角尖头朝锚点，底边贴面板边缘，无描边。
 * 尺寸按参考图比例换算到 48dp 面板：参考面板高 34px、尾巴底 9px 高 5px。
 */
private val ActionBubblePointerWidth = 12.dp
private val ActionBubblePointerHeight = 6.dp

/** 指针超出面板的净延伸量，锚点定位时需为它预留空间。 */
internal val ActionBubblePointerExtent: Dp = ActionBubblePointerHeight

/**
 * 反色 tooltip 动作面板：长按气泡菜单与文字选择工具栏共用的悬浮菜单面。
 * 深灰实心底（#333333）+ 纯白文字，不随主题翻转（浅色页面上同样深底白字），无描边；
 * [pointer] 提供锚点信息时绘制小三角尾巴指向锚点。
 * 入场 239ms easeOutQuint 从锚点侧缩放淡入（动画值仅绘制期读取）。
 * [shadowElevation] 非空时组件自带阴影并置于进场层内侧，淡入缩放与阴影同步；
 * 子窗口 Popup 会裁掉窗口外绘制，此类调用方不传（默认无阴影）。
 */
@Composable
internal fun BadgerActionBubble(
    actions: List<BadgerTextActionEntry>,
    modifier: Modifier = Modifier,
    pointer: (() -> BubblePointer?)? = null,
    shadowElevation: Dp? = null,
) {
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        appear.animateTo(
            1f,
            tween(BadgerMotion.DURATION_POPUP_SEGMENT, easing = BadgerMotion.PopupEnterEasing),
        )
        Log.d("BadgerActionBubbleTester", "动作气泡进场完成，动作数=${actions.size}，带指针=${pointer != null}，带阴影=${shadowElevation != null}")
    }
    FlowRow(
        modifier
            .graphicsLayer {
                val progress = appear.value
                alpha = progress
                val scale = ACTION_BUBBLE_START_SCALE + (1f - ACTION_BUBBLE_START_SCALE) * progress
                scaleX = scale
                scaleY = scale
                val below = pointer?.invoke()?.belowAnchor ?: false
                transformOrigin = TransformOrigin(0.5f, if (below) 1f else 0f)
            }
            // 阴影默认 clip = elevation > 0，会把节点边界外绘制的尾巴裁掉；必须显式关闭裁剪。
            .then(
                if (shadowElevation != null) {
                    Modifier.shadow(shadowElevation, ActionBubblePanelShape, clip = false)
                } else {
                    Modifier
                },
            )
            .drawBehind { drawBubblePanel(pointer?.invoke()) },
        verticalArrangement = Arrangement.Center,
    ) {
        // 危险动作稳定排尾（HIG context menus：destructive 列在菜单末尾），组内保持原有顺序。
        val ordered = actions.partition { !it.destructive }.let { (normal, destructive) -> normal + destructive }
        ordered.forEachIndexed { index, entry ->
            if (index > 0) {
                Box(
                    Modifier
                        .size(Dp.Hairline, ActionBubbleSeparatorHeight)
                        .background(BadgerDesignColors.tooltipSeparator),
                )
            }
            BadgerTextAction(
                text = entry.label,
                onClick = entry.onClick,
                color = if (entry.destructive) {
                    BadgerDesignColors.tooltipDestructive
                } else {
                    BadgerDesignColors.tooltipContent
                },
                style = MiuixTheme.textStyles.body2,
                minWidth = Dp.Unspecified,
                contentPadding = ActionBubbleItemPadding,
            )
        }
    }
}

/**
 * 面板与尾巴同色单轮廓，无描边：面板填色 → 尾巴填色（与面板同色，视觉上连成一体）。
 * 圆角取 chip 半径（8dp），对应参考图面板上的小圆角比例。
 */
private fun DrawScope.drawBubblePanel(pointer: BubblePointer?) {
    val corner = CornerRadius(BadgerRadius.chip.toPx())
    val panel = RoundRect(0f, 0f, size.width, size.height, corner)
    val fill = BadgerDesignColors.tooltipFill
    drawPath(Path().apply { addG2RoundRect(panel) }, fill)
    if (pointer != null) {
        drawPath(
            Path().apply { addPointer(pointer, panel, ActionBubblePointerWidth.toPx(), ActionBubblePointerHeight.toPx()) },
            fill,
        )
    }
}

/** 三角尾巴路径：底边贴面板边缘，尖头朝锚点；底边两端退到圆角之外的平直边内。 */
private fun Path.addPointer(
    pointer: BubblePointer,
    panel: RoundRect,
    pointerWidthPx: Float,
    pointerHeightPx: Float,
) {
    val halfWidth = pointerWidthPx / 2f
    val panelRadius = minOf(panel.topLeftCornerRadius.x, panel.height / 2f)
    val minCx = panelRadius + halfWidth
    val maxCx = (panel.width - panelRadius - halfWidth).coerceAtLeast(minCx)
    val cx = (pointer.anchorFraction * panel.width).coerceIn(minCx, maxCx)
    val neckY = if (pointer.belowAnchor) panel.bottom else panel.top
    val tipY = if (pointer.belowAnchor) neckY + pointerHeightPx else neckY - pointerHeightPx
    moveTo(cx - halfWidth, neckY)
    lineTo(cx, tipY)
    lineTo(cx + halfWidth, neckY)
    close()
}
