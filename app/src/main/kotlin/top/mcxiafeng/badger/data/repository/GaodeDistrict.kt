package top.mcxiafeng.badger.data.repository

import top.mcxiafeng.badger.utils.CountryCatalog
import java.util.Locale

/** 只有已校验的区划编码能用于下钻。国内街道共用父区县的 adcode。 */
data class GaodeDistrict(
    val name: String,
    val adcode: String,
    val level: String,
    // 兼容旧三参数构造。网络响应显式绑定来源，后续 copy 改动编码不会切换服务。
    val service: GaodeService = if (GaodeService.Overseas.acceptsCode(adcode)) GaodeService.Overseas else GaodeService.Domestic,
) {
    internal val pathKey: String get() = "$adcode:$name"
    internal val isLeaf: Boolean get() = when (service) {
        GaodeService.Domestic -> level == "street"
        GaodeService.Overseas -> adcode.globalPrefix().length == GLOBAL_CODE_LENGTH
    }

    internal fun accepts(child: GaodeDistrict): Boolean {
        if (child.service != service || child.level == "country") return false
        if (service == GaodeService.Domestic) return child.adcode != adcode || child.level == "street"
        val prefix = adcode.globalPrefix()
        val next = child.adcode.globalPrefix()
        return next.length > prefix.length && next.startsWith(prefix)
    }
}

data class GaodeQueryResult(val top: GaodeDistrict?, val children: List<GaodeDistrict>)

/** 只从本机国家目录构建查询，绝不使用自由输入的地区或联系人的详细地址。 */
internal class GaodeCountryQuery private constructor(
    val service: GaodeService,
    val keyword: String,
    val matches: (GaodeDistrict) -> Boolean,
) {
    companion object {
        fun fromCatalog(country: String): GaodeCountryQuery? {
            if (country !in CountryCatalog.ALL) return null
            CountryCatalog.domesticAdcode(country)?.let { code ->
                return GaodeCountryQuery(GaodeService.Domestic, code) { it.adcode == code }
            }
            // 海外文档的 langCode 缺省说明和示例不一致。用目录对应的英文名称查询，兼容中英文响应。
            val locale = aliases[country]?.let { Locale("", it) } ?: localesByName[country]
            val english = locale?.getDisplayCountry(Locale.ENGLISH)?.takeIf(String::isNotBlank)
            val names = listOfNotNull(country, english, locale?.getDisplayCountry(Locale.SIMPLIFIED_CHINESE))
            return GaodeCountryQuery(GaodeService.Overseas, english ?: country) { district ->
                district.level == "country" && district.adcode.globalPrefix().length == COUNTRY_DIGITS &&
                    names.any { it.equals(district.name, ignoreCase = true) }
            }
        }

        private val localesByName by lazy {
            Locale.getISOCountries().map { Locale("", it) }.associateBy { it.getDisplayCountry(Locale.SIMPLIFIED_CHINESE) }
        }
        private val aliases = mapOf(
            "波黑" to "BA", "刚果(金)" to "CD", "刚果(布)" to "CG", "中非" to "CF", "多米尼加" to "DO",
            "梵蒂冈" to "VA", "巴勒斯坦" to "PS", "斯威士兰" to "SZ", "密克罗尼西亚" to "FM", "马绍尔群岛" to "MH",
        )
    }
}

internal fun GaodeService.acceptsCode(code: String): Boolean = when (this) {
    GaodeService.Domestic -> DOMESTIC_CODE.matches(code)
    GaodeService.Overseas -> OVERSEAS_CODE.matches(code) && !code.startsWith("000")
}

/** 海外九位编码依次为国家三位和省、市、区各两位；未展开的尾段为 00。 */
private fun String.globalPrefix(): String {
    var end = length
    while (end > COUNTRY_DIGITS && regionMatches(end - SUBDIVISION_DIGITS, "00", 0, SUBDIVISION_DIGITS)) {
        end -= SUBDIVISION_DIGITS
    }
    return take(end)
}

private const val GLOBAL_CODE_LENGTH = 9
private const val COUNTRY_DIGITS = 3
private const val SUBDIVISION_DIGITS = 2
private val DOMESTIC_CODE = Regex("[0-9]{6}")
private val OVERSEAS_CODE = Regex("[0-9]{$GLOBAL_CODE_LENGTH}")
