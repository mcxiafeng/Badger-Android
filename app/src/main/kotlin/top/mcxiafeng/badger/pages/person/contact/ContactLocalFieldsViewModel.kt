package top.mcxiafeng.badger.pages.person.contact

import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import top.mcxiafeng.badger.data.repository.ContactEditAccountChanged
import top.mcxiafeng.badger.data.repository.ContactLocalEdit
import top.mcxiafeng.badger.data.repository.ContactLocalFields
import top.mcxiafeng.badger.data.repository.ContactLocalFieldsRepository
import top.mcxiafeng.badger.data.repository.GaodeConfig
import top.mcxiafeng.badger.data.repository.GaodeService
import top.mcxiafeng.badger.data.repository.LocalFieldsSaveResult
import top.mcxiafeng.badger.data.repository.LocalRegionEdit
import top.mcxiafeng.badger.data.repository.LocalRegionPart
import top.mcxiafeng.badger.utils.CountryCatalog
import javax.inject.Inject

internal enum class LocalEditor { Species, Region }
internal enum class RegionPart(val label: String) { Country("国家或上层地区"), Region("本地地区") }
internal enum class ExistingRegionChoice { Keep, Edit, Clear }

@Immutable
internal data class ContactLocalFieldsState(
    val fields: ContactLocalFields? = null,
    val draft: LocalFieldDraft? = null,
    val busy: Boolean = false,
    val error: String? = null,
    val conflict: ContactLocalFields? = null,
    val unavailable: Boolean = false,
    val reading: Boolean = true,
    val configuredGaodeServices: Set<GaodeService>? = null,
) {
    fun summaryStatus(): String? = when {
        fields != null -> null
        reading -> "读取中"
        else -> error ?: "暂时无法读取"
    }

    fun regionSummary(part: RegionPart): String? {
        val saved = fields ?: return null
        val rows = if (part == RegionPart.Country) saved.country.rows else saved.region.rows
        return rows.map { it.value.value }.filter(String::isNotBlank).joinToString("\n").ifEmpty { null }
    }
}

