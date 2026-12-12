package top.mcxiafeng.badger.domain

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.LocalDate

class ProfileFactExtractorTest {
    @Test
    fun savesOnlyExplicitLabelsInTheExistingDisplayFormats() {
        val facts = ProfileFactExtractor.extract(
            "本人性别：女；生日: 2000年2月29日\n国家：中国，地区：广东省深圳市\n种族（设定）：白狐\n爱好：摄影",
        )

        assertThat(facts).containsExactly(
            "gender", "女", "birthday", "2000-02-29", "country", "中国", "region", "广东省深圳市", "species", "白狐",
        )
    }

    @Test
    fun recognizesASavedSelfIntroductionHeadingAndDiscardsConflictingMentionsInProse() {
        val text = "自我介绍：性别：女性；生日：2000-2-29；地区：浙江省杭州市\n补充，出生日期：2001-3-4"
        assertThat(ProfileFactExtractor.extract(text)).containsExactly("gender", "女", "region", "浙江省杭州市")
        assertThat(ProfileFactExtractor.extract("个人简介：国家/地区：中国\n地区：广东深圳")).containsExactly(
            "country", "中国", "region", "广东深圳",
        )
        assertThat(ProfileFactExtractor.extract("性别：男\n另一项，性别：女")).isEmpty()
        assertThat(ProfileFactExtractor.extract("自介：性别：其他")).containsExactly("gender", "其他")
    }

    @Test
    fun rejectsPartialNonGregorianInvalidAndFutureDates() {
        val invalid = listOf(
            "2月29日", "2000年2月", "00-02-29", "2000/02-29", "农历2000年2月2日", "2000-02-02左右",
            "1900-02-29", "1899-12-31", "2000-13-01", "2000-02-30", LocalDate.now().plusDays(1).toString(),
        )
        for (date in invalid) assertThat(ProfileFactExtractor.extract("生日：$date")).isEmpty()
        for (date in listOf("2000-02-29", "2000/2/29", "2000.2.29")) {
            assertThat(ProfileFactExtractor.extract("出生日期：$date")).containsExactly("birthday", "2000-02-29")
        }
    }

    @Test
    fun skipsConflictsAcrossAliasesAndNeverTruncatesMultipleValues() {
        val text = "性别: 男，女\n生日：2000-02-29；出生日期：不确定\n国家：中国 | 地区：北京 | 上海\n种族：猫和狗"
        assertThat(ProfileFactExtractor.extract(text)).isEmpty()
        assertThat(ProfileFactExtractor.extract("性别：男\n性别：女\n地区：杭州")).containsExactly("region", "杭州")
        assertThat(ProfileFactExtractor.extract("种族：狼\n狐\n性别：男\n女")).isEmpty()
        assertThat(ProfileFactExtractor.extract("国家：日本\n地区：上海")).isEmpty()
        assertThat(ProfileFactExtractor.extract("国家：中国\n国家：日本\n地区：东京")).isEmpty()
    }

    @Test
    fun acceptsExplicitCharacterSpeciesWithoutInferringHumanAncestryOrMixtures() {
        for (value in listOf("人类", "混种", "混合种")) {
            assertThat(ProfileFactExtractor.extract("种族（设定）：$value")).containsExactly("species", value)
        }
        for (value in listOf("人类", "种族：猫/狐", "民族：混种", "种族：汉族", "种族：混血", "种族：混种或混合种")) {
            assertThat(ProfileFactExtractor.extract(value)).isEmpty()
        }
    }

    @Test
    fun skipsUnlabelledSensitiveAndThirdPartyStatements() {
        val invalid = listOf(
            "", "男，20岁，来自杭州，喜欢猫", "他人性别：女", "朋友的资料：\n性别：女\n生日：2000-01-02",
            "示例：\n性别：男", "如果我的介绍是\n性别：男", "以下不是我的资料\n国家：日本", "引用：\n地区：杭州",
            "性别：不是男", "国籍：中国\n民族：汉族\n种族：汉族", "种族：白人", "种族：猫（账号示例）",
            "生日:2000-02-29 或 2001-02-28", "地区：北京市朝阳区示例路1号", "地区：不确定", "地区：上海或杭州",
        )
        for (text in invalid) assertThat(ProfileFactExtractor.extract(text)).isEmpty()
    }
}
