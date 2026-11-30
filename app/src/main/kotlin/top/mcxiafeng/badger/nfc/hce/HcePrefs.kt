package top.mcxiafeng.badger.nfc.hce

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import top.mcxiafeng.badger.data.account.AccountScope
import top.mcxiafeng.badger.utils.EncryptedPrefs
import java.security.MessageDigest
import java.util.UUID

internal object HcePrefs {
    private const val TAG = "HcePrefsTester"
    const val ENCRYPTED_PREFS_NAME = "hce_card_emulation"
    private const val KEY_ENABLED = "hce_enabled"
    private const val KEY_PROFILE = "hce_profile_v2"
    private const val KEY_ACCEPTING = "hce_accepting_v1"
    private const val KEY_JOURNAL = "hce_journal_v1"
    private const val MAX_PENDING = 16

    data class Pending(val id: String, val profile: BadgerExchangePayload, val source: String, val peerId: UUID? = null)
    data class Outgoing(val id: UUID, val profileBytes: ByteArray, val peerId: UUID?)
    enum class Acceptance { ACCEPTED, DUPLICATE, CONFLICT, UNAVAILABLE }

    private data class Journal(
        val pending: List<Pending> = emptyList(),
        val receipts: Map<String, String> = emptyMap(),
        val outgoing: Outgoing? = null,
    )

    // SharedPreferences can expose a failed commit in memory. Publish only confirmed journals.
    private val committed = mutableMapOf<String, Journal>()
    private val _revision = MutableStateFlow(0L)
    val revision = _revision.asStateFlow()

    private data class Settings(val enabled: Boolean, val accepting: Boolean, val profile: BadgerExchangePayload?)
    private val committedSettings = mutableMapOf<String, Settings>()

    @Synchronized
    fun isEnabled(context: Context, scope: AccountScope): Boolean = settings(context, scope)?.enabled == true

    @Synchronized
    fun isAccepting(context: Context, scope: AccountScope): Boolean = settings(context, scope)?.accepting == true

    @Synchronized
    fun loadProfile(context: Context, scope: AccountScope): BadgerExchangePayload? = settings(context, scope)?.profile

    @Synchronized
    fun setEnabled(context: Context, scope: AccountScope, enabled: Boolean, profile: BadgerExchangePayload?): Boolean =
        writeSettings(context, scope) { it.copy(enabled = enabled, profile = profile.takeIf { enabled }) }

    @Synchronized
    fun setAccepting(context: Context, scope: AccountScope, accepting: Boolean): Boolean =
        writeSettings(context, scope) { it.copy(accepting = accepting) }

    @Synchronized
    fun saveProfile(context: Context, scope: AccountScope, profile: BadgerExchangePayload): Boolean =
        writeSettings(context, scope) { if (it.enabled) it.copy(profile = profile) else it }

    private fun settings(context: Context, scope: AccountScope): Settings? = try {
        committedSettings.getOrPut(scope.key) {
            val store = prefs(context)
            Settings(store.getBoolean(key(scope, KEY_ENABLED), false), store.getBoolean(key(scope, KEY_ACCEPTING), true),
                store.getString(key(scope, KEY_PROFILE), null)?.let { profileFromJson(JSONObject(it)) })
        }
    } catch (e: Exception) {
        Log.e(TAG, "读取已提交的 NFC 设置失败", e)
        null
    }

    private fun writeSettings(context: Context, scope: AccountScope, transform: (Settings) -> Settings): Boolean {
        val before = settings(context, scope) ?: return false
        val after = transform(before)
        if (before == after) return true
        return try {
            val succeeded = prefs(context).edit()
                .putBoolean(key(scope, KEY_ENABLED), after.enabled)
                .putBoolean(key(scope, KEY_ACCEPTING), after.accepting)
                .putString(key(scope, KEY_PROFILE), after.profile?.let { profileToJson(it).toString() })
                .commit()
            if (succeeded) committedSettings[scope.key] = after
            Log.d(TAG, "NFC 设置提交=$succeeded")
            succeeded
        } catch (e: Exception) {
            Log.e(TAG, "提交 NFC 设置失败", e)
            false
        }
    }

    @Synchronized
    fun receive(context: Context, scope: AccountScope, record: Pending, allowNew: Boolean = true): Acceptance = try {
        val before = journal(context, scope)
        val digest = fingerprint(record.profile)
        val receipt = before.receipts[record.id]
        when {
            receipt != null && receipt != digest -> Acceptance.CONFLICT
            receipt != null -> Acceptance.DUPLICATE
            !allowNew || before.pending.size >= MAX_PENDING -> Acceptance.UNAVAILABLE
            else -> {
                val samePending = before.pending.any { sameProfile(it, record) }
                val after = before.copy(
                    pending = if (samePending) before.pending else before.pending + record,
                    receipts = before.receipts + (record.id to digest),
                )
                if (persist(context, scope, after)) Acceptance.ACCEPTED else Acceptance.UNAVAILABLE
            }
        }
    } catch (e: Exception) {
        Log.e(TAG, "提交待确认名片失败", e)
        Acceptance.UNAVAILABLE
    }

