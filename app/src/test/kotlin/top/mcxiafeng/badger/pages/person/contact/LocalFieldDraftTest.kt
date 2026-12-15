package top.mcxiafeng.badger.pages.person.contact

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import top.mcxiafeng.badger.data.ContactField
import top.mcxiafeng.badger.data.ContactFieldValue
import top.mcxiafeng.badger.data.repository.ContactLocalFields
import top.mcxiafeng.badger.data.repository.ContactLocalIdentity
import top.mcxiafeng.badger.data.repository.GaodeService
import top.mcxiafeng.badger.data.repository.LocalRegionPart
import top.mcxiafeng.badger.data.repository.LocalRegionRow

class LocalFieldDraftTest {
    @Test
    fun changingCountryAndChoosingRefillRequiresAnEditedRegion() {
        val draft = original().update(RegionPart.Country, COUNTRY_ID, "日本")
            .copy(existingRegion = ExistingRegionChoice.Edit)

        assertThat(draft.needsNewRegion).isTrue()
        assertThat(draft.valid).isFalse()
        assertThat(draft.regionInput(REGION_ID)).isNull()
        assertThat(draft.base.region.rows.single().value.value).isEqualTo("朝阳区")
        assertThat(draft.update(RegionPart.Region, REGION_ID, " ").valid).isFalse()
        val sameAsOriginal = draft.update(RegionPart.Region, REGION_ID, "朝阳区")
        assertThat(sameAsOriginal.regionInput(REGION_ID)).isEqualTo("朝阳区")
        assertThat(sameAsOriginal.valid).isFalse()
        assertThat(sameAsOriginal.regionToSave.rows).isEmpty()
        val filled = draft.update(RegionPart.Region, REGION_ID, "東京都")
        assertThat(filled.valid).isTrue()
        assertThat(filled.regionToSave.rows).containsEntry(REGION_ID, "東京都")
    }

    @Test
    fun countryChoicesDoNotDiscardTheUnsubmittedRegionText() {
        val draft = original().update(RegionPart.Region, REGION_ID, "東京都")
            .update(RegionPart.Country, COUNTRY_ID, "日本")
        val keep = draft.copy(existingRegion = ExistingRegionChoice.Keep)
        val clear = keep.copy(existingRegion = ExistingRegionChoice.Clear)
        val edit = clear.copy(existingRegion = ExistingRegionChoice.Edit)

        assertThat(keep.regionToSave.rows).isEmpty()
        assertThat(clear.regionToSave.clearAll).isTrue()
        assertThat(edit.regionToSave.rows).containsEntry(REGION_ID, "東京都")
        assertThat(edit.regionInput(REGION_ID)).isEqualTo("東京都")
        assertThat(edit.valid).isTrue()
        val cleared = edit.update(RegionPart.Region, REGION_ID, null)
        assertThat(cleared.isCleared(RegionPart.Region, REGION_ID)).isTrue()
        val undone = cleared.undoClear(RegionPart.Region, REGION_ID)
        assertThat(undone.regionInput(REGION_ID)).isNull()
        assertThat(undone.isCleared(RegionPart.Region, REGION_ID)).isFalse()
    }

    @Test
    fun regionLookupUsesTheDraftCountryAndRespectsTheExistingRegionDecision() {
        val original = original()
        assertThat(original.gaodeService).isEqualTo(GaodeService.Domestic)

        val overseas = original.update(RegionPart.Country, COUNTRY_ID, "日本")
        assertThat(overseas.gaodeService).isNull()
        val ready = overseas.copy(existingRegion = ExistingRegionChoice.Edit)
        assertThat(ready.gaodeService).isEqualTo(GaodeService.Overseas)
        assertThat(ready.gaodeCountry).isEqualTo("日本")
        assertThat(original.update(RegionPart.Country, COUNTRY_ID, "中国香港")
            .copy(existingRegion = ExistingRegionChoice.Edit).gaodeService).isEqualTo(GaodeService.Domestic)
        assertThat(original.update(RegionPart.Country, COUNTRY_ID, "手填的上层地区")
            .copy(existingRegion = ExistingRegionChoice.Edit).gaodeService).isNull()
    }

    private fun original(): LocalFieldDraft {
        val snapshot = ContactLocalFields(
            contactId = CONTACT_ID,
            identity = ContactLocalIdentity(1, null),
            country = part(COUNTRY_ID, "country", "中国"),
            region = part(REGION_ID, "region", "朝阳区"),
            pathRecord = null,
            verifiedPath = emptyList(),
            speciesRecord = null,
        )
        return LocalFieldDraft(snapshot, LocalEditor.Region)
    }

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
