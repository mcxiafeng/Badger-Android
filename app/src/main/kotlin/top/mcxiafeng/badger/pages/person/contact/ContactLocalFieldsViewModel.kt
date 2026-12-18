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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import top.mcxiafeng.badger.data.repository.ContactEditAccountChanged
import top.mcxiafeng.badger.data.repository.ContactLocalEdit
import top.mcxiafeng.badger.data.repository.ContactLocalFields
import top.mcxiafeng.badger.data.repository.ContactLocalFieldsRepository
import top.mcxiafeng.badger.data.repository.RegionCatalogState
import top.mcxiafeng.badger.data.repository.RegionCatalogStore
import top.mcxiafeng.badger.data.repository.LocalFieldsSaveResult
import top.mcxiafeng.badger.data.repository.LocalRegionPart
import top.mcxiafeng.badger.data.repository.LocalRegionEdit
import javax.inject.Inject

internal enum class RegionPart(val label: String) { Country("国家或地区"), Region("省 / 市 / 州") }

private const val INVALID_VALUE_REASON = "此项不能为空，请填写或选择"
private const val ACCOUNT_SWITCHED_NOTICE = "账号已切换，本次未保存"

@Immutable
internal data class ContactLocalFieldsState(
    val fields: ContactLocalFields? = null,
    val draft: LocalFieldDraft? = null,
    val busy: Boolean = false,
    val error: String? = null,
    val conflict: ContactLocalFields? = null,
    val unavailable: Boolean = false,
    val reading: Boolean = true,
    /** 高德区划在本机的保存情况；尚未读取时为 null。 */
    val catalog: RegionCatalogState? = null,
    val notice: String? = null,
) {
    fun summaryStatus(): String? = when {
        fields != null -> null
        reading -> "读取中"
        else -> error ?: "暂时无法读取"
    }

    /** 地区格显示的文字：最具体的一级（选到区就显示区名，只填了国家就显示国家名）。资料尚未读取时为 null。 */
    fun regionDisplay(): String? {
        val saved = fields ?: return null
        val countries = saved.country.rows.map { it.value.value.trim() }.filter(String::isNotEmpty)
        val regions = saved.region.rows.map { it.value.value.trim() }.filter(String::isNotEmpty)
        return regions.lastOrNull() ?: countries.lastOrNull()
    }
}

