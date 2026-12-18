package top.mcxiafeng.badger.pages.person.contact

import android.util.Log
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cake
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Transgender
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import top.mcxiafeng.badger.data.ContactFieldDisplay
import top.mcxiafeng.badger.ocr.SPECIES_FIELD_KEY
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val CellIconSize = 16.dp
private const val MIN_VALUE_EMS = 7
private const val LARGE_FONT_SCALE = 2f
private const val TAG = "ContactBasicInfoCardTester"

/**
 * 基础信息 2x2 独立小卡：[性别, 生日] / [种族, 地区]。
 *
 * 性别、生日、种族都是联系人的普通字段值，参与同步；点击后分别打开选择弹窗、日期选择和种族选择页。
 * 地区格读取已保存的国家与地区，点击进入地区编辑页；读取中不可点、读取失败可点重试。窄屏或大字体降为单列。
 */
@Composable
internal fun BasicInfoCard(
    fields: List<ContactFieldDisplay>,
    enabled: Boolean = true,
    localState: ContactLocalFieldsState? = null,
    onCellClick: (fieldKey: String, currentValue: String?) -> Unit = { _, _ -> },
    speciesFocusRequester: FocusRequester? = null,
    regionFocusRequester: FocusRequester? = null,
) {
    val regionValue = localState?.regionDisplay()
    val status = localState?.summaryStatus()
    val reading = localState?.reading == true && localState.fields == null
    val cells = listOf(
        InfoCell("gender", "性别", Icons.Default.Transgender,
            fields.lastOrNull { it.fieldKey == "gender" }?.value, clickable = enabled),
        InfoCell("birthday", "生日", Icons.Default.Cake,
            fields.lastOrNull { it.fieldKey == "birthday" }?.value, clickable = enabled),
        InfoCell(SPECIES_FIELD_KEY, "种族", Icons.Default.Person,
            fields.lastOrNull { it.fieldKey == SPECIES_FIELD_KEY }?.value, clickable = enabled),
        InfoCell("region", "地区", Icons.Default.LocationOn, regionValue,
            status = status, clickable = enabled && !reading),
    )
    // 列数按真实容器宽度判定；首次组合尚未测量时用屏幕宽度兜底一帧。
    var containerWidthPx by remember { mutableStateOf(0) }
    val density = LocalDensity.current
    val fontScale = density.fontScale
    val columnWidth = minimumColumnWidth(cells)
    val availableWidthPx = containerWidthPx.takeIf { it > 0 }?.toFloat()
        ?: with(density) { LocalConfiguration.current.screenWidthDp.dp.toPx() }
    val twoColumns = with(density) {
        fontScale < LARGE_FONT_SCALE &&
            (availableWidthPx - BadgerSpacing.md.toPx() * 4) / 2 >= columnWidth
    }
    Box(Modifier.fillMaxWidth().onSizeChanged { containerWidthPx = it.width }) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = BadgerSpacing.md)
                .padding(bottom = BadgerSpacing.cardGap),
        ) {
            LaunchedEffect(twoColumns, fontScale) {
                Log.d(TAG, "基础资料布局，双列=$twoColumns，fontScale=$fontScale 宽度=${containerWidthPx}px")
            }
            cells.chunked(if (twoColumns) 2 else 1).forEachIndexed { rowIndex, row ->
                if (rowIndex > 0) Spacer(Modifier.height(BadgerSpacing.sm))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.sm)) {
                    row.forEach { cell ->
                        val focusRequester = when (cell.key) {
                            SPECIES_FIELD_KEY -> speciesFocusRequester
                            "region" -> regionFocusRequester
                            else -> null
                        }
                        BasicInfoSmallCell(
                            cell = cell,
                            modifier = Modifier.weight(1f),
                            focusRequester = focusRequester,
                            onClick = {
                                Log.d(TAG, "打开基础资料字段，field=${cell.key}")
                                onCellClick(cell.key, cell.value)
                            },
                        )
                    }
                }
            }
        }
    }
}

/** 单格独立小卡：值不裁切（可换行），整卡至少 48dp 触摸目标。 */
@Composable
private fun BasicInfoSmallCell(
    cell: InfoCell,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val value = cell.value?.takeIf(String::isNotBlank)
    Card(modifier.fillMaxWidth()) {
        // Card is intentionally non-clickable; the inner target owns one explicit action.
        Box(
            modifier = Modifier.fillMaxWidth().heightIn(min = BadgerSize.minimumTouchTarget)
                .clickable(enabled = cell.clickable, role = Role.Button,
                    onClickLabel = if (cell.key == SPECIES_FIELD_KEY) "选择种族" else "编辑${cell.label}") { onClick() }
                .then(focusRequester?.let { Modifier.focusRequester(it) } ?: Modifier)
                .testTag(cellTag(cell.key))
                .padding(horizontal = BadgerSpacing.cardPadding, vertical = BadgerSpacing.md),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(BadgerSpacing.xs),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(cell.icon, contentDescription = null, tint = colors.primary, modifier = Modifier.size(CellIconSize))
                    Spacer(Modifier.width(BadgerSpacing.xs))
                    Text(cell.label, style = MiuixTheme.textStyles.body2, color = colors.onSurfaceVariantSummary)
                }
                // 取值刚刚被修改时（选了种族、改了地区）用淡入加上移来更新，比直接替换文字更容易注意到变化。
                AnimatedValueText(
                    text = value ?: cell.status ?: "未设置",
                    style = MiuixTheme.textStyles.body1,
                    color = if (value == null) colors.onSurfaceVariantSummary else colors.onBackground,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (value != null) cell.secondary?.let {
                    Text(it, style = MiuixTheme.textStyles.footnote1, color = colors.onSurfaceVariantSummary,
                        maxLines = Int.MAX_VALUE, overflow = TextOverflow.Clip)
                }
            }
        }
    }
}

/** 预留一列的最小宽度：取值/日期字形、标签+图标与 48dp 触摸目标取最大。 */
@Composable
private fun minimumColumnWidth(cells: List<InfoCell>): Float {
    val measurer = rememberTextMeasurer()
    val styles = MiuixTheme.textStyles
    val labelWidth = cells.maxOf { measurer.measure(it.label, style = styles.body2, maxLines = 1).size.width }
    val dateWidth = measurer.measure("2000年12月31日", style = styles.body1, maxLines = 1).size.width
    return with(LocalDensity.current) {
        val valueWidth = maxOf(dateWidth.toFloat(), styles.body1.fontSize.toPx() * MIN_VALUE_EMS)
        maxOf(valueWidth, labelWidth + (CellIconSize + BadgerSpacing.xs).toPx(), BadgerSize.minimumTouchTarget.toPx()) +
            (BadgerSpacing.cardPadding * 2).toPx()
    }
}

private fun cellTag(key: String) = "basic_info_cell_$key"

private data class InfoCell(
    val key: String,
    val label: String,
    val icon: ImageVector,
    val value: String?,
    val secondary: String? = null,
    val status: String? = null,
    val clickable: Boolean = true,
)
