package top.mcxiafeng.badger.pages.social

import android.app.Activity
import android.app.PendingIntent
import android.content.Intent
import android.nfc.NfcAdapter
import android.os.Build
import android.util.Log
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

private const val TAG = "HceForegroundDispatchTester"

/**
 * HCE 前台分发（ForegroundDispatch）管理器
 *
 * 卡模拟开启且"我的名片"页可见时启用：本机 NFC 轮询侧赢得角色竞争、把对方手机当
 * 普通标签读到时，系统标签分发不再弹浏览器/选择框，而是优先送进本 Activity，
 * 由 [SocialScreen] 转交 HceViewModel 走接收链路（私有 AID 互换 → NDEF URL 回落）。
 *
 * 与 ReaderMode 的关系（物理互斥，同持会冲突）：
 * - 进入接收模式（startReceive）前必须先 [disable]
 * - 退出接收模式、ReaderMode 延迟禁用完成后重新 [enable]
 *
 * Android 12+ 必须 FLAG_MUTABLE：系统需要向 PendingIntent 填入 Tag extras，
 * immutable 会拿到 null Tag（项目旧红线"ForegroundDispatch 清空 Tag"实为误伤，
 * 真实根因是 immutable PendingIntent，见 AGENTS.md NFC 小节）。
 */
object HceForegroundDispatch {

    fun enable(activity: Activity) {
        val adapter = NfcAdapter.getDefaultAdapter(activity) ?: return
        if (!adapter.isEnabled) {
            Log.d(TAG, "NFC 未开启，跳过前台分发")
            return
        }
        val intent = Intent(activity, activity.javaClass).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_MUTABLE
        } else {
            0
        }
        val pendingIntent = PendingIntent.getActivity(
            activity, 0, intent, flags or PendingIntent.FLAG_UPDATE_CURRENT
        )
        try {
            adapter.enableForegroundDispatch(activity, pendingIntent, null, null)
            Log.d(TAG, "HCE 前台分发已启用（卡模拟保持）")
        } catch (e: Exception) {
            Log.e(TAG, "启用前台分发失败", e)
        }
    }

    fun disable(activity: Activity) {
        val adapter = NfcAdapter.getDefaultAdapter(activity) ?: return
        try {
            adapter.disableForegroundDispatch(activity)
            Log.d(TAG, "HCE 前台分发已禁用")
        } catch (e: Exception) {
            Log.e(TAG, "禁用前台分发失败", e)
        }
    }
}

/** 记忆化 [HceActivityHandler]：绑定当前 Activity，供 ViewModel 间接操作 NFC（不传 Activity 给 VM） */
@androidx.compose.runtime.Composable
fun rememberHceHandler(): HceActivityHandler {
    val activity = LocalContext.current as? Activity
    return remember(activity) {
        object : HceActivityHandler {
            override fun enableReaderMode(onTagDiscovered: (android.nfc.Tag) -> Unit) {
                val act = activity ?: run {
                    Log.w(TAG, "enableReaderMode: activity is null")
                    return
                }
                try {
                    val flags = NfcAdapter.FLAG_READER_NFC_A or
                            NfcAdapter.FLAG_READER_NFC_F or
                            NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS
                    NfcAdapter.getDefaultAdapter(act)?.enableReaderMode(act, { tag ->
                        Log.d(TAG, "ReaderMode 发现标签: ${tag.techList.toList()}")
                        onTagDiscovered(tag)
                    }, flags, null)
                } catch (e: Exception) {
                    Log.e(TAG, "启用 ReaderMode 失败", e)
                }
            }

            override fun disableReaderMode() {
                val act = activity ?: return
                try {
                    NfcAdapter.getDefaultAdapter(act)?.disableReaderMode(act)
                } catch (e: Exception) {
                    Log.e(TAG, "禁用 ReaderMode 失败", e)
                }
            }

            override fun enableForegroundDispatch() {
                val act = activity ?: run {
                    Log.w(TAG, "enableForegroundDispatch: activity is null")
                    return
                }
                HceForegroundDispatch.enable(act)
            }

            override fun disableForegroundDispatch() {
                val act = activity ?: return
                HceForegroundDispatch.disable(act)
            }
        }
    }
}