/** 国家与地区的编辑草稿；未改动的条目保持库里的原值。 */
@Immutable
internal data class LocalFieldDraft(
    val base: ContactLocalFields,
    val country: LocalRegionEdit = LocalRegionEdit(),
    val region: LocalRegionEdit = LocalRegionEdit(),
    val path: List<String> = emptyList(),
) {
    val dirty: Boolean get() = country != LocalRegionEdit() || region != LocalRegionEdit() || path.isNotEmpty()

    val countryChangedWithExistingRegion: Boolean
        get() = country != LocalRegionEdit() && base.region.rows.any { it.value.value.isNotBlank() } &&
            region == LocalRegionEdit()

    // Keep the user's visible input even when it equals the original and produces no write.
    fun regionInput(id: Long?): String? = text(RegionPart.Region, id)

    fun isCleared(part: RegionPart, id: Long): Boolean = change(part).rows.let { id in it && it[id] == null }

    fun undoClear(part: RegionPart, id: Long): LocalFieldDraft {
        val original = baseline(part).rows.firstOrNull { it.value.id == id }?.value?.value
        return update(part, id, original)
    }

    /** 保存不可用的原因，就地反馈；null 表示可保存。 */
    val validationReason: String? get() = when {
        (country.rows.values + region.rows.values).any { it?.isBlank() == true } -> INVALID_VALUE_REASON
        else -> null
    }

    val valid: Boolean get() = validationReason == null

    fun baseline(part: RegionPart): LocalRegionPart = if (part == RegionPart.Country) base.country else base.region
    fun change(part: RegionPart): LocalRegionEdit = if (part == RegionPart.Country) country else region

    fun text(part: RegionPart, id: Long?): String? {
        val edit = change(part)
        if (edit.clearAll) return null
        if (id in edit.rows) return edit.rows[id]
        return baseline(part).rows.firstOrNull { it.value.id == id }?.value?.value
    }

    val lookupCountry: String?
        get() {
            if (country.clearAll || region.clearAll || base.region.rows.size > 1 || base.country.rows.size > 1) return null
            val target = base.region.rows.singleOrNull()
            if (target?.editable == false || (target == null && base.region.insertDefinition == null)) return null
            val countryRows = base.country.rows.mapNotNull { row ->
                if (row.value.id in country.rows) country.rows[row.value.id] else row.value.value
            }
            val addedCountry = country.rows[null]
            return (countryRows + listOfNotNull(addedCountry)).mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }.distinct().singleOrNull()
        }

    fun update(part: RegionPart, id: Long?, value: String?, selectedPath: List<String> = emptyList()): LocalFieldDraft {
        val oldValue = baseline(part).rows.firstOrNull { it.value.id == id }?.value?.value
        val changes = change(part).rows
        val updated = LocalRegionEdit(if (oldValue == value) changes - id else changes + (id to value))
        if (part == RegionPart.Country) return changeCountry(updated)
        return copy(
            region = updated,
            path = selectedPath.takeUnless { country == LocalRegionEdit() &&
                updated == LocalRegionEdit() && it == base.verifiedPath }.orEmpty(),
        )
    }

    fun clearAll(part: RegionPart): LocalFieldDraft = if (part == RegionPart.Country) {
        changeCountry(LocalRegionEdit(clearAll = true))
    } else copy(region = LocalRegionEdit(clearAll = true), path = emptyList())

    fun undo(part: RegionPart): LocalFieldDraft = if (part == RegionPart.Country) {
        changeCountry(LocalRegionEdit())
    } else copy(region = LocalRegionEdit(), path = emptyList())

    private fun changeCountry(edit: LocalRegionEdit): LocalFieldDraft {
        if (edit == country) return this
        return copy(country = edit, path = emptyList())
    }
}

