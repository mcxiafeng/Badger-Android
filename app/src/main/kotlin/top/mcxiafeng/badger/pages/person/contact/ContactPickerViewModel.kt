package top.mcxiafeng.badger.pages.person.contact

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.repository.ContactRepository
import javax.inject.Inject

/**
 * 联系人选择弹窗的搜索 ViewModel。
 *
 * 替代原先 Composable 直访 [ContactRepository] 的架构红线违规：
 * 名片夹选人（ContactSelectDialog）与联系人详情选人（ContactDetailPickerDialog）
 * 经本 VM 观察搜索结果，空查询返回全部联系人（与旧行为一致）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ContactPickerViewModel @Inject constructor(
    private val contactRepository: ContactRepository,
) : ViewModel() {
    private val _query = MutableStateFlow("")
    val query = _query.asStateFlow()

    val contacts: StateFlow<List<Contact>> = _query
        .flatMapLatest { contactRepository.searchContacts(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    fun updateQuery(value: String) {
        _query.value = value
    }

    private companion object {
        /** 订阅停止后保留缓存的时长（毫秒），与 PersonViewModel 约定一致 */
        private const val STOP_TIMEOUT_MS = 5_000L
    }
}
