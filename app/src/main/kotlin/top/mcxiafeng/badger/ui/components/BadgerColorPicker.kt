package top.mcxiafeng.badger.ui.components

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.mcxiafeng.badger.ui.designsystem.continuousClip
import top.yukonga.miuix.kmp.basic.HsvHueSlider
import top.yukonga.miuix.kmp.basic.HsvSaturationSlider
import top.yukonga.miuix.kmp.basic.HsvValueSlider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.color.api.toHsv
import top.yukonga.miuix.kmp.color.space.Hsv
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val TAG = "BadgerColorPickerTester"
private val PREVIEW_HEIGHT = 40.dp
private const val RGB_MASK = 0xFFFFFFL
private const val ARGB_MASK = 0xFFFFFFFFL
private const val OPAQUE_ALPHA = 0xFFL
private const val OPAQUE_MASK = 0xFF000000L
private const val HEX_DIGITS_RGB = 6
private const val HEX_DIGITS_ARGB = 8
private const val HEX_RADIX = 16
internal const val HEX_INPUT_ERROR = "请输入 6 或 8 位十六进制颜色值"

/** 统一取色器的预设色；名称同时用于读屏描述。 */
data class BadgerColorPreset(val name: String, val argb: Long)

val BadgerColorPresets = listOf(
    BadgerColorPreset("蓝色", 0xFF1976D2L),
    BadgerColorPreset("绿色", 0xFF388E3CL),
    BadgerColorPreset("红色", 0xFFD32F2FL),
    BadgerColorPreset("橙色", 0xFFF57C00L),
    BadgerColorPreset("紫色", 0xFF7B1FA2L),
    BadgerColorPreset("青色", 0xFF00838FL),
    BadgerColorPreset("粉色", 0xFFC2185BL),
    BadgerColorPreset("棕色", 0xFF5D4037L),
    BadgerColorPreset("黄绿", 0xFFAFB42BL),
    BadgerColorPreset("深橙", 0xFFE64A19L),
    BadgerColorPreset("灰色", 0xFF455A64L),
    BadgerColorPreset("深灰", 0xFF424242L),
)

/**
 * 统一取色器的颜色草稿：滑块、预设色与预览条上的十六进制输入共享同一份状态，
 * 供调用方读取 [color]/[isValid] 控制确认按钮，或用 [Saver] 随弹窗一起恢复。
 */
@Stable
class BadgerColorHexState(initialColor: Color, initialInput: String = formatBadgerHex(initialColor)) {
    var color by mutableStateOf(initialColor)
        private set
    var input by mutableStateOf(initialInput)
    val isValid: Boolean get() = parseBadgerHex(input) != null

    /** 输入变化时保留原文，仅在可解析时更新颜色。 */
    fun edit(text: String) {
        input = text
        parseBadgerHex(text)?.let { color = Color(it) }
    }

    /** 滑块或预设色选定后同步颜色，并把输入重排为标准格式。 */
    fun select(color: Color) {
        this.color = color
        input = formatBadgerHex(color)
    }

    companion object {
        val Saver: Saver<BadgerColorHexState, *> = listSaver(
            save = { listOf(it.color.toArgb().toLong() and ARGB_MASK, it.input) },
            restore = { BadgerColorHexState(Color(it[0] as Long), it[1] as String) },
        )
    }
}

/** 解析 #RRGGBB 或 #AARRGGBB（# 可省略）；6 位按不透明处理，符号与非法字符一律拒绝。 */
internal fun parseBadgerHex(input: String): Long? {
    val hex = input.removePrefix("#")
    if (hex.length != HEX_DIGITS_RGB && hex.length != HEX_DIGITS_ARGB) return null
    if (hex.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) return null
    val value = hex.toLong(HEX_RADIX)
    return if (hex.length == HEX_DIGITS_RGB) OPAQUE_MASK or value else value
}

internal fun formatBadgerHex(color: Color): String {
    val argb = color.toArgb().toLong() and ARGB_MASK
    return if (argb ushr 24 == OPAQUE_ALPHA) {
        "#" + (argb and RGB_MASK).toString(16).uppercase().padStart(HEX_DIGITS_RGB, '0')
    } else {
        "#" + argb.toString(16).uppercase().padStart(HEX_DIGITS_ARGB, '0')
    }
}

