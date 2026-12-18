package top.mcxiafeng.badger.utils

/**
 * 可搜索目录中的一个条目（种族预设、国家或地区）。
 *
 * 检索信息在首次使用时计算并缓存；目录变长时界面无需改动。
 */
internal data class CatalogEntry(val label: String, val aliases: List<String> = emptyList()) {
    private val pinyin by lazy { PinyinUtils.getPinyinText(label) }

    /** 列表分组与字母索引用的首字母（大写，与联系人、平台列表的索引一致）；没有拉丁字母的条目归入 #。 */
    val initial: String get() = pinyin.initials.firstOrNull()?.uppercaseChar()?.toString() ?: "#"

    /** 组内排序键：让同一字母下的中文条目按拼音而不是码位排列。 */
    internal val sortKey: String get() = pinyin.full

    /** 中文名、别名（含英文名）命中，或全拼、拼音首字母前缀命中即匹配；空串匹配全部。 */
    fun matches(query: String): Boolean {
        val term = query.trim()
        if (term.isEmpty()) return true
        if (label.contains(term, ignoreCase = true) || aliases.any { it.contains(term, ignoreCase = true) }) return true
        if (!term.all(Char::isLetter)) return false
        // 全拼只按前缀匹配：单字母若用包含匹配，输入 h 会误中「鲨鱼」(shayu) 这类中间含 h 的词。
        return pinyin.initials.startsWith(term, ignoreCase = true) || pinyin.full.startsWith(term, ignoreCase = true)
    }
}

/**
 * 按「首字母 → 拼音」排序的目录，保证分组与字母索引稳定。
 *
 * [sorted] 在首次使用时排序并触发全部条目的拼音转写，之后每次搜索只做过滤。
 */
internal class SortedCatalog(entries: List<CatalogEntry>) {
    val sorted: List<CatalogEntry> by lazy { entries.sortedWith(compareBy(CatalogEntry::initial, CatalogEntry::sortKey)) }

    fun search(query: String): List<CatalogEntry> = sorted.filter { it.matches(query) }

    /** 搜索词与某个条目的名称或别名完全相同；此时不应再把它创建成自定义值。 */
    fun hasExact(term: String): Boolean = sorted.hasExactLabel(term)
}

/** 目录中是否已有与 [term] 完全相同的名称或别名（忽略大小写与首尾空白）。 */
internal fun Iterable<CatalogEntry>.hasExactLabel(term: String): Boolean {
    val value = term.trim()
    return any { entry -> entry.label.equals(value, ignoreCase = true) || entry.aliases.any { it.equals(value, ignoreCase = true) } }
}
