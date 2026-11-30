package top.mcxiafeng.badger

import android.content.Intent
import android.graphics.Color
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.lifecycleScope
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import top.mcxiafeng.badger.data.account.AccountContext
import top.mcxiafeng.badger.data.account.AccountScope
import top.mcxiafeng.badger.data.account.AccountStore

@EntryPoint
@InstallIn(SingletonComponent::class)
interface AccountActivityEntryPoint {
    fun accountStore(): AccountStore
}

/**
 * NFC 前台分发标签的进程内中转：MainActivity.onNewIntent 写入，
 * "我的名片"页订阅消费转交 HceViewModel 处理。
 * 用 StateFlow 而非一次性槽位：App 已在前台时 onNewIntent 直达、不触发 resume，
 * 订阅式消费才能覆盖该主路径；贴靠方向随机，重复贴靠以最新一次为准。
 */
object NfcIntentBus {
    private val _tag = MutableStateFlow<Tag?>(null)
    val tag: StateFlow<Tag?> = _tag.asStateFlow()

    fun post(tag: Tag) {
        _tag.value = tag
    }
}

/** Each Activity instance and its complete ViewModelStore belong to one fixed account space. */
@AndroidEntryPoint(ComponentActivity::class)
class MainActivity : Hilt_MainActivity() {
    private lateinit var activityScope: AccountScope
    private var switchingAccount = false

    override fun onCreate(savedInstanceState: Bundle?) {
        val accounts = EntryPointAccessors.fromApplication(
            applicationContext, AccountActivityEntryPoint::class.java,
        ).accountStore()
        activityScope = accounts.current()
        val canRestore = savedInstanceState?.getString(SAVED_SCOPE_KEY) == activityScope.key
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        super.onCreate(if (canRestore) savedInstanceState else null)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
        Log.d(TAG, "Edge-to-edge content; navigationBarContrast=false; IME resize configured in manifest")
        if (savedInstanceState != null && !canRestore) {
            viewModelStore.clear()
            Log.d(TAG, "Discarded navigation and retained ViewModels from a different account space")
        }
        val scopedContext = AccountContext(this, activityScope)
        setContent {
            key(activityScope.key) {
                CompositionLocalProvider(LocalContext provides scopedContext) {
                    AppTheme { App() }
                }
            }
        }
        observeAccountChanges(accounts)
        Log.d(TAG, "Created account-bound Activity; restored=$canRestore")
    }

    /**
     * NFC 前台分发送来的标签 intent（launchMode=standard，onNewIntent 送达）。
     * 系统只保证填 EXTRA_TAG，action 可能为 null，直接提取 Tag 入总线。
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val tag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(NfcAdapter.EXTRA_TAG, Tag::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra<Tag>(NfcAdapter.EXTRA_TAG)
        }
        if (tag != null) {
            NfcIntentBus.post(tag)
            Log.d(TAG, "NFC 标签 intent 已入总线")
        }
    }

    private fun observeAccountChanges(accounts: AccountStore) {
        lifecycleScope.launch {
            accounts.scopeFlow.collect { scope ->
                if (scope.key != activityScope.key && !switchingAccount) {
                    switchingAccount = true
                    viewModelStore.clear()
                    Log.d(TAG, "Account space changed; cleared old ViewModels and recreating Activity")
                    recreate()
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(SAVED_SCOPE_KEY, activityScope.key)
    }

    companion object {
        private const val TAG = "MainActivityTester"
        private const val SAVED_SCOPE_KEY = "badger_account_scope_key"
    }
}

@Preview
@Composable
fun AppAndroidPreview() {
    AppTheme { App() }
}
