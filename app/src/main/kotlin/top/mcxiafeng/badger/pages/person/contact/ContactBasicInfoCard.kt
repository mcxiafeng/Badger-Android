package top.mcxiafeng.badger.pages.person.contact

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import top.mcxiafeng.badger.data.ContactFieldDisplay
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val CellIconSize = 16.dp
private val CellDividerWidth = 0.5.dp
private const val MIN_VALUE_EMS = 7
private const val TAG = "ContactBasicInfoCardTester"

@Composable
internal fun BasicInfoCard(
    fields: List<ContactFieldDisplay>,
    enabled: Boolean = true,
    localState: ContactLocalFieldsState? = null,
    onCellClick: (fieldKey: String, currentValue: String?) -> Unit = { _, _ -> },
) {
    val country = localState?.regionSummary(RegionPart.Country)
    val region = localState?.regionSummary(RegionPart.Region)
    val status = localState?.summaryStatus()
    val cells = listOf(
        InfoCell("gender", "性别", Icons.Default.Transgender, fields.lastOrNull { it.fieldKey == "gender" }?.value),
        InfoCell("birthday", "生日", Icons.Default.Cake, fields.lastOrNull { it.fieldKey == "birthday" }?.value),
        InfoCell("species", "种族", Icons.Default.Person, localState?.fields?.species, status = status),
        InfoCell("region", "地区", Icons.Default.LocationOn, country ?: region,
            secondary = region.takeIf { country != null }, status = status),
    )
    Card(Modifier.fillMaxWidth().padding(horizontal = BadgerSpacing.md).padding(bottom = BadgerSpacing.cardGap)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columnWidth = minimumColumnWidth(cells)
            val twoColumns = with(LocalDensity.current) { (maxWidth - CellDividerWidth).toPx() / 2 >= columnWidth }
            LaunchedEffect(twoColumns) { Log.d(TAG, "基础资料布局，双列=$twoColumns") }
            Column {
                cells.chunked(if (twoColumns) 2 else 1).forEachIndexed { index, row ->
                    if (index > 0) ThinDivider()
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                        row.forEachIndexed { column, cell ->
                            if (column > 0) Box(Modifier.fillMaxHeight().width(CellDividerWidth)
                                .background(MiuixTheme.colorScheme.dividerLine))
                            InfoCellContent(cell, twoColumns, enabled, Modifier.weight(1f).fillMaxHeight()) {
                                Log.d(TAG, "打开基础资料字段，field=${cell.key}")
                                onCellClick(cell.key, cell.value)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun minimumColumnWidth(cells: List<InfoCell>): Float {
    val measurer = rememberTextMeasurer()
    val styles = MiuixTheme.textStyles
    val labelWidth = cells.maxOf { measurer.measure(it.label, style = styles.body2, maxLines = 1).size.width }
    val dateWidth = measurer.measure("2000年12月31日", style = styles.body1, maxLines = 1).size.width
    return with(LocalDensity.current) {
        // Reserve room for a short value even when date glyphs are unusually narrow.
        val valueWidth = maxOf(dateWidth.toFloat(), styles.body1.fontSize.toPx() * MIN_VALUE_EMS)
        maxOf(valueWidth, labelWidth + (CellIconSize + BadgerSpacing.xs).toPx(), BadgerSize.minimumTouchTarget.toPx()) +
            (BadgerSpacing.lg * 2).toPx()
    }
}

@Composable
private fun InfoCellContent(
    cell: InfoCell, compact: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val value = cell.value?.takeIf(String::isNotBlank)
    Column(
        modifier.heightIn(min = BadgerSize.minimumTouchTarget)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = "编辑${cell.label}", onClick = onClick)
            .padding(horizontal = BadgerSpacing.lg, vertical = BadgerSpacing.md),
        verticalArrangement = Arrangement.spacedBy(BadgerSpacing.xs),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.xs)) {
            Icon(cell.icon, contentDescription = null, tint = colors.onSurfaceVariantActions, modifier = Modifier.size(CellIconSize))
            Text(cell.label, style = MiuixTheme.textStyles.body2, color = colors.onSurfaceVariantSummary)
        }
        Text(value ?: cell.status ?: "未设置", style = MiuixTheme.textStyles.body1,
            color = if (value == null) colors.onSurfaceVariantSummary else colors.onSurface,
            maxLines = if (compact) 1 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
        cell.secondary?.let {
            Text(it, style = MiuixTheme.textStyles.body2, color = colors.onSurfaceVariantSummary,
                maxLines = if (compact) 2 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
        }
    }
}

private data class InfoCell(
    val key: String,
    val label: String,
    val icon: ImageVector,
    val value: String?,
    val secondary: String? = null,
    val status: String? = null,
)
