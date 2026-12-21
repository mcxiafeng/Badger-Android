package top.mcxiafeng.badger.pages.person.qqmail

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import dagger.hilt.android.AndroidEntryPoint
import top.mcxiafeng.badger.data.QqMailPtlogin
import top.mcxiafeng.badger.data.QqMailWebSession
import javax.inject.Inject

/**
 * QQ 客户端授权回调的无界面中转：TIM 授权后系统 App Link 把 `ssl.ptlogin2.qq.com/jump`（带 clientkey）
 * 路由到这里，解析通过后交出票据立即退出，用户全程无感知。不在此发起登录——拉起 QQ / TIM 由导入页直接完成。
 */
@AndroidEntryPoint(ComponentActivity::class)
class QqMailLoginActivity : Hilt_QqMailLoginActivity() {
    @Inject lateinit var session: QqMailWebSession

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.data
        val jumpUrl = when {
            url?.scheme == "https" && QqMailPtlogin.isHttpsCallback(url) -> url.toString()
            url?.scheme == QqMailPtlogin.CALLBACK_SCHEME -> QqMailPtlogin.parseCallback(url)
            else -> null
        }
        if (jumpUrl == null) {
            Log.w(TAG, "忽略无法解析的 QQ 授权回调")
        } else {
            session.deliver(jumpUrl)
        }
        finish()
    }

    private companion object {
        const val TAG = "QqMailLoginActivityTester"
    }
}
