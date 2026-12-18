package top.mcxiafeng.badger.pages.person.contact

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import top.mcxiafeng.badger.data.ContactField
import top.mcxiafeng.badger.data.ContactFieldValue
import top.mcxiafeng.badger.data.repository.ContactLocalFields
import top.mcxiafeng.badger.data.repository.ContactLocalIdentity
import top.mcxiafeng.badger.data.repository.LocalRegionPart
import top.mcxiafeng.badger.data.repository.LocalRegionRow

class LocalFieldDraftTest {
    @Test
    fun changingCountryKeepsExistingRegionTextAndOnlyInvalidatesVerifiedPath() {
        val draft = LocalFieldDraft(snapshot(), path = listOf("北京市", "朝阳区"))
            .update(RegionPart.Country, COUNTRY_ID, "日本")

        assertThat(draft.countryChangedWithExistingRegion).isTrue()
        assertThat(draft.regionInput(REGION_ID)).isEqualTo("朝阳区")
        assertThat(draft.path).isEmpty()
        assertThat(draft.valid).isTrue()

        val edited = draft.update(RegionPart.Region, REGION_ID, "東京都")
        assertThat(edited.countryChangedWithExistingRegion).isFalse()
        assertThat(edited.regionInput(REGION_ID)).isEqualTo("東京都")
        assertThat(edited.valid).isTrue()
    }

    @Test
    fun manualRegionTextCanBeClearedAndRestored() {
        val draft = LocalFieldDraft(snapshot())
        val cleared = draft.clearAll(RegionPart.Region)
        assertThat(cleared.regionInput(REGION_ID)).isNull()
        assertThat(cleared.region.clearAll).isTrue()
        assertThat(cleared.valid).isTrue()

        val restored = cleared.undo(RegionPart.Region)
        assertThat(restored.region.clearAll).isFalse()
        assertThat(restored.regionInput(REGION_ID)).isEqualTo("朝阳区")
    }

    @Test
    fun blankInputExplainsWhyTheDraftCannotBeSaved() {
        val invalid = LocalFieldDraft(snapshot()).update(RegionPart.Region, REGION_ID, " ")
        assertThat(invalid.valid).isFalse()
        assertThat(invalid.validationReason).isEqualTo("此项不能为空，请填写或选择")
    }

    @Test
    fun regionLookupUsesWhateverCountryIsCurrentlyWritten() {
        val original = LocalFieldDraft(snapshot())
        assertThat(original.lookupCountry).isEqualTo("中国")

        val overseas = original.update(RegionPart.Country, COUNTRY_ID, "日本")
        assertThat(overseas.lookupCountry).isEqualTo("日本")
        assertThat(overseas.regionInput(REGION_ID)).isEqualTo("朝阳区")

        // 目录里没有的写法同样可以按行政区划选择，由高德按名称查找。
        assertThat(original.update(RegionPart.Country, COUNTRY_ID, "手填的上层地区").lookupCountry).isEqualTo("手填的上层地区")
        assertThat(original.clearAll(RegionPart.Country).lookupCountry).isNull()
    }

    @Test
    fun choosingACountryFromTheCatalogOnlyChangesTheDraft() {
        val empty = snapshot().copy(country = LocalRegionPart(emptyList(), emptyList()), verifiedPath = emptyList())
        assertThat(LocalFieldDraft(empty).dirty).isFalse()

        val picked = LocalFieldDraft(empty).update(RegionPart.Country, null, "日本")
        assertThat(picked.dirty).isTrue()
        assertThat(picked.valid).isTrue()
        assertThat(picked.text(RegionPart.Country, null)).isEqualTo("日本")
        assertThat(picked.regionInput(REGION_ID)).isEqualTo("朝阳区")
    }

    private fun snapshot(): ContactLocalFields = ContactLocalFields(
        contactId = CONTACT_ID,
        identity = ContactLocalIdentity(1, null),
        country = part(COUNTRY_ID, "country", "中国"),
        region = part(REGION_ID, "region", "朝阳区"),
        pathRecord = null,
        verifiedPath = listOf("北京市", "朝阳区"),
    )

    private fun part(id: Long, key: String, text: String): LocalRegionPart {
        val definition = ContactField(id = id, fieldName = key, fieldKey = key, isSystem = true)
        val entry = ContactFieldValue(id = id, contactId = CONTACT_ID, fieldId = id, value = text)
        return LocalRegionPart(listOf(definition), listOf(LocalRegionRow(entry, definition)))
    }

    private companion object {
        const val CONTACT_ID = 1L
        const val COUNTRY_ID = 2L
        const val REGION_ID = 3L
    }
}
