package top.mcxiafeng.badger.utils

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import android.util.Log
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import top.mcxiafeng.badger.data.account.AccountContext
import java.io.IOException
import java.security.GeneralSecurityException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet

/**
 * 统一加密偏好入口：返回 [TinkEncryptedPrefs]（SharedPreferences 接口的 Tink AEAD 实现），
 * 进程内缓存实例。
 *
 * 背景：security-crypto 的 EncryptedSharedPreferences 已被 Google 弃用（1.1.0 全部 API
 * deprecated，无后续发布），且每次创建要走 MasterKey 构建 + Tink keyset 解密（Keystore
 * binder，实测单次约 300ms）。本项目红线记录过设置页在主线程连开两次吃掉转场动画的案例
 * （ColorOS 两次 UISlowBinder ~310ms，Choreographer 跳 87 帧）。
 *
 * 现方案按 Google 当前推荐直接使用 Tink：AndroidKeysetManager 在 AndroidKeyStore 里保护
 * 主密钥，每个值用 AES256_GCM AEAD 加密后 Base64 存储，无 EncryptedSharedPreferences 的
 * 逐 key 双层封装开销，keyset 解密只在首次创建时发生一次。
 *
 * 密文损坏（备份恢复/换机后 Keystore 主密钥不匹配）时：清空该存储自己的密文后用现有
 * 主密钥重建 keyset 绑定。已存数据丢失、需要重新登录或重新配置，但主密钥本身不受影响，
 * 其他加密偏好仍可解密。重建仍失败说明 Keystore 本身不可用，异常原样抛出，绝不降级明文。
 */
object EncryptedPrefs {
    private const val TAG = "EncryptedPrefsTester"

    /** Tink keyset 元数据文件（内容为 Keystore 包裹的密钥集，非敏感，可不加密）。 */
    internal const val KEYSET_PREFS_NAME = "tink_keysets"
    internal const val KEYSET_KEY_ALIAS_PREFIX = "badger_aead_keyset_"
    internal const val MASTER_KEY_ALIAS_PREFIX = "badger_aead_master_"

    /** 键为账号作用域映射后的物理文件名，切换账号自然落到不同键，不会串号。 */
    private val CACHE = ConcurrentHashMap<String, SharedPreferences>()

    /** AndroidKeyStore 并非完全线程安全（如 issuetracker 176215143），所有创建路径共用一把锁串行。 */
    private val createLock = Any()

    fun open(context: Context, name: String): SharedPreferences {
        val cacheKey = cacheKeyFor(context, name)
        CACHE[cacheKey]?.let { return it }
        synchronized(createLock) {
            CACHE[cacheKey]?.let { return it }
            Log.d(TAG, "加密偏好 $name（物理文件 $cacheKey）首次创建")
            return try {
                create(context, name).also { CACHE[cacheKey] = it }
            } catch (e: GeneralSecurityException) {
                recreate(context, name, cacheKey, e)
            } catch (e: IOException) {
                recreate(context, name, cacheKey, e)
            }
        }
    }

    /** 启动预热：把首次创建的 Keystore 开销挪到后台线程，UI 路径读 Key 时直接命中缓存。 */
    fun warmUp(context: Context, names: Collection<String>) {
        names.forEach { name ->
            try {
                open(context, name)
            } catch (e: Exception) {
                Log.e(TAG, "加密偏好 $name 预热失败（UI 路径会退回首次同步创建）", e)
            }
        }
    }

    private fun cacheKeyFor(context: Context, name: String): String =
        AccountContext.resolvePrefsName(AccountContext.find(context)?.scope, name)

