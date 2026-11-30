package top.mcxiafeng.badger.nfc.hce

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import org.json.JSONObject
import top.mcxiafeng.badger.utils.EncryptedPrefs

/**
 * HCE 卡模拟功能开关存储
 *
 * 开关状态按账号作用域存入加密偏好（与 short_link_credentials 同一套 Tink AEAD 体系），
 * 首页开关与 HCE 服务共享同一份状态。
 */
object HcePrefs {

    private const val TAG = "HcePrefsTester"

    /** 加密偏好文件名；需加入 BadgerApplication 启动预热清单 */
    const val ENCRYPTED_PREFS_NAME = "hce_card_emulation"

    private const val KEY_ENABLED = "hce_enabled"
    private const val KEY_PROFILE = "hce_profile_v2"
    private const val KEY_PENDING_INCOMING = "hce_pending_incoming_v2"

    data class Profile(val name: String, val bio: String?, val url: String?)

    /** HCE Service 独立于 Activity 生命周期，卡片快照必须持久化。 */
    fun saveProfile(context: Context, profile: Profile?) {
        try {
            val editor = prefs(context).edit()
            if (profile == null) editor.remove(KEY_PROFILE) else {
                val json = JSONObject().apply {
                    put("name", profile.name)
                    put("bio", profile.bio ?: "")
                    put("url", profile.url ?: "")
                }
                editor.putString(KEY_PROFILE, json.toString())
            }
            check(editor.commit()) { "profile commit failed" }
        } catch (e: Exception) {
            Log.e(TAG, "保存 HCE 名片快照失败", e)
        }
    }

    fun loadProfile(context: Context): Profile? {
        return try {
            if (!isEnabled(context)) null else {
                val raw = prefs(context).getString(KEY_PROFILE, null)
                if (raw == null) null else {
                    val json = JSONObject(raw)
                    Profile(json.optString("name"), json.optString("bio").ifBlank { null }, json.optString("url").ifBlank { null })
                        .takeIf { it.name.isNotBlank() || it.url != null }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "恢复 HCE 名片快照失败", e)
            null
        }
    }

    /** 卡端收到读卡方反向写入的名片；先持久化，再通知当前进程 UI。 */
    fun savePendingIncoming(context: Context, payload: BadgerExchangePayload): Boolean {
        return try {
            val json = JSONObject().apply {
                put("name", payload.name); put("bio", payload.bio ?: ""); put("url", payload.url ?: "")
            }
            prefs(context).edit().putString(KEY_PENDING_INCOMING, json.toString()).commit()
        } catch (e: Exception) { Log.e(TAG, "持久化反向名片失败", e); false }
    }

    fun loadPendingIncoming(context: Context): BadgerExchangePayload? {
        return try {
            val raw = prefs(context).getString(KEY_PENDING_INCOMING, null)
            if (raw == null) null else {
                val json = JSONObject(raw)
                BadgerExchangePayload(json.optString("name"), json.optString("bio").ifBlank { null }, json.optString("url").ifBlank { null })
                    .takeIf { it.name.isNotBlank() }
            }
        } catch (e: Exception) { Log.e(TAG, "恢复反向名片失败", e); null }
    }

    fun clearPendingIncoming(context: Context) {
        try { prefs(context).edit().remove(KEY_PENDING_INCOMING).commit() }
        catch (e: Exception) { Log.e(TAG, "清除待处理名片失败", e) }
    }

    fun isEnabled(context: Context): Boolean {
        return try {
            prefs(context).getBoolean(KEY_ENABLED, false)
        } catch (e: Exception) {
            Log.e(TAG, "读取 HCE 开关失败，按关闭处理", e)
            false
        }
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        try {
            val editor = prefs(context).edit().putBoolean(KEY_ENABLED, enabled)
            if (!enabled) editor.remove(KEY_PROFILE)
            check(editor.commit()) { "HCE enabled commit failed" }
            Log.d(TAG, "HCE 开关已写入: $enabled")
        } catch (e: Exception) {
            Log.e(TAG, "写入 HCE 开关失败", e)
        }
    }

    private fun prefs(context: Context): SharedPreferences =
        EncryptedPrefs.open(context, ENCRYPTED_PREFS_NAME)
}
