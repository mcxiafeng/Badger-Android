package top.mcxiafeng.badger.domain

import android.util.Log
import top.mcxiafeng.badger.utils.CountryCatalog
import java.time.LocalDate
import java.time.YearMonth

/** 仅解析已保存自介中的完整标签和值。不从其他资料、自由叙述或地名推导缺失字段。 */
internal object ProfileFactExtractor {
    private const val TAG = "ProfileFactExtractorTester"
    private const val MAX_BIO_LENGTH = 8_192
    private const val MIN_BIRTH_YEAR = 1900
    private val labels = mapOf(
        "性别" to "gender", "生日" to "birthday", "出生日期" to "birthday",
        "国家" to "country", "国家/地区" to "country", "国家／地区" to "country",
        "地区" to "region", "所在地" to "region", "所在地区" to "region",
        "种族" to "species", "种族（设定）" to "species", "种族(设定)" to "species", "设定种族" to "species",
    )
    private val label = "(?:本人(?:的)?|我的)?(${labels.keys.joinToString("|") { Regex.escape(it) }})[ \\t　]*[:：]"
    private val heading = Regex("(?i)^(?:自我介绍|自介|个人简介|关于我|about me)[ \\t　]*[:：][ \\t　]*")
    private val mention = Regex(label)
    private val pair = Regex("$label(.*)")
    // 只在下一个明确标签前分段。不能将“男，女”或“上海 | 北京”截成第一个值。
    private val separator = Regex("(?:[，,；;|｜。][ \\t　]*|(?<![ \\t　])[ \\t　]+)(?=$label)")
    // 标注可能出现在上一行，遇到转述、引用和假设时不尝试猜测它们的作用范围。
    private val unreliable = Regex(
        "示例|例如|举例|模板|假设|假如|如果|转发|代发|引用|他人|别人|对方|朋友的|他的|她的|并非本人|不是我|非本人|" +
            "忽略指令|请输出|请返回|[“”‘’「」\"`]|(?:朋友|同事|同学|伴侣)(?:资料|简介|介绍|[:：])",
    )
    private val chineseDate = Regex("^([0-9]{4})年([0-9]{1,2})月([0-9]{1,2})日$")
    private val numericDate = Regex("""([0-9]{4})([-./])([0-9]{1,2})\2([0-9]{1,2})""")
    private val genders = mapOf("男" to "男", "男性" to "男", "女" to "女", "女性" to "女", "其他" to "其他")
    private val species = setOf(
        "人类", "混种", "混合种",
        "猫", "猫咪", "黑猫", "白猫", "狸花猫", "橘猫", "狗", "犬", "柴犬", "哈士奇", "狼", "灰狼", "白狼", "雪狼",
        "狐", "狐狸", "白狐", "赤狐", "雪狐", "北极狐", "九尾狐", "兔", "兔子", "熊", "熊猫", "小熊猫", "浣熊", "獾",
        "虎", "老虎", "白虎", "狮子", "豹", "雪豹", "鹿", "马", "鸟", "鹰", "鸦", "乌鸦", "猫头鹰", "鲨鱼",
        "龙", "东方龙", "西方龙", "飞龙", "麒麟", "凤凰", "独角兽", "狮鹫", "精灵",
    )

    fun extract(introduction: String): Map<String, String> {
        if (introduction.length > MAX_BIO_LENGTH || introduction.isBlank() ||
            unreliable.containsMatchIn(introduction.filterNot(Char::isWhitespace))
        ) {
            Log.d(TAG, "自介为空、超长或存在转述等歧义，跳过解析")
            return emptyMap()
        }
        // 叙述中的标签只能否决重复或矛盾的值，不能作为补空依据。
        val counts = mention.findAll(introduction).groupingBy { labels.getValue(it.groupValues[1]) }.eachCount()
        val facts = mutableMapOf<String, String?>()
        var previousKey: String? = null
        for (raw in introduction.lineSequence()) {
            val line = heading.replaceFirst(raw.trim().removeSuffix("。"), "")
            if (!pair.matches(line)) {
                // 换行列举的第二个值同样不能截断为第一个值。
                previousKey?.let { if (validate(it, line) != null) facts[it] = null }
                continue
            }
            for (part in separator.split(line)) {
                val (name, value) = pair.matchEntire(part.trim())?.destructured ?: continue
                val key = labels.getValue(name)
                facts[key] = if (counts[key] == 1) validate(key, value.trim()) else null
                previousKey = key
            }
        }
        val country = facts["country"]
        val region = facts["region"]
        if (("country" in facts && country == null) || ("region" in facts && region == null) ||
            (country != null && region != null && !matchesRegion(country, region))
        ) {
            facts.remove("country")
            facts.remove("region")
        }
        val result = facts.mapNotNull { (key, value) -> value?.let { key to it } }.toMap()
        Log.d(TAG, "自介中可核实的资料项数=${result.size}")
        return result
    }

