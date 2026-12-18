package top.mcxiafeng.badger.pages.person.contact

import android.util.Log
import androidx.compose.foundation.Image
import top.mcxiafeng.badger.ui.designsystem.BadgerAlpha
import top.mcxiafeng.badger.ui.designsystem.BadgerRadius
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cake
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Transgender
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import top.mcxiafeng.badger.ui.designsystem.continuousClip as clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import top.mcxiafeng.badger.data.ContactFieldDisplay
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.HorizontalDivider as Divider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.basic.ArrowRight
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.mcxiafeng.badger.ui.designsystem.BadgerShapes
import top.yukonga.miuix.kmp.utils.MiuixIndication
import kotlin.collections.iterator
import top.mcxiafeng.badger.ui.glass.LocalGlassStyle
import androidx.compose.foundation.LocalIndication

@Composable
internal fun ContactFieldSection(
    title: String,
    fields: List<ContactFieldDisplay>,
    onClick: (ContactFieldDisplay) -> Unit,
    onLongPress: (ContactFieldDisplay) -> Unit,
) {
    // [修复防御]: 删除 SmallTitle 灰色分组标题,只保留简洁卡片。title 参数保留
    // 是为了对外不破坏调用方签名(可能有外部引用),实际不再渲染。
    Card(
        modifier = Modifier
            .padding(horizontal = 12.dp)
            .padding(bottom = 12.dp),
    ) {
        // 按 fieldKey 分组，同组多值时编号显示（QQ1、QQ2、手机1、手机2...）
        val grouped = fields.groupBy { it.fieldKey ?: it.valueId }
        for ((_, group) in grouped) {
            if (group.size == 1) {
                val first = group.first()
                LongPressArrowPreference(
                    title = first.fieldName,
                    summary = first.value,
                    onClick = { onClick(first) },
                    onLongClick = { onLongPress(first) },
                )
            } else {
                group.forEachIndexed { index, field ->
                    val numberedName = "${field.fieldName}${index + 1}"
                    LongPressArrowPreference(
                        title = numberedName,
                        summary = field.value,
                        onClick = { onClick(field) },
                        onLongClick = { onLongPress(field) },
                    )
                }
            }
        }
    }
}

/**
 * 支持长按的 ArrowPreference（带 Miuix 点击反馈效果）
 */
@Composable
internal fun LongPressArrowPreference(
    title: String,
    summary: String? = null,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    icon: ImageVector? = null,
    showArrow: Boolean = true,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = MiuixIndication(),
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(BasicComponentDefaults.InsideMargin),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MiuixTheme.colorScheme.onBackground,
                modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = title,
                style = MiuixTheme.textStyles.headline1,
                color = MiuixTheme.colorScheme.onBackground,
            )
            if (summary != null) {
                Text(
                    text = summary,
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
        if (showArrow) {
            Spacer(modifier = Modifier.width(8.dp))
            val layoutDirection = LocalLayoutDirection.current
            Image(
                modifier = Modifier
                    .size(width = 10.dp, height = 16.dp)
                    .graphicsLayer {
                        scaleX = if (layoutDirection == LayoutDirection.Rtl) -1f else 1f
                    }
                    .align(Alignment.CenterVertically),
                imageVector = MiuixIcons.Basic.ArrowRight,
                contentDescription = null,
                colorFilter = ColorFilter.tint(MiuixTheme.colorScheme.onSurfaceVariantActions),
            )
        }
    }
}

/**
 * 功能栏中的带文字操作按钮；置灰替代隐藏，保证功能栏进入模式即成形
 */
@Composable
fun ToolbarAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    tint: Color = MiuixTheme.colorScheme.onBackground,
    enabled: Boolean = true,
) {
    val foreground = if (enabled) tint else tint.copy(alpha = BadgerAlpha.DISABLED_FOREGROUND_ALPHA)
    Column(
        modifier = Modifier
            .clip(BadgerShapes.rounded(12.dp))
            .combinedClickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = LocalIndication.current,
                onClick = onClick
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = foreground,
            modifier = Modifier.size(24.dp)
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            style = MiuixTheme.textStyles.footnote2,
            color = foreground,
        )
    }
}

// ========== PR2:沉浸头图 + 分区信息卡组件 ==========

/**
 * 通用分区卡片:标题 + 内容,间距符合 Miuix 规范(卡片间 12dp、卡片内 0dp)。
 *
 * **修复重叠根因(PR2 修复 #3)**:不再对内容加 vertical=4dp 的 Box 包裹——
 * 外层 Box(vertical=4dp) + LongPressArrowPreference 自带 InsideMargin
 * 两层 padding 叠加 = 相邻两行视觉挤在一起(你看到的"重叠")。
 * 改为 0dp 包裹,所有视觉边界交给 InsideMargin 单层控制,
 * 行与行之间由调用方显式插入 `ThinDivider()` 做视觉分隔。
 */
@Composable
internal fun SectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    // [修复防御]: 删除 SmallTitle 灰色标题,只保留简洁卡片。title 参数保留
    // 是为了对外不破坏调用方签名(可能有外部引用),实际不再渲染。
    Card(
        modifier = Modifier
            .padding(horizontal = 12.dp)
            .padding(bottom = 12.dp),
    ) {
        content()
    }
}

// 基础信息卡已迁移至 ContactBasicInfoCard.kt：性别 / 生日 / 种族取自字段值，地区格展示已保存的国家与地区。