@Immutable
internal data class LocalFieldDraft(
    val base: ContactLocalFields,
    val editor: LocalEditor,
    val country: LocalRegionEdit = LocalRegionEdit(),
    val region: LocalRegionEdit = LocalRegionEdit(),
    val existingRegion: ExistingRegionChoice? = null,
    val path: List<String> = emptyList(),
    val species: String? = base.species,
    private val replacementInput: Map<Long?, String?> = emptyMap(),
) {
    val dirty: Boolean get() = species != base.species || country != LocalRegionEdit() ||
        region != LocalRegionEdit() || path.isNotEmpty()

    val regionDecisionRequired: Boolean
        get() = base.country.rows.any {
            it.value.value.isNotBlank() && (country.clearAll || it.value.id in country.rows)
        } && base.region.rows.any { it.value.value.isNotBlank() }

    val editableRegion: Boolean get() = !regionDecisionRequired || existingRegion == ExistingRegionChoice.Edit

    val regionToSave: LocalRegionEdit get() = when (existingRegion.takeIf { regionDecisionRequired }) {
        ExistingRegionChoice.Keep -> LocalRegionEdit()
        ExistingRegionChoice.Clear -> LocalRegionEdit(clearAll = true)
        else -> region
    }
    val pathToSave: List<String> get() = if (editableRegion) path else emptyList()
    val replacingRegion: Boolean get() = regionDecisionRequired && existingRegion == ExistingRegionChoice.Edit
    val needsNewRegion: Boolean get() = replacingRegion && region.rows.values.none { !it.isNullOrBlank() } && path.isEmpty()

    // Keep the user's visible input even when it equals the original and produces no write.
    fun regionInput(id: Long?): String? = when {
        !replacingRegion -> text(RegionPart.Region, id)
        region.clearAll -> null
        id in replacementInput -> replacementInput[id]
        else -> region.rows[id]
    }

    fun isCleared(part: RegionPart, id: Long): Boolean = change(part).rows.let { id in it && it[id] == null }

    fun undoClear(part: RegionPart, id: Long): LocalFieldDraft {
        val original = baseline(part).rows.firstOrNull { it.value.id == id }?.value?.value
        val restored = update(part, id, original)
        return if (part == RegionPart.Region) restored.copy(replacementInput = replacementInput - id) else restored
    }

    val valid: Boolean get() = species?.isBlank() != true &&
        (country.rows.values + regionToSave.rows.values).none { it?.isBlank() == true } &&
        (!regionDecisionRequired || existingRegion != null) && !needsNewRegion

    fun baseline(part: RegionPart): LocalRegionPart = if (part == RegionPart.Country) base.country else base.region
    fun change(part: RegionPart): LocalRegionEdit = if (part == RegionPart.Country) country else region

    fun text(part: RegionPart, id: Long?): String? {
        val edit = change(part)
        if (edit.clearAll) return null
        if (id in edit.rows) return edit.rows[id]
        return baseline(part).rows.firstOrNull { it.value.id == id }?.value?.value
    }

    val gaodeCountry: String?
        get() {
            if (!editableRegion || region.clearAll || base.region.rows.size > 1 || base.country.rows.size > 1) return null
            val target = base.region.rows.singleOrNull()
            if (target?.editable == false || (target == null && base.region.insertDefinition == null)) return null
            return text(RegionPart.Country, base.country.rows.singleOrNull()?.value?.id)
                ?.trim()?.takeIf { it in CountryCatalog.ALL }
        }

    val gaodeService: GaodeService?
        get() = gaodeCountry?.let { GaodeService.forCatalogCountry(it) }

    fun update(part: RegionPart, id: Long?, value: String?, selectedPath: List<String> = emptyList()): LocalFieldDraft {
        val oldValue = baseline(part).rows.firstOrNull { it.value.id == id }?.value?.value
        val changes = change(part).rows
        val updated = LocalRegionEdit(if (oldValue == value) changes - id else changes + (id to value))
        if (part == RegionPart.Country) return changeCountry(updated)
        return copy(
            region = updated,
            path = selectedPath.takeUnless { country == LocalRegionEdit() &&
                updated == LocalRegionEdit() && it == base.verifiedPath }.orEmpty(),
            replacementInput = if (replacingRegion) replacementInput + (id to value) else replacementInput - id,
        )
    }

    fun clearAll(part: RegionPart): LocalFieldDraft = if (part == RegionPart.Country) {
        changeCountry(LocalRegionEdit(clearAll = true))
    } else copy(region = LocalRegionEdit(clearAll = true), path = emptyList(), replacementInput = emptyMap())

    fun undo(part: RegionPart): LocalFieldDraft = if (part == RegionPart.Country) {
        changeCountry(LocalRegionEdit())
    } else copy(region = LocalRegionEdit(), path = emptyList(), replacementInput = emptyMap())

    private fun changeCountry(edit: LocalRegionEdit): LocalFieldDraft {
        if (edit == country) return this
        return copy(country = edit, existingRegion = null, path = emptyList())
    }
}