@HiltViewModel
internal class ContactLocalFieldsViewModel @Inject constructor(
    private val repository: ContactLocalFieldsRepository,
    private val catalog: RegionCatalogStore,
) : ViewModel() {
    private val _state = MutableStateFlow(ContactLocalFieldsState())
    val state = _state.asStateFlow()
    private var readJob: Job? = null
    private var contactId: Long? = null

    init {
        viewModelScope.launch {
            catalog.state.collect { latest -> _state.update { it.copy(catalog = latest) } }
        }
    }

    /** [openEditor] 为 true 时，读取完成后直接进入编辑页（点击地区格时资料可能尚未读取）。 */
    fun load(id: Long, openEditor: Boolean = false) {
        if (_state.value.busy && _state.value.draft != null) return
        readJob?.cancel()
        // catalog 是全局的高德 Key 与区划状态，切换联系人重置时要保留：
        // 它只靠 init 里的 collect 赋值，而 StateFlow 值不变不会重新发射，清掉后入口会一直不出现。
        if (contactId != id) _state.value = ContactLocalFieldsState(catalog = _state.value.catalog)
        contactId = id
        readJob = viewModelScope.launch {
            try {
                val fields = repository.read(id)
                if (!repository.isActive()) return@launch
                val current = _state.value
                val readError = if (fields == null) "联系人已不可用" else null
                _state.value = current.copy(fields = fields, reading = false, unavailable = fields == null,
                    error = if (current.draft == null) readError else current.error,
                    draft = current.draft ?: fields?.takeIf { openEditor }?.let(::LocalFieldDraft))
                Log.d(TAG, "已读取联系人的国家与地区，联系人可用=${fields != null}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "读取联系人的国家与地区失败", e)
                if (repository.isActive() && _state.value.draft == null) {
                    _state.value = _state.value.copy(reading = false, error = "读取失败，请重试")
                }
            }
        }
    }

    /** 打开国家与地区的编辑页；草稿基于当前已保存的值。 */
    fun open(id: Long) {
        val current = _state.value
        val base = current.fields?.takeIf { it.contactId == id }
        if (base == null) load(id, openEditor = true)
        else _state.value = current.copy(draft = LocalFieldDraft(base), error = null, conflict = null, unavailable = false)
        _state.value = _state.value.copy(notice = null)
        // 本机还没有国内区划（或已经过期）时，在后台向高德获取，打开选择页时就可以直接用。
        viewModelScope.launch { catalog.ensureDomestic() }
        Log.d(TAG, "打开国家与地区编辑")
    }

    fun change(transform: (LocalFieldDraft) -> LocalFieldDraft) {
        val current = _state.value
        val draft = current.draft ?: return
        if (current.busy) return
        _state.value = current.copy(draft = transform(draft), error = current.error.takeIf { current.conflict != null || current.unavailable })
    }

    fun close() {
        // busy 期间返回出口仍可用；保存结果只更新状态，不再写回已关闭的草稿。
        _state.value = _state.value.copy(draft = null, error = null, conflict = null, unavailable = false)
        Log.d(TAG, "退出国家与地区编辑")
    }

    fun consumeNotice() {
        _state.value = _state.value.copy(notice = null)
    }

    fun startOver() {
        val current = _state.value
        val next = current.conflict ?: return
        if (current.draft == null) return
        _state.value = current.copy(fields = next, draft = LocalFieldDraft(next), error = null, conflict = null)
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
        submit(draft, ContactLocalEdit(draft.country, draft.region, draft.path), onRegionSaved)
    }

    private fun submit(draft: LocalFieldDraft, edit: ContactLocalEdit, onRegionSaved: (() -> Unit)?) {
        val current = _state.value
        if (current.busy) return
        if (current.unavailable || current.conflict != null) return
        readJob?.cancel()
        _state.value = current.copy(busy = true, error = null)
        viewModelScope.launch {
            try {
                val result = commit(draft, edit) ?: return@launch
                if (!repository.isActive() || contactId != draft.base.contactId) {
                    onAccountSwitched()
                    return@launch
                }
                when (result) {
                    is LocalFieldsSaveResult.Saved -> {
                        _state.value = _state.value.copy(fields = result.fields, draft = null, busy = false,
                            error = null, conflict = null, unavailable = false)
                        onRegionSaved?.invoke()
                    }
                    is LocalFieldsSaveResult.Conflict -> _state.value = _state.value.copy(busy = false,
                        fields = result.latest, draft = draft, conflict = result.latest,
                        error = "资料已变化，请核对最新值后重新编辑。")
                    LocalFieldsSaveResult.Unavailable -> _state.value = _state.value.copy(busy = false,
                        unavailable = true, error = "联系人已不可用，无法保存。")
                }
            } finally {
                if (_state.value.busy) {
                    _state.value = _state.value.copy(busy = false)
                    Log.d(TAG, "国家与地区保存流程结束，已复位 busy")
                }
            }
        }
    }

    private fun onAccountSwitched() {
        _state.value = _state.value.copy(
            draft = null, error = null, conflict = null, unavailable = false, notice = ACCOUNT_SWITCHED_NOTICE,
        )
        Log.d(TAG, "账号已切换，本次未保存")
    }

    private suspend fun commit(draft: LocalFieldDraft, edit: ContactLocalEdit): LocalFieldsSaveResult? = try {
        repository.save(draft.base, edit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: ContactEditAccountChanged) {
        onAccountSwitched()
        null
    } catch (e: Exception) {
        Log.e(TAG, "联系人的国家与地区保存失败", e)
        if (repository.isActive()) _state.value = _state.value.copy(error = "保存失败，请重试。")
        null
    }

    private companion object {
        const val TAG = "ContactLocalFieldsViewModelTester"
    }
}