/**
 * 项目统一取色器：预览条即十六进制输入框，配可选预设色和色相/饱和度/明度三条滑块。
 *
 * 强调色、标签、待办类型和扫码标记都使用不透明颜色，因此不提供透明度滑块；
 * 需要 8 位 ARGB 时直接在预览条输入。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BadgerColorPicker(
    state: BadgerColorHexState,
    modifier: Modifier = Modifier,
    presets: List<BadgerColorPreset> = emptyList(),
    enabled: Boolean = true,
) {
    val hsv = remember { state.color.toHsv() }
    var hue by remember { mutableFloatStateOf(hsv.h) }
    var saturation by remember { mutableFloatStateOf(hsv.s / 100f) }
    var value by remember { mutableFloatStateOf(hsv.v / 100f) }
    var lastEmitted by remember { mutableStateOf(state.color) }

    // 预设色或输入改变颜色时同步滑块；滑块自己发出的颜色不回灌，避免拖动抖动。
    SideEffect {
        if (state.color != lastEmitted) {
            lastEmitted = state.color
            val next = state.color.toHsv()
            hue = next.h
            saturation = next.s / 100f
            value = next.v / 100f
            Log.d(TAG, "外部颜色同步：${formatBadgerHex(state.color)}")
        }
    }

    fun apply(h: Float, s: Float, v: Float) {
        hue = h
        saturation = s
        value = v
        state.select(Hsv(h, s * 100f, v * 100f).toColor())
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(BadgerSpacing.md)) {
        BadgerColorPreviewField(state, enabled)
        if (presets.isNotEmpty()) {
            FlowRow(
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(BadgerSpacing.sm),
            ) {
                presets.forEach { preset ->
                    BadgerColorSwatch(
                        preset = preset,
                        selected = state.color.toArgb() == Color(preset.argb).toArgb(),
                        enabled = enabled,
                    ) {
                        Log.d(TAG, "选择预设色：${preset.name}")
                        state.select(Color(preset.argb))
                    }
                }
            }
        }
        HsvHueSlider(
            currentHue = hue,
            onHueChanged = { if (enabled) apply(it * 360f, saturation, value) },
        )
        HsvSaturationSlider(
            currentHue = hue,
            currentSaturation = saturation,
            onSaturationChanged = { if (enabled) apply(hue, it, value) },
        )
        HsvValueSlider(
            currentHue = hue,
            currentSaturation = saturation,
            currentValue = value,
            onValueChanged = { if (enabled) apply(hue, saturation, it) },
        )
        if (!state.isValid) {
            Text(
                text = HEX_INPUT_ERROR,
                color = MiuixTheme.colorScheme.error,
                style = MiuixTheme.textStyles.footnote1,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

/** 预览条即输入框：背景是当前颜色，十六进制值行内直接编辑。 */
@Composable
private fun BadgerColorPreviewField(state: BadgerColorHexState, enabled: Boolean) {
    val foreground = contentColorFor(state.color)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(PREVIEW_HEIGHT)
            .continuousClip(CircleShape)
            .background(state.color),
    ) {
        BasicTextField(
            value = state.input,
            onValueChange = { if (enabled) state.edit(it) },
            singleLine = true,
            enabled = enabled,
            textStyle = MiuixTheme.textStyles.body2.copy(color = foreground, textAlign = TextAlign.Center),
            cursorBrush = SolidColor(foreground),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Ascii,
                autoCorrect = false,
                imeAction = ImeAction.Done,
            ),
            modifier = Modifier
                .fillMaxSize()
                .semantics {
                    contentDescription = "颜色值"
                    if (!state.isValid) error(HEX_INPUT_ERROR)
                },
            decorationBox = { innerTextField ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { innerTextField() }
            },
        )
    }
}

@Composable
private fun BadgerColorSwatch(
    preset: BadgerColorPreset,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val color = remember(preset.argb) { Color(preset.argb) }
    Box(
        modifier = Modifier
            .size(BadgerSize.minimumTouchTarget)
            .continuousClip(CircleShape)
            .background(color)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = preset.name },
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(Icons.Default.Check, contentDescription = null, tint = contentColorFor(color))
        }
    }
}