    private fun recreate(context: Context, name: String, cacheKey: String, cause: Exception): SharedPreferences {
        Log.e(TAG, "加密偏好 $name 无法解密（${cause.javaClass.simpleName}），清空密文后重建，已存数据丢失", cause)
        // 清空前必须先逐出缓存实例；框架层 SharedPreferences 也按物理文件缓存实例，
        // 只删文件不清内存中的旧密文，重试时仍会读到损坏的 keyset，必须通过实例本身清空。
        val cleared = context.getSharedPreferences(name, Context.MODE_PRIVATE)
            .edit().clear().commit()
        if (!cleared) Log.e(TAG, "加密偏好 $name 密文清盘失败，重建大概率仍会失败")
        // keyset 存在独立文件（tink_keysets），损坏时只清存储文件修不好 keyset；
        // 一并清除对应别名（连同 Keystore 主密钥），让重建走全新生成。
        try {
            val keyStore = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            keyStore.deleteEntry(MASTER_KEY_ALIAS_PREFIX + name)
            context.getSharedPreferences(KEYSET_PREFS_NAME, Context.MODE_PRIVATE)
                .edit().remove(KEYSET_KEY_ALIAS_PREFIX + name).commit()
        } catch (e: Exception) {
            Log.e(TAG, "加密偏好 $name 的 keyset 清除失败，重建可能继续报错", e)
        }
        CACHE.remove(cacheKey)
        return create(context, name).also { CACHE[cacheKey] = it }
    }

    private fun create(context: Context, name: String): SharedPreferences {
        return TinkEncryptedPrefs(context, name)
    }
}

/**
 * SharedPreferences 接口的 Tink AEAD 实现。
 *
 * 存储格式：明文 key（key 本身非敏感，只加密 value）→ Base64(AEAD(value))，
 * 落在普通 XML 偏好文件中；AEAD 主密钥由 AndroidKeysetManager 保存在 AndroidKeyStore。
 * 全量内容缓存在内存 map，读操作零解密开销；写操作同步加密落盘（SharedPreferences
 * 语义是读自己的写，commit/apply 后立刻可读）。
 */
private class TinkEncryptedPrefs(context: Context, private val name: String) : SharedPreferences {

    companion object {
        private const val TAG = "EncryptedPrefsTester"

        /** Editor.clear() 哨兵键：LinkedHashMap 迭代顺序不保证，显式置位先于条目处理。 */
        private const val CLEAR_SENTINEL = "\u0000__clear__"

        /** 旧 security-crypto EncryptedSharedPreferences 的 keyset 标记键前缀，检测用。 */
        private const val LEGACY_ESP_KEYSET_PREFIX = "__androidx_security_crypto_encrypted_prefs_"

        /** Tink AEAD 注册全局一次；AeadConfig.register() 幂等。 */
        @Volatile
        private var aeadConfigRegistered = false
    }

    private val appContext = context.applicationContext
    private val keysetAlias = EncryptedPrefs.KEYSET_KEY_ALIAS_PREFIX + name
    private val masterKeyUri = "android-keystore://" + EncryptedPrefs.MASTER_KEY_ALIAS_PREFIX + name

    /** 解密后的全量内容。写路径串行（synchronized(lock)），读路径并发。 */
    private val values = ConcurrentHashMap<String, String>()
    private val listeners = CopyOnWriteArraySet<SharedPreferences.OnSharedPreferenceChangeListener>()
    private val writeLock = Any()

    /** AEAD 原语懒加载：首次加解密时才做 Keystore binder，通常已被启动预热完成。 */
    private val aead: Aead by lazy {
        if (!aeadConfigRegistered) {
            synchronized(TinkEncryptedPrefs::class.java) {
                if (!aeadConfigRegistered) {
                    AeadConfig.register()
                    aeadConfigRegistered = true
                }
            }
        }
        val keysetHandle = AndroidKeysetManager.Builder()
            .withSharedPref(appContext, keysetAlias, EncryptedPrefs.KEYSET_PREFS_NAME)
            .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
            .withMasterKeyUri(masterKeyUri)
            .build()
            .keysetHandle
        keysetHandle.getPrimitive(Aead::class.java)
    }

