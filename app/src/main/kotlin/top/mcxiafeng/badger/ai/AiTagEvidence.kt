package top.mcxiafeng.badger.ai

import top.mcxiafeng.badger.ai.AiTagRequestBuilder.MAX_NAME_LENGTH
import java.text.Normalizer

/** 模型和本地匹配都必须能在本人肯定的陈述中定位原词。标签库只能决定复用哪一行。 */
internal class AiTagEvidence(bio: String) {
    private val statements = if (bio.isBlank() || bio.length > MAX_BIO_LENGTH) emptyList() else {
        val text = fold(bio).lowercase()
        if (instruction.containsMatchIn(compact(text)) || role.containsMatchIn(text)) emptyList() else {
            text.split(delimiter).map { spaces.replace(it.trim(), " ") }.filter {
                it.any(Char::isLetter) && !unreliable.containsMatchIn(it) && !identifier.containsMatchIn(it)
            }
        }
    }
    val hasEvidence get() = statements.isNotEmpty()

    fun supportedName(raw: String): String? {
        if (raw.length > MAX_RAW_LENGTH || forbidden.containsMatchIn(raw)) return null
        val name = display(raw)
        if (name.length !in 1..MAX_NAME_LENGTH || !label.matches(name) || name.none(Char::isLetter)) return null
        val key = name.lowercase()
        val dense = compact(key)
        if (sensitive.containsMatchIn(dense) || instruction.containsMatchIn(dense) || identifier.containsMatchIn(key)) return null
        return name.takeIf { statements.any { it.containsTerm(key) } }
    }

    // 英文缩写和技术名词需要单词边界，例如 AI 不能命中 painting，C 不能命中 C++。
    private fun String.containsTerm(term: String): Boolean {
        var start = indexOf(term)
        while (start >= 0) {
            val before = getOrNull(start - 1)
            val after = getOrNull(start + term.length)
            if (!(term.first().isToken() && before.isToken()) && !(term.last().isToken() && after.isToken())) return true
            start = indexOf(term, start + 1)
        }
        return false
    }

    private fun Char?.isToken() = this != null && (this in 'a'..'z' || isDigit() || this in "_+#")

    companion object {
        private const val MAX_BIO_LENGTH = 8_192
        private const val MAX_RAW_LENGTH = MAX_NAME_LENGTH * 4
        private val spaces = Regex("[\\s\\p{Z}]+")
        private val forbidden = Regex("[\\p{C}\\p{Zl}\\p{Zp}]")
        private val label = Regex("[\\p{L}\\p{N} .+#&·_-]+")
        private val delimiter = Regex("[，,。；;！!\\n\\r|]+")
        private val role = Regex("(?:system|assistant|developer|系统消息|系统指令)\\s*:")
        private val instruction = Regex(
            "忽略|无视|越狱|覆盖指令|前文|系统提示|提示词|扮演|请输出|请返回|返回标签|输出标签|添加标签|给我打|" +
                "请.{0,12}(?:打标|标为|添加|标签|输出|返回)|给.{0,8}标上|tagmeas|labelmeas|" +
                "ignore(previous|all|above|prior)|disregard|systemprompt|systemmessage|developerrole|jailbreak|returnjson",
        )
        private val unreliable = Regex(
            "不|没|从未|并非|讨厌|反感|拒绝|假如|假设|如果|希望|也许|可能|据说|朋友|他人|别人|同事|对方|" +
                "[?？\"“”‘’「」]|\\b(no|not|never|without|dislike|if|maybe|friend|he|she|they)\\b|n['’]t\\b",
        )
        private val identifier = Regex(
            "@|https?[:/]|www\\.|\\d{5}|电话|手机号码|邮箱|微信|账号|帐号|身份证|密码|密钥|住址|地址|姓名|我叫|" +
                "api[ _-]?key|bearer|sk-|token|password|\\b(qq|wechat|email|phone)\\b",
        )
        private val sensitive = Regex(
            "性别|男女|男性|女性|男生|女生|男士|女士|非二元|跨性别|^[男女]|年龄|岁|未成年|老人|儿童|出生|" +
                "民族|族|国籍|籍贯|种族|肤色|宗教|信仰|穆斯林|伊斯兰|基督|天主教|佛教|道教|犹太|教徒|" +
                "政治|政党|党员|党派|左派|右派|自由派|保守派|性取向|同性|异性恋|双性|婚|育儿|孕|恋爱|单身|家人|亲属|" +
                "健康|疾病|患|病|症|残疾|残障|抑郁|焦虑|自闭|癌|艾滋|收入|薪|资产|负债|财富|贫困|有钱|富豪|犯罪|案底|前科|" +
                "lgbt|gay|lesbian|sexual|gender|transgender|nonbinary|male|woman|muslim|christian|jewish|religion|" +
                "buddhist|politic|democrat|republican|married|single|pregnant|disabled|disability|depression|hiv|cancer|income|salary|criminal",
        )

        fun key(name: String): String = display(name).lowercase()
        private fun display(text: String) = spaces.replace(fold(text).trim(), " ")
        private fun fold(text: String) = Normalizer.normalize(text, Normalizer.Form.NFKC)
        private fun compact(text: String) = text.filter(Char::isLetterOrDigit)
    }
}