@HiltViewModel
internal class ContactLocalFieldsViewModel @Inject constructor(
    private val repository: ContactLocalFieldsRepository,
    private val gaode: GaodeConfig,
) : ViewModel() {
    private val _state = MutableStateFlow(ContactLocalFieldsState())
    val state = _state.asStateFlow()
    private var readJob: Job? = null
    private var contactId: Long? = null

    fun load(id: Long, open: LocalEditor? = null) {
        if (_state.value.busy && _state.value.draft != null) return
        readJob?.cancel()
        if (contactId != id) _state.value = ContactLocalFieldsState()
        contactId = id
        readJob = viewModelScope.launch {
            try {
                val fields = repository.read(id)
                if (!repository.isActive()) return@launch
                val current = _state.value
                val readError = if (fields == null) "联系人已不可用" else null
                _state.value = current.copy(fields = fields, reading = false,
                    error = if (current.draft == null) readError else current.error,
                    draft = current.draft ?: fields?.let { base -> open?.let { LocalFieldDraft(base, it) } })
                Log.d(TAG, "已读取联系人本机字段，联系人可用=${fields != null}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "读取联系人本机字段失败", e)
                if (repository.isActive() && _state.value.draft == null) {
                    _state.value = _state.value.copy(reading = false, error = "读取失败，请重试")
                }
            }
        }
    }

    fun open(id: Long, editor: LocalEditor) {
        val current = _state.value
        val base = current.fields?.takeIf { it.contactId == id }
        if (base == null) load(id, editor)
        else _state.value = current.copy(draft = LocalFieldDraft(base, editor), error = null, conflict = null, unavailable = false)
        if (editor == LocalEditor.Region) loadGaodeConfiguration()
        Log.d(TAG, "打开本机字段编辑，editor=$editor")
    }

    private fun loadGaodeConfiguration() {
        _state.value = _state.value.copy(configuredGaodeServices = null)
        viewModelScope.launch {
            val configured = GaodeService.entries.filter { service ->
                try {
                    gaode.getApiKey(service).isNotBlank()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "读取高德配置失败，服务=${service.name}，类型=${e.javaClass.simpleName}")
                    false
                }
            }.toSet()
            if (repository.isActive()) _state.value = _state.value.copy(configuredGaodeServices = configured)
            Log.d(TAG, "已读取高德服务配置状态")
        }
    }

    fun change(transform: (LocalFieldDraft) -> LocalFieldDraft) {
        val current = _state.value
        val draft = current.draft ?: return
        if (current.busy) return
        _state.value = current.copy(draft = transform(draft), error = current.error.takeIf { current.conflict != null || current.unavailable })
    }

    fun decideRegion(choice: ExistingRegionChoice) = change {
        Log.d(TAG, "已选择原有本地地区的处理方式：$choice")
        it.copy(existingRegion = choice)
    }

    fun close() {
        if (_state.value.busy) return
        _state.value = _state.value.copy(draft = null, error = null, conflict = null, unavailable = false)
        Log.d(TAG, "退出本机字段编辑")
    }

    fun startOver() {
        val current = _state.value
        val next = current.conflict ?: return
        val editor = current.draft?.editor ?: return
        _state.value = current.copy(fields = next, draft = LocalFieldDraft(next, editor), error = null, conflict = null)
        Log.d(TAG, "使用最新字段重新编辑")
    }

    fun save(onRegionSaved: () -> Unit) {
        val current = _state.value
        val draft = current.draft ?: return
        if (current.busy || current.conflict != null || current.unavailable || !draft.valid) return
        if (!draft.dirty) {
            close()
            return
        }
        val edit = if (draft.editor == LocalEditor.Region) ContactLocalEdit.Region(draft.country, draft.regionToSave, draft.pathToSave)
        else ContactLocalEdit.Species(draft.species)
        readJob?.cancel()
        _state.value = current.copy(busy = true, error = null)
        viewModelScope.launch {
            val result = commit(draft, edit) ?: return@launch
            if (!repository.isActive() || contactId != draft.base.contactId) return@launch
            when (result) {
                is LocalFieldsSaveResult.Saved -> {
                    _state.value = _state.value.copy(fields = result.fields, draft = null, busy = false)
                    if (edit is ContactLocalEdit.Region) onRegionSaved()
                }
                is LocalFieldsSaveResult.Conflict -> _state.value = _state.value.copy(busy = false,
                    fields = result.latest, conflict = result.latest, error = "资料已变化，请核对最新值后重新编辑。")
                LocalFieldsSaveResult.Unavailable -> _state.value = _state.value.copy(busy = false,
                    unavailable = true, error = "联系人已不可用，无法保存。")
            }
        }
    }

    private suspend fun commit(draft: LocalFieldDraft, edit: ContactLocalEdit): LocalFieldsSaveResult? = try {
        repository.save(draft.base, edit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: ContactEditAccountChanged) {
        Log.d(TAG, "联系人编辑保存时账号已切换")
        null
    } catch (e: Exception) {
        Log.e(TAG, "联系人本机字段保存失败", e)
        if (repository.isActive()) _state.value = _state.value.copy(busy = false, error = "保存失败，请重试。")
        null
    }

    private companion object {
        const val TAG = "ContactLocalFieldsViewModelTester"
    }
}
