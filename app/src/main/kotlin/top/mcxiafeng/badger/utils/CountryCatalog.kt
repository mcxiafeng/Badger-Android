package top.mcxiafeng.badger.utils

import java.util.Locale

/**
 * 国家/地区内置目录。
 *
 * **为什么内置**:高德 Web 服务 API 没有「全球国家列表」端点,行政区域查询
 * (`/v3/config/district`) 只覆盖中国行政区划。联系人国家字段需要「直接选择」体验,
 * 因此国家列表用本地目录,选中后的省/市/区下钻仍走高德 API。
 *
 * 顺序按地理分区排列(亚洲 → 欧洲 → 非洲 → 美洲 → 大洋洲 → 其他地区),便于浏览。
 */
object CountryCatalog {

    /** 中国大陆 + 常用国家/地区中文名。 */
    val ALL: List<String> by lazy { RAW.split(',').map { it.trim() }.filter { it.isNotEmpty() } }

    /**
     * 按关键字过滤国家/地区。
     *
     * @param keyword 关键字,空串返回全部;匹配中文子串(忽略大小写)
     */
    fun filter(keyword: String): List<String> {
        val kw = keyword.trim()
        if (kw.isEmpty()) return ALL
        return ALL.filter { it.contains(kw, ignoreCase = true) }
    }

    /** 国内区划根节点使用固定编码，其他国家使用全球接口。 */
    fun domesticAdcode(countryName: String): String? = DOMESTIC_ADCODES[countryName.trim()]

    /** 用系统地区名称发起海外国家查询，同时保留目录里的中文名称用于核对结果。 */
    internal fun overseasSearchLocale(countryName: String): Locale? =
        localeAliases[countryName]?.let { Locale("", it) } ?: localizedCountries[countryName]

    private val localizedCountries by lazy {
        Locale.getISOCountries().map { Locale("", it) }
            .associateBy { it.getDisplayCountry(Locale.SIMPLIFIED_CHINESE) }
    }

    private val localeAliases = mapOf(
        "波黑" to "BA", "刚果(金)" to "CD", "刚果(布)" to "CG", "中非" to "CF",
        "多米尼加" to "DO", "梵蒂冈" to "VA", "巴勒斯坦" to "PS", "斯威士兰" to "SZ",
        "密克罗尼西亚" to "FM", "马绍尔群岛" to "MH",
    )

    private val DOMESTIC_ADCODES = mapOf(
        "中国" to "100000",
        "中国香港" to "810000",
        "中国澳门" to "820000",
        "中国台湾" to "710000",
    )

    private const val RAW =
        // 亚洲
        "中国,蒙古,朝鲜,韩国,日本,越南,老挝,柬埔寨,泰国,缅甸,马来西亚,新加坡,印度尼西亚,文莱,菲律宾," +
            "东帝汶,印度,巴基斯坦,孟加拉国,斯里兰卡,尼泊尔,不丹,马尔代夫,哈萨克斯坦,吉尔吉斯斯坦," +
            "塔吉克斯坦,乌兹别克斯坦,土库曼斯坦,阿富汗,伊朗,伊拉克,叙利亚,约旦,黎巴嫩,以色列,巴勒斯坦," +
            "沙特阿拉伯,也门,阿曼,阿联酋,卡塔尔,巴林,科威特,格鲁吉亚,亚美尼亚,阿塞拜疆,土耳其,塞浦路斯," +
            // 欧洲
            "俄罗斯,乌克兰,白俄罗斯,摩尔多瓦,波兰,捷克,斯洛伐克,匈牙利,罗马尼亚,保加利亚,塞尔维亚," +
            "克罗地亚,斯洛文尼亚,波黑,黑山,北马其顿,阿尔巴尼亚,希腊,意大利,梵蒂冈,圣马力诺,马耳他," +
            "西班牙,葡萄牙,安道尔,法国,摩纳哥,英国,爱尔兰,荷兰,比利时,卢森堡,德国,奥地利,瑞士," +
            "列支敦士登,丹麦,挪威,瑞典,芬兰,冰岛,爱沙尼亚,拉脱维亚,立陶宛," +
            // 非洲
            "埃及,利比亚,突尼斯,阿尔及利亚,摩洛哥,苏丹,南苏丹,埃塞俄比亚,厄立特里亚,吉布提,索马里," +
            "肯尼亚,乌干达,坦桑尼亚,卢旺达,布隆迪,刚果(金),刚果(布),中非,喀麦隆,乍得,尼日尔,尼日利亚," +
            "贝宁,多哥,加纳,科特迪瓦,利比里亚,塞拉利昂,几内亚,几内亚比绍,塞内加尔,冈比亚,毛里塔尼亚," +
            "马里,布基纳法索,佛得角,圣多美和普林西比,赤道几内亚,加蓬,安哥拉,赞比亚,马拉维,莫桑比克," +
            "津巴布韦,博茨瓦纳,纳米比亚,南非,莱索托,斯威士兰,马达加斯加,毛里求斯,塞舌尔,科摩罗," +
            // 美洲
            "美国,加拿大,墨西哥,危地马拉,伯利兹,萨尔瓦多,洪都拉斯,尼加拉瓜,哥斯达黎加,巴拿马,古巴," +
            "牙买加,海地,多米尼加,巴哈马,特立尼达和多巴哥,巴巴多斯,格林纳达,圣卢西亚,哥伦比亚,委内瑞拉," +
            "圭亚那,苏里南,厄瓜多尔,秘鲁,巴西,玻利维亚,巴拉圭,乌拉圭,阿根廷,智利," +
            // 大洋洲
            "澳大利亚,新西兰,巴布亚新几内亚,斐济,所罗门群岛,瓦努阿图,萨摩亚,汤加,基里巴斯,瑙鲁," +
            "图瓦卢,密克罗尼西亚,马绍尔群岛,帕劳," +
            // 其他地区
            "中国香港,中国澳门,中国台湾,关岛,波多黎各,格陵兰,法罗群岛,百慕大"
}
