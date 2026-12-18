package top.mcxiafeng.badger.utils

import android.icu.text.Transliterator
import android.util.Log
import java.text.Normalizer

object PinyinUtils {

    /** 拼音转写器（Han-Latin），将汉字转为带声调的拼音 */
    private val transliterator: Transliterator? by lazy {
        try {
            Transliterator.getInstance("Han-Latin")
        } catch (e: Exception) {
            Log.e("PinyinUtils", "Transliterator not available", e)
            null
        }
    }

    /**
     * 获取单个字符的首字母（大写）
     *
     * 使用 ICU Transliterator 将汉字转拼音，覆盖率远超手工 Map。
     * 降级策略：ICU 不可用时回退到 Map 查表。
     */
    fun getPinyinInitial(char: Char): String =
        latinSyllable(char)?.first()?.uppercaseChar()?.toString() ?: "#"

    /**
     * 整词的拼音检索信息：连写拼音与逐字首字母。
     *
     * 例如「狐狸」→ full = "huli"、initials = "HL"；得不到拉丁字母的字符（数字、标点）被忽略。
     */
    fun getPinyinText(text: String): PinyinText {
        val syllables = text.mapNotNull(::latinSyllable)
        return PinyinText(full = syllables.joinToString(""), initials = syllables.map { it.first() }.joinToString(""))
    }

    /**
     * 获取姓名首字母
     */
    fun getContactPinyinInitial(name: String): String {
        return name.takeIf { it.isNotEmpty() }
            ?.first()
            ?.let { getPinyinInitial(it) }
            ?: "#"
    }

    /** 单字对应的去声调小写拼音；无法得到拉丁字母时返回 null。 */
    private fun latinSyllable(char: Char): String? {
        if (char in 'A'..'Z') return char.lowercaseChar().toString()
        if (char in 'a'..'z') return char.toString()

        // Han-Latin 返回带声调拼音如 "Ài"，需去声调
        val pinyin = transliterator?.transliterate(char.toString()) ?: return null
        return Normalizer.normalize(pinyin, Normalizer.Form.NFD)
            .filter { it in 'A'..'Z' || it in 'a'..'z' }
            .lowercase()
            .ifEmpty { null }
    }
}

/** [PinyinUtils.getPinyinText] 的结果：连写拼音与逐字首字母。 */
data class PinyinText(val full: String, val initials: String)