    init {
        val storage = appContext.getSharedPreferences(name, Context.MODE_PRIVATE)
        val entries = storage.all
        // 旧 security-crypto EncryptedSharedPreferences 文件含双 keyset 标记条目，且其密文
        // （标准 Base64 + Tink SIV/GCM 双层封装）与 Tink AEAD 单层格式不兼容，无法逐条迁移。
        // 检测到标记即一次性清盘切换（语义等同密文损坏重建：会话/配置需重新录入），
        // 之后 Tink 格式可正常增量读取，不再走此路径。
        val isLegacyEsp = entries.keys.any { it.startsWith(LEGACY_ESP_KEYSET_PREFIX) }
        if (isLegacyEsp) {
            Log.w(TAG, "加密偏好 $name 检测到旧 EncryptedSharedPreferences 密文，一次性清盘迁移到 Tink 格式，已存数据丢失")
            storage.edit().clear().commit()
            values.clear()
        } else {
            // 启动时一次性解密全量到内存；单条损坏只丢弃该条，不拖垮整个存储。
            entries.forEach { (key, raw) ->
                val ciphertext = raw as? String ?: return@forEach
                try {
                    val plain = aead.decrypt(Base64.decode(ciphertext, Base64.URL_SAFE), key.toByteArray(Charsets.UTF_8))
                    values[key] = String(plain, Charsets.UTF_8)
                } catch (e: Exception) {
                    Log.e(TAG, "加密偏好 $name 的 $key 解密失败，丢弃该条（需重新配置）", e)
                }
            }
        }
        Log.d(TAG, "TinkEncryptedPrefs $name 就绪，已加载 ${values.size} 条")
    }

    private fun encryptValue(key: String, value: String): String =
        Base64.encodeToString(aead.encrypt(value.toByteArray(Charsets.UTF_8), key.toByteArray(Charsets.UTF_8)), Base64.URL_SAFE)

    private fun storage(): SharedPreferences = appContext.getSharedPreferences(name, Context.MODE_PRIVATE)

    private class EditorImpl(private val prefs: TinkEncryptedPrefs) : SharedPreferences.Editor {
        private val updates = LinkedHashMap<String, String?>()
        private var clearRequested = false

        override fun putString(key: String, value: String?): SharedPreferences.Editor = apply { updates[key] = value }
        override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor = apply {
            // 本项目消费方未使用 StringSet；以 NUL 连接占位保持接口完整
            updates[key] = values?.joinToString("\u0000")
        }
        override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply { updates[key] = value.toString() }
        override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply { updates[key] = value.toString() }
        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply { updates[key] = value.toString() }
        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply { updates[key] = value.toString() }
        override fun remove(key: String): SharedPreferences.Editor = apply { updates[key] = null }
        override fun clear(): SharedPreferences.Editor = apply { clearRequested = true; updates.clear() }

        override fun commit(): Boolean = prefs.applyUpdates(updates, clearRequested, synchronously = true)
        override fun apply() {
            prefs.applyUpdates(updates, clearRequested, synchronously = false)
        }
    }

    /**
     * 应用一批写操作。value 编码约定：Long/Int/Float/Boolean 以 toString 存储并用
     * 类型化 getter 解析；String 原样；null 表示删除；clear 先于条目处理。
     */
    private fun applyUpdates(
        updates: LinkedHashMap<String, String?>, clearFirst: Boolean, synchronously: Boolean,
    ): Boolean {
        val storage = storage()
        val editor = storage.edit()
        synchronized(writeLock) {
            if (clearFirst) {
                values.clear()
                editor.clear()
            }
            for ((key, encoded) in updates) {
                if (encoded == null) {
                    values.remove(key)
                    editor.remove(key)
                } else {
                    val ciphertext = encryptValue(key, encoded)
                    values[key] = encoded
                    editor.putString(key, ciphertext)
                }
            }
        }
        return if (synchronously) editor.commit() else { editor.apply(); true }
    }

    override fun getAll(): MutableMap<String, *> = HashMap(values)

    override fun getString(key: String, defValue: String?): String? = values[key] ?: defValue

    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? {
        val joined = values[key] ?: return defValues
        return joined.split("\u0000").toMutableSet()
    }

    override fun getInt(key: String, defValue: Int): Int = values[key]?.toIntOrNull() ?: defValue
    override fun getLong(key: String, defValue: Long): Long = values[key]?.toLongOrNull() ?: defValue
    override fun getFloat(key: String, defValue: Float): Float = values[key]?.toFloatOrNull() ?: defValue
    override fun getBoolean(key: String, defValue: Boolean): Boolean = values[key]?.toBooleanStrictOrNull() ?: defValue

    override fun contains(key: String): Boolean = values.containsKey(key)

    override fun edit(): SharedPreferences.Editor = EditorImpl(this)

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        listeners.add(listener)
    }

    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        listeners.remove(listener)
    }
}