    private fun sameProfile(first: Pending, second: Pending): Boolean {
        if (first.profile != second.profile) return false
        return if (first.peerId != null || second.peerId != null) first.peerId == second.peerId
        else first.profile.url != null
    }

    @Synchronized
    fun pending(context: Context, scope: AccountScope): Pending? = try {
        journal(context, scope).pending.firstOrNull()
    } catch (e: Exception) {
        Log.e(TAG, "恢复待确认名片失败", e)
        null
    }

    @Synchronized
    fun clearPending(context: Context, scope: AccountScope, id: String): Boolean = update(context, scope) { before ->
        before.copy(pending = before.pending.filterNot { it.id == id })
    }

    @Synchronized
    fun outgoing(context: Context, scope: AccountScope): Outgoing? = try {
        journal(context, scope).outgoing
    } catch (e: Exception) {
        Log.e(TAG, "恢复未确认发送失败", e)
        null
    }

    @Synchronized
    fun saveOutgoing(context: Context, scope: AccountScope, record: Outgoing): Boolean = update(context, scope) { before ->
        if (before.outgoing != null && before.outgoing.id != record.id) before else before.copy(outgoing = record)
    } && journal(context, scope).outgoing?.id == record.id

    @Synchronized
    fun clearOutgoing(context: Context, scope: AccountScope, id: UUID): Boolean = update(context, scope) { before ->
        if (before.outgoing?.id == id) before.copy(outgoing = null) else before
    }

    private fun update(context: Context, scope: AccountScope, transform: (Journal) -> Journal): Boolean = try {
        val before = journal(context, scope)
        val after = transform(before)
        after == before || persist(context, scope, after)
    } catch (e: Exception) {
        Log.e(TAG, "更新 NFC 记录失败", e)
        false
    }

    private fun journal(context: Context, scope: AccountScope): Journal = committed.getOrPut(scope.key) {
        val raw = prefs(context).getString(key(scope, KEY_JOURNAL), null)
        if (raw == null) Journal() else decodeJournal(JSONObject(raw))
    }

    private fun persist(context: Context, scope: AccountScope, journal: Journal): Boolean {
        val stored = prefs(context).edit().putString(key(scope, KEY_JOURNAL), encodeJournal(journal).toString()).commit()
        if (stored) {
            committed[scope.key] = journal
            _revision.value++
        }
        Log.d(TAG, "NFC 交换记录提交=$stored")
        return stored
    }

    private fun encodeJournal(journal: Journal): JSONObject = JSONObject().apply {
        val pending = JSONArray()
        journal.pending.forEach { item ->
            pending.put(profileToJson(item.profile).put("id", item.id).put("source", item.source)
                .put("peer", item.peerId?.toString()))
        }
        put("pending", pending)
        put("receipts", JSONObject(journal.receipts))
        journal.outgoing?.let {
            put("outgoing", JSONObject().put("id", it.id.toString())
                .put("body", it.profileBytes.decodeToString()).put("peer", it.peerId?.toString()))
        }
    }

    private fun decodeJournal(json: JSONObject): Journal {
        val pending = json.getJSONArray("pending")
        val receipts = json.getJSONObject("receipts")
        val outgoing = json.optJSONObject("outgoing")?.let {
            Outgoing(UUID.fromString(it.getString("id")), it.getString("body").encodeToByteArray(),
                it.optString("peer").takeIf(String::isNotBlank)?.let(UUID::fromString))
        }
        return Journal(
            pending = List(pending.length()) { index ->
                val item = pending.getJSONObject(index)
                Pending(item.getString("id"), profileFromJson(item), item.getString("source"),
                    item.optString("peer").takeIf(String::isNotBlank)?.let(UUID::fromString))
            },
            receipts = receipts.keys().asSequence().associateWith { receipts.getString(it) },
            outgoing = outgoing,
        )
    }

    fun fingerprint(profile: BadgerExchangePayload): String = MessageDigest.getInstance("SHA-256")
        .digest(profileToJson(profile).toString().encodeToByteArray()).joinToString("") { "%02x".format(it) }

    private fun profileToJson(profile: BadgerExchangePayload) = JSONObject().apply {
        put("name", profile.name)
        put("bio", profile.bio.orEmpty())
        put("url", profile.url.orEmpty())
    }

    private fun profileFromJson(json: JSONObject) = BadgerExchangePayload(
        json.optString("name"), json.optString("bio").ifBlank { null }, json.optString("url").ifBlank { null },
    )

    private fun key(scope: AccountScope, name: String): String = "${scope.key}/$name"
    private fun prefs(context: Context): SharedPreferences = EncryptedPrefs.open(context, ENCRYPTED_PREFS_NAME)
}
