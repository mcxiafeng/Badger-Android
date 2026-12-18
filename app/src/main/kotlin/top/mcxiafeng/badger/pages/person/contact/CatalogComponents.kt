package top.mcxiafeng.badger.pages.person.contact

import android.util.Log
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import top.mcxiafeng.badger.ui.components.BadgerSearchField
import top.mcxiafeng.badger.ui.components.BadgerTextAction
import top.mcxiafeng.badger.ui.designsystem.BadgerMotion
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 自定义值的长度上限：详情页的基础信息格要在一行内放下。 */
internal const val MAX_CUSTOM_LENGTH = 30
private const val CATALOG_TAG = "CatalogPickerTester"
private const val VALUE_SLIDE_DIVISOR = 10
private val CREATE_ICON_SIZE = 20.dp

/**
 * 搜索词能否直接作为自定义值。
 *
 * 中文等文字输入后立即可用。纯字母可能只是输入法正在组字的拼音（输入「狐狸」的过程中会出现 huli），
 * 要等按下键盘搜索键、输入确定之后才提供，避免「使用「huli」」这一行随组字过程闪现。
 */
internal fun customCandidate(query: String, submitted: Boolean): String? {
    val term = query.trim()
    if (term.isEmpty()) return null
    val maybeComposing = term.all { it in 'A'..'Z' || it in 'a'..'z' }
    return term.takeUnless { maybeComposing && !submitted }
}

/** 目录选择页的搜索框：与全应用搜索框一致，按下搜索键时收起键盘并通知调用方输入已确定。 */
@Composable
internal fun CatalogSearchField(query: String, onQueryChange: (String) -> Unit, label: String, onSearch: () -> Unit) {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    BadgerSearchField(query, onQueryChange, onSearch = {
        keyboard?.hide()
        focus.clearFocus()
        onSearch()
    }, label = label, modifier = Modifier.fillMaxWidth().padding(horizontal = BadgerSpacing.lg))
}

/** 目录与选择页顶栏的返回按钮，触控区不小于 48dp。 */
@Composable
internal fun CatalogBackButton(onBack: () -> Unit) {
    IconButton(onClick = onBack, minWidth = BadgerSize.minimumTouchTarget, minHeight = BadgerSize.minimumTouchTarget) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
    }
}

/** 当前值与清空入口：紧跟在搜索框下方，不用滚动就能看到，也不占用右上角留给提交的位置。 */
@Composable
internal fun CatalogCurrentRow(value: String, itemLabel: String, enabled: Boolean, onClear: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = BadgerSize.minimumTouchTarget)
            .padding(horizontal = BadgerSpacing.lg),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.md),
    ) {
        AnimatedValueText(
            text = "当前：$value", style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
        )
        BadgerTextAction("清空$itemLabel", onClick = {
            Log.d(CATALOG_TAG, "清空目录当前值，item=$itemLabel")
            onClear()
        }, enabled = enabled, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}

/**
 * 内容变化时淡入淡出并轻微上移的文字，用在「数值刚刚被更新」的位置（详情格里的取值、当前值）。
 */
@Composable
internal fun AnimatedValueText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
) {
    AnimatedContent(
        targetState = text,
        modifier = modifier,
        label = "value text",
        transitionSpec = {
            (fadeIn(tween(BadgerMotion.DURATION_FAST)) +
                slideInVertically(tween(BadgerMotion.DURATION_FAST)) { it / VALUE_SLIDE_DIVISOR }) togetherWith
                (fadeOut(tween(BadgerMotion.DURATION_FAST)) +
                    slideOutVertically(tween(BadgerMotion.DURATION_FAST)) { -it / VALUE_SLIDE_DIVISOR })
        },
    ) { value -> Text(value, style = style, color = color) }
}

/** 把搜索词直接作为自定义值使用；它是无匹配时唯一的自定义入口，不再另开输入弹窗。 */
@Composable
internal fun CatalogCreateRow(value: String, enabled: Boolean, onUse: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = BadgerSize.minimumTouchTarget)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = "使用「$value」", onClick = {
                Log.d(CATALOG_TAG, "使用搜索词作为自定义值，value=$value")
                onUse()
            })
            .padding(vertical = BadgerSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.sm),
    ) {
        Icon(Icons.Default.Add, contentDescription = null, tint = MiuixTheme.colorScheme.primary,
            modifier = Modifier.size(CREATE_ICON_SIZE))
        Text("使用「$value」", style = MiuixTheme.textStyles.body1, color = MiuixTheme.colorScheme.primary)
    }
}

/** 目录页的说明文字；无结果等状态变化会被读屏即时播报。 */
@Composable
internal fun CatalogMessage(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
}
