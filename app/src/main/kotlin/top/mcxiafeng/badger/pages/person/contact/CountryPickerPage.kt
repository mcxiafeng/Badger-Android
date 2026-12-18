package top.mcxiafeng.badger.pages.person.contact

import androidx.compose.runtime.Composable
import top.mcxiafeng.badger.data.repository.ChinaRegionRoots
import top.mcxiafeng.badger.utils.CatalogEntry
import top.mcxiafeng.badger.utils.SortedCatalog

private const val OVERSEAS_SECTION_LABEL = "海外"
private const val COUNTRY_ITEM_LABEL = "国家或地区"

/**
 * 国家选择页上的全部条目：最前面是「中国」，其余是 [OverseasCountryCatalog] 里的海外国家或地区。
 * 香港、澳门、台湾属于中国的省级行政区，在按行政区划选择时出现，这里不再单列。
 */
internal val countryCatalog: SortedCatalog by lazy { SortedCatalog(pinnedCountries + OverseasCountryCatalog.sorted.sorted) }
private val pinnedCountries = listOf(CatalogEntry(ChinaRegionRoots.mainland.name))

/**
 * 选择国家或地区。
 *
 * 列表分成两部分：最前面是中国，其余是海外国家或地区，按拼音分组并带字母索引。
 * 每个条目在页面上只出现一次，搜索时同样按这两部分排列。
 * 没有匹配的名称可以直接作为自定义值使用。
 */
@Composable
internal fun CountryPickerPage(
    currentValue: String?,
    enabled: Boolean,
    onPick: (String) -> Unit,
    onClear: (() -> Unit)?,
    onBack: () -> Unit,
) {
    val current = currentValue?.takeIf(String::isNotBlank)
    val header: (@Composable () -> Unit)? = current?.let { value ->
        { CatalogCurrentRow(value, COUNTRY_ITEM_LABEL, enabled = enabled, onClear = { onClear?.invoke() }) }
    }
    CatalogListPage(
        title = "选择国家或地区",
        searchLabel = "搜索国家或地区",
        catalog = OverseasCountryCatalog.sorted,
        itemLabel = COUNTRY_ITEM_LABEL,
        customLengthMessage = "自定义内容最多 $MAX_CUSTOM_LENGTH 个字",
        currentValue = current,
        enabled = enabled,
        onPick = onPick,
        onBack = onBack,
        header = header,
        pinned = pinnedCountries,
        sectionLabel = OVERSEAS_SECTION_LABEL,
    )
}