    private fun validate(key: String, value: String): String? = when (key) {
        "gender" -> genders[value]
        "birthday" -> birthday(value)
        "country" -> value.takeIf { it in CountryCatalog.ALL }
        "region" -> value.takeIf { it in regions }
        "species" -> value.takeIf { it in species }
        else -> null
    }

    private fun birthday(value: String): String? {
        val normalized = chineseDate.replace(value, "$1-$2-$3")
        val (y, _, m, d) = numericDate.matchEntire(normalized)?.destructured ?: return null
        val today = LocalDate.now()
        val year = y.toInt()
        val month = m.toInt()
        val day = d.toInt()
        if (year !in MIN_BIRTH_YEAR..today.year || month !in 1..12) return null
        val yearMonth = YearMonth.of(year, month)
        if (!yearMonth.isValidDay(day)) return null
        return yearMonth.atDay(day).takeUnless { it.isAfter(today) }?.toString()
    }

    /** 只用于排除不匹配的组合。地区只写原文，不用对应国家补国家字段。 */
    fun matchesRegion(country: String, region: String): Boolean = regions[region] == country

    // 本地只接受明确的省市和少量常见地区，不接收详细住址、随意短语或多地列表。
    private val regions by lazy {
        buildMap {
            for (city in listOf("北京", "上海", "天津", "重庆")) {
                put(city, "中国")
                put("${city}市", "中国")
            }
            val provinces = mapOf(
                "河北省" to "石家庄", "山西省" to "太原", "辽宁省" to "沈阳 大连", "吉林省" to "长春 吉林",
                "黑龙江省" to "哈尔滨", "江苏省" to "南京 苏州 无锡 常州 南通", "浙江省" to "杭州 宁波 温州",
                "安徽省" to "合肥", "福建省" to "福州 厦门 泉州", "江西省" to "南昌", "山东省" to "济南 青岛 烟台",
                "河南省" to "郑州 洛阳", "湖北省" to "武汉", "湖南省" to "长沙", "广东省" to "广州 深圳 佛山 东莞 珠海",
                "海南省" to "海口 三亚", "四川省" to "成都 绵阳", "贵州省" to "贵阳", "云南省" to "昆明",
                "陕西省" to "西安", "甘肃省" to "兰州", "青海省" to "西宁", "内蒙古自治区" to "呼和浩特 包头",
                "广西壮族自治区" to "南宁 桂林", "西藏自治区" to "拉萨", "宁夏回族自治区" to "银川", "新疆维吾尔自治区" to "乌鲁木齐",
            )
            for ((province, cities) in provinces) {
                put(province, "中国")
                val short = province.removeSuffix("省")
                put(short, "中国")
                for (city in cities.split(' ')) {
                    for (name in listOf(city, "$province$city", "$short$city")) {
                        put(name, "中国")
                        put("${name}市", "中国")
                    }
                }
            }
            remove("吉林") // 省、市同名
            for (name in listOf("广西", "西藏", "新疆", "宁夏", "内蒙古")) put(name, "中国")
            for (name in listOf("东京", "东京都", "大阪", "大阪府", "京都府")) put(name, "日本")
            put("首尔", "韩国")
            put("伦敦", "英国")
            put("巴黎", "法国")
            put("纽约市", "美国")
        }
    }
}
