package top.mcxiafeng.badger.utils

import android.content.Context
import android.content.Intent
import android.content.pm.verify.domain.DomainVerificationManager
import android.content.pm.verify.domain.DomainVerificationUserState
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log

/**
 * QQ 一键授权的 App Link 检查：`ssl.ptlogin2.qq.com` 是否已允许本应用打开。
 * 卸载重装或系统重置会清除手动批准，授权回跳会落回浏览器；检测到未批准时引导用户去系统设置。
 */
object QqAuthAppLink {
    private const val TAG = "QqAuthAppLinkTester"
    /** ptlogin 授权回跳域；与 Manifest 中 autoVerify 的 intent-filter 保持一致。 */
    private const val AUTH_HOST = "ssl.ptlogin2.qq.com"

    /**
     * 该域是否可直达本应用。Android 12 以下系统不强制 App Link（无法程序化查询），默认放行不打扰；
     * 12+ 读取用户选择状态：用户在系统设置里选择本应用，或系统验证通过，均视为可用。
     */
    fun isApproved(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return try {
            val manager = context.getSystemService(DomainVerificationManager::class.java) ?: return true
            val state = manager.getDomainVerificationUserState(context.packageName) ?: return false
            val hostState = state.hostToStateMap[AUTH_HOST] ?: return false
            hostState == DomainVerificationUserState.DOMAIN_STATE_SELECTED ||
                hostState == DomainVerificationUserState.DOMAIN_STATE_VERIFIED
        } catch (error: Exception) {
            Log.w(TAG, "App Link 状态查询失败，类型=${error.javaClass.simpleName}")
            true
        }
    }

    /**
     * 拉起一键授权：用显式组件直接启动当前用户的 QQ / TIM，绕过系统跨用户选择器。
     * 设备开启应用分身时，隐式 wtloginmqq:// 会让 ColorOS 弹出本体/分身选择器，选中分身后
     * 授权回跳将落在分身用户环境（App Link 批准互不相通）而进浏览器。
     */
    fun openQqLogin(context: Context, url: String): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        val resolved = context.packageManager.queryIntentActivities(intent, 0)
            .firstOrNull { it.activityInfo != null }?.activityInfo ?: run {
            Log.w(TAG, "当前用户没有 QQ / TIM")
            return false
        }
        intent.setClassName(resolved.packageName, resolved.name)
        return try {
            context.startActivity(intent)
            Log.d(TAG, "已拉起 ${resolved.packageName}/${resolved.name} 完成一键授权")
            true
        } catch (error: Exception) {
            Log.e(TAG, "拉起 QQ / TIM 失败，类型=${error.javaClass.simpleName}", error)
            false
        }
    }

    /** 直接跳到本应用的「默认打开」设置页（失败时退回应用详情页）。 */
    fun openSettings(context: Context) {
        val uri = Uri.parse("package:${context.packageName}")
        val direct = Intent(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS)
            .setData(uri)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(uri)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(direct)
            Log.d(TAG, "已打开默认打开设置页")
        } catch (first: Exception) {
            Log.w(TAG, "默认打开设置页不可用，退回应用详情页，类型=${first.javaClass.simpleName}")
            try {
                context.startActivity(fallback)
                Log.d(TAG, "已打开应用详情页")
            } catch (second: Exception) {
                Log.e(TAG, "无法打开设置页，类型=${second.javaClass.simpleName}", second)
            }
        }
    }
}
