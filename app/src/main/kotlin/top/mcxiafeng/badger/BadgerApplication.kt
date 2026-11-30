package top.mcxiafeng.badger

import android.app.Application
import android.content.Context
import android.os.Build
import android.util.Log
import coil3.ImageLoader
import coil3.SingletonImageLoader
import com.king.wechat.qrcode.WeChatQRCodeDetector
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.HiltAndroidApp
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.opencv.OpenCV
import top.mcxiafeng.badger.data.account.AccountContext
import top.mcxiafeng.badger.data.account.AccountStore
import top.mcxiafeng.badger.data.repository.GaodeConfig
import top.mcxiafeng.badger.di.DatabaseEntryPoint
import top.mcxiafeng.badger.network.ShortLinkService
import top.mcxiafeng.badger.network.auth.AuthSessionStore
import top.mcxiafeng.badger.nfc.hce.HcePrefs
import top.mcxiafeng.badger.ocr.AiOcrConfig
import top.mcxiafeng.badger.ui.navigation.NavBarConfig
import top.mcxiafeng.badger.utils.EncryptedPrefs

/** Hilt EntryPoint:让 BadgerApplication 拿到启动期一次性副作用 LegacyTagFixup */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface AppStartupEntryPoint {
    fun legacyTagFixup(): LegacyTagFixup
    fun accountStore(): AccountStore
    fun authSessionStore(): AuthSessionStore
}

@HiltAndroidApp(Application::class)
class BadgerApplication : Hilt_BadgerApplication(), SingletonImageLoader.Factory {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        instance = this
        SingletonImageLoader.setSafe { newImageLoader(this@BadgerApplication) }
        Log.d("BadgerApplicationTester", "已注册账号图片加载器工厂")
        NavBarConfig.initialize(this)
        // OpenCV + WeChatQRCodeDetector 后台预热：native 库加载与模型初始化不在主线程付
        // 冷启动开销；扫码页由 ScannerCamera 的分析器就绪门兜底，init 完成前跳帧不识别。
        // 跳过测试环境（Robolectric 无 native 库），避免 IllegalStateException 拖崩单测。
        if (!isRobolectric()) {
            appScope.launch {
                try {
                    OpenCV.initOpenCV()
                    WeChatQRCodeDetector.init(this@BadgerApplication)
                    nativeScannerReady.set(true)
                    Log.d(TAG, "OpenCV + WeChatQRCodeDetector 后台预热完成")
                } catch (e: Throwable) {
                    // 失败时也放行就绪门，由 ScannerViewModel 懒加载兜底重试
                    nativeScannerReady.set(true)
                    Log.w(TAG, "扫码库后台预热失败，将由 ScannerViewModel 懒加载兜底", e)
                }
            }
        } else {
            Log.d(TAG, "检测到 Robolectric 测试环境，跳过 OpenCV.initOpenCV() 和 WeChatQRCodeDetector.init()")
        }

        // 一次性 startup 副作用:补齐 v4→v5 迁移遗留 Tag 的 pinyinInitial 提示。
        // 行政区划数据已改为高德 API 按需拉取,无静态数据集可预加载,故不在启动期拉取。
        appScope.launch {
            try {
                val entry = EntryPointAccessors.fromApplication(
                    this@BadgerApplication, AppStartupEntryPoint::class.java
                )
                entry.legacyTagFixup().runOnce()
            } catch (e: Exception) {
                Log.w(TAG, "后台启动副作用失败(可忽略)", e)
            }
        }

        // 后台预热加密凭据存储：EncryptedSharedPreferences/Tink keyset 首次创建要走
        // Keystore（实测约 300ms），提前在 IO 线程完成，设置页等 UI 路径读 Key 时直接命中
        // 缓存，不再阻塞主线程吃掉转场动画。预热完成后顺手加载登录会话进 sessionFlow，
        // 首个 UI 订阅者（AccountViewModel/SettingsViewModel）直接看到当前值。
        appScope.launch {
            try {
                val entry = EntryPointAccessors.fromApplication(
                    this@BadgerApplication, AppStartupEntryPoint::class.java
                )
                val scoped = AccountContext(this@BadgerApplication, entry.accountStore().current())
                EncryptedPrefs.warmUp(scoped, WARM_UP_ENCRYPTED_PREFS)
                entry.authSessionStore().warmUp()
                Log.d(TAG, "加密凭据存储预热完成：${WARM_UP_ENCRYPTED_PREFS.size} 个文件，会话已加载")
            } catch (e: Exception) {
                Log.w(TAG, "加密凭据存储预热失败（UI 路径会退回首次同步创建）", e)
            }
        }
    }

    override fun newImageLoader(context: Context): ImageLoader {
        return EntryPointAccessors.fromApplication(
            this, DatabaseEntryPoint::class.java
        ).imageLoader()
    }

    private fun isRobolectric(): Boolean {
        return "robolectric" in Build.FINGERPRINT.lowercase()
    }

    companion object {
        private const val TAG = "Tester"

        /**
         * 扫码分析器就绪门：OpenCV/WeChatQRCodeDetector 已预热（或已失败转懒加载兜底）。
         * CameraX 分析器在独立线程池轮询此标志，false 时直接关帧，避免调用未初始化的 native 检测器。
         */
        val nativeScannerReady = java.util.concurrent.atomic.AtomicBoolean(false)

        /**
         * 启动预热清单：全部加密凭据存储，UI 与后台路径都会读到的四个文件。
         * 顺序敏感：第一个必须是登录会话——App() 首帧创建 AccountViewModel 即同步构造
         * AuthSessionStore，若预热线程还在创建前面的文件，主线程会在 EncryptedPrefs.createLock
         * 上排队，再付一次 ~300ms 的 Keystore 开销。
         */
        private val WARM_UP_ENCRYPTED_PREFS = listOf(
            AuthSessionStore.PREFS_NAME,
            AiOcrConfig.ENCRYPTED_PREFS_NAME,
            ShortLinkService.ENCRYPTED_PREFS_NAME,
            GaodeConfig.ENCRYPTED_PREFS_NAME,
            HcePrefs.ENCRYPTED_PREFS_NAME,
        )

        @Volatile
        private var instance: BadgerApplication? = null

        fun getInstance(): BadgerApplication = instance
            ?: throw IllegalStateException("BadgerApplication.getInstance() called before onCreate()")
    }
}
