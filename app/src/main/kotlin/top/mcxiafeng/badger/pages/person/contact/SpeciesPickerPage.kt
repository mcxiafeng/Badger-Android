package top.mcxiafeng.badger.pages.person.contact

import androidx.compose.runtime.Composable

/**
 * 选择种族：与「添加平台 → 手动添加」相同的列表形态（搜索、拼音分组、字母索引），点选即保存并返回详情页。
 *
 * 当前值与「清空种族」显示在搜索框下方。保存成功才关闭页面；保存期间忽略重复点选与返回，失败时选择内容与搜索词都不会丢。
 */
@Composable
internal fun SpeciesPickerPage(
    currentValue: String?,
    saving: Boolean,
    onPick: (String) -> Unit,
    onClear: () -> Unit,
    onBack: () -> Unit,
) {
    val current = currentValue?.takeIf(String::isNotBlank)
    val header: (@Composable () -> Unit)? = current?.let { value ->
        { CatalogCurrentRow(value, SPECIES_ITEM_LABEL, enabled = !saving, onClear = onClear) }
    }
    CatalogListPage(
        title = "选择种族",
        searchLabel = "搜索或输入自定义种族",
        catalog = SpeciesCatalog.sorted,
        itemLabel = SPECIES_ITEM_LABEL,
        customLengthMessage = "自定义种族最多 $MAX_CUSTOM_LENGTH 个字",
        currentValue = current,
        enabled = !saving,
        onPick = onPick,
        onBack = { if (!saving) onBack() },
        header = header,
    )
}

private const val SPECIES_ITEM_LABEL = "种族"
