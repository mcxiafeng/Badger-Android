package top.mcxiafeng.badger.pages.person.contact

import android.app.Application
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.utils.CatalogEntry

/** 目录搜索与自定义输入规则，种族选择页使用；国家选择页的用例随地区功能补充。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class CatalogSearchTest {
    @Test
    fun aSingleLetterOnlyMatchesTheStartOfAPinyinSyllable() {
        // 鲨鱼 (shayu) 的 h 在音节中间：输入 h 不应命中它。
        assertThat(CatalogEntry("鲨鱼").matches("h")).isFalse()
        assertThat(CatalogEntry("狐狸").matches("h")).isTrue()
        assertThat(CatalogEntry("狐狸").matches("hl")).isTrue()
        assertThat(CatalogEntry("狐狸").matches("huli")).isTrue()
        assertThat(CatalogEntry("狐狸").matches("ul")).isFalse()
    }

    @Test
    fun speciesMatchLabelsAliasesAndPinyin() {
        val labels = { query: String -> SpeciesCatalog.sorted.search(query).map { it.label } }
        // 「鬣狗」的名字里也含「狗」，所以输入「狗」会同时命中两者。
        assertThat(labels("狗")).containsAtLeast("犬", "鬣狗")
        // 「非洲野犬」的英文别名里也含 dog，所以会一起被搜到。
        assertThat(labels("dog")).contains("犬")
        assertThat(labels("狐狸")).containsExactly("狐狸")
        assertThat(labels("hl")).contains("狐狸")
        assertThat(labels("龙")).containsAtLeast("龙", "东方龙")
    }

    @Test
    fun speciesAreListedOnceAndSortedByInitialForTheAlphabetIndex() {
        val entries = SpeciesCatalog.sorted.sorted
        assertThat(entries.map { it.label }).containsNoDuplicates()
        assertThat(entries.map { it.label }).containsAtLeast("人类", "犬", "猫", "狐狸", "狼", "龙", "混种")
        assertThat(entries.map { it.initial }).isInOrder()
    }

    @Test
    fun aSearchTermThatAlreadyNamesAPresetIsNotOfferedAsACustomValue() {
        assertThat(SpeciesCatalog.sorted.hasExact("狗")).isTrue()
        assertThat(SpeciesCatalog.sorted.hasExact(" 赤狐 ")).isTrue()
        assertThat(SpeciesCatalog.sorted.hasExact("九尾狐")).isFalse()
    }

    @Test
    fun pureLettersWaitForTheSearchKeyBeforeBecomingACustomValue() {
        // 输入法组字过程中的拼音 (huli) 不应立即可用；按下搜索键后才算确定。
        assertThat(customCandidate("huli", submitted = false)).isNull()
        assertThat(customCandidate("huli", submitted = true)).isEqualTo("huli")
        assertThat(customCandidate("赤狐", submitted = false)).isEqualTo("赤狐")
        assertThat(customCandidate("   ", submitted = true)).isNull()
    }
}
