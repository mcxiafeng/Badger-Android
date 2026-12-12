package top.mcxiafeng.badger.ocr

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import kotlinx.coroutines.CancellationException
import top.mcxiafeng.badger.ai.AiTagGenerator.AuthorizationTarget
import top.mcxiafeng.badger.ai.AiServiceEndpoint
import top.mcxiafeng.badger.data.account.AccountContext
import top.mcxiafeng.badger.utils.EncryptedPrefs
import java.io.File
import java.util.concurrent.CopyOnWriteArraySet

/**
 * AI OCR 服务配置管理
 *
 * 存储 AI 文字识别服务所需的配置信息：
 * - 功能开关
 * - API Endpoint
 * - API Key
 * - Model 名称
 * - 隐私同意状态
 */
object AiOcrConfig {
    private const val PREFS_NAME = "ai_ocr_config"
    internal const val ENCRYPTED_PREFS_NAME = "ai_ocr_credentials"
    
    private const val KEY_API_ENDPOINT = "api_endpoint"
    private const val KEY_API_PATH = "api_path"
    private const val KEY_API_KEY = "api_key"
    private const val KEY_MODEL = "model"
    private const val KEY_SUPPORTS_VISION = "supports_vision"
    private const val KEY_AUTO_FALLBACK = "auto_fallback"

    // 标签仅共享地址和密钥。旧 tag_privacy_agreed 只覆盖自介，不能授予发送整个标签库的权限。
    private const val KEY_TAG_MODEL = "tag_model"
    private const val KEY_AI_TAG_ENABLED = "ai_tag_enabled"
    private const val TAG = "AiOcrConfigTester"
    private val revocations = CopyOnWriteArraySet<(String) -> Unit>()

    // 默认值（base URL，不含 /chat/completions）
    private const val DEFAULT_BASE_URL = "https://api.openai.com/v1"
    private const val DEFAULT_MODEL = "gpt-4o"
    private const val DEFAULT_API_PATH = "/chat/completions"
    // AI Tag 推荐更适合"JSON 稳定 + 便宜"的模型（OCR 多用 vision 模型）
    private const val DEFAULT_TAG_MODEL = "deepseek-chat"

    private fun getPrefs(context: Context): SharedPreferences {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private fun encryptedPrefs(context: Context): SharedPreferences =
        EncryptedPrefs.open(context, ENCRYPTED_PREFS_NAME)

    /** 从用户输入中提取 base URL（去掉末尾的 /chat/completions） */
    private fun normalizeToBaseUrl(input: String): String {
        if (input.isBlank()) return ""
        return input.trimEnd('/').replace(Regex("/chat/completions$"), "")
    }

    /** 将 base URL + path 解析为完整的端点 */
    fun resolveEndpoint(baseUrl: String, apiPath: String = getApiPathDefault()): String {
        if (baseUrl.isBlank()) return ""
        val trimmed = baseUrl.trimEnd('/')
        val path = apiPath.trim()
        if (path.isBlank()) return trimmed
        val normalizedPath = if (path.startsWith("/")) path else "/$path"
        return if (trimmed.endsWith(normalizedPath)) trimmed
        else trimmed + normalizedPath
    }

    /**
     * API Endpoint（完整地址，含路径）
     *
     * 内部存储 base URL + path，调用时自动拼合。
     */
    fun getApiEndpoint(context: Context): String {
        val baseUrl = getPrefs(context).getString(KEY_API_ENDPOINT, DEFAULT_BASE_URL) ?: DEFAULT_BASE_URL
        val apiPath = getPrefs(context).getString(KEY_API_PATH, DEFAULT_API_PATH) ?: DEFAULT_API_PATH
        return resolveEndpoint(baseUrl, apiPath)
    }

    /**
     * API Base URL（不含 /chat/completions，用于界面显示和编辑）
     */
    fun getApiBaseUrl(context: Context): String {
        return getPrefs(context).getString(KEY_API_ENDPOINT, DEFAULT_BASE_URL) ?: DEFAULT_BASE_URL
    }

    /**
     * 设置 API 地址（自动归一化：去掉末尾 /chat/completions 存储）
     */
    @Synchronized
    fun setApiEndpoint(context: Context, endpoint: String) {
        val baseUrl = normalizeToBaseUrl(endpoint)
        if (resolveEndpoint(baseUrl, getApiPath(context)) != getApiEndpoint(context)) revokeSharedTarget(context)
        getPrefs(context).edit { putString(KEY_API_ENDPOINT, baseUrl) }
    }

    fun getApiPath(context: Context): String {
        return getPrefs(context).getString(KEY_API_PATH, DEFAULT_API_PATH) ?: DEFAULT_API_PATH
    }

    @Synchronized
    fun setApiPath(context: Context, path: String) {
        if (resolveEndpoint(getApiBaseUrl(context), path) != getApiEndpoint(context)) revokeSharedTarget(context)
        getPrefs(context).edit { putString(KEY_API_PATH, path) }
    }

    private fun getApiPathDefault(): String = DEFAULT_API_PATH
    
    /**
     * API Key
     */
    fun getApiKey(context: Context): String {
        return encryptedPrefs(context).getString(KEY_API_KEY, "") ?: ""
    }

    @Synchronized
    fun setApiKey(context: Context, apiKey: String) {
        if (apiKey != getApiKey(context)) revokeSharedTarget(context)
        encryptedPrefs(context).edit { putString(KEY_API_KEY, apiKey) }
    }
    
    /**
     * 模型名称
     */
    fun getModel(context: Context): String {
        return getPrefs(context).getString(KEY_MODEL, DEFAULT_MODEL) ?: DEFAULT_MODEL
    }
    
    @Synchronized
    fun setModel(context: Context, model: String) {
        if (getModel(context) != model) revokeOcr(context)
        getPrefs(context).edit { putString(KEY_MODEL, model) }
    }

    // 旧布尔标志不包含服务和发送范围，不能用于新授权。
    fun isPrivacyAgreed(context: Context): Boolean = isAiOcrEnabled(context)

    @Synchronized
    fun setPrivacyAgreed(context: Context, agreed: Boolean) {
        if (!agreed) revokeOcr(context) else Log.d(TAG, "忽略未绑定识别目标的旧同意")
    }
    
    /**
     * 检查是否已配置好 AI 服务
     */
    fun isConfigured(context: Context): Boolean {
        return getApiEndpoint(context).isNotBlank() && getApiKey(context).isNotBlank()
    }

    /**
     * 当前模型是否支持图片输入
     *
     * 如果支持，拍照时会将图片直接发到 AI（Vision API），
     * 否则先用 ML Kit OCR 提取文字再发给纯文本模型。
     */
    fun supportsVision(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_SUPPORTS_VISION, false)
    }

    @Synchronized
    fun setSupportsVision(context: Context, supports: Boolean) {
        if (supportsVision(context) != supports) revokeOcr(context)
        getPrefs(context).edit { putBoolean(KEY_SUPPORTS_VISION, supports) }
    }

    /**
     * 是否支持 Vision 模式（已配置支持图片的模型）
     */
    fun hasVisionModel(context: Context): Boolean {
        return supportsVision(context) && getModel(context).isNotBlank()
    }

    /**
     * 模型失败时是否自动降级到下一个可用模型
     */
    fun isAutoFallback(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_AUTO_FALLBACK, false)
    }

    @Synchronized
    fun setAutoFallback(context: Context, enabled: Boolean) {
        if (isAutoFallback(context) != enabled) revokeOcr(context)
        getPrefs(context).edit { putBoolean(KEY_AUTO_FALLBACK, enabled) }
    }

    fun isAiOcrEnabled(context: Context) = authorizedOcrService(context) != null

    internal class OcrService(
        val endpoint: AiServiceEndpoint,
        val vision: Boolean,
        val fallback: Boolean,
        val path: String,
    )

    /** 手动测试仅发送固定测试词，获取列表不传图片或文字；识别本人资料必须另验授权。 */
    @Synchronized
    internal fun configuredOcrService(context: Context, listModels: Boolean = false): OcrService? {
        val account = AccountContext.find(context) ?: return null
        val vision = supportsVision(account)
        val fallback = isAutoFallback(account)
        val path = getApiPath(account)
        val model = if (listModels) "models" else getModel(account)
        val endpoint = AiServiceEndpoint.configured(
            account.scope.key, getApiEndpoint(account), model, getApiKey(account), "ocr-v2:$vision:$fallback:$path",
        ) ?: return null
        return OcrService(endpoint, vision, fallback, path)
    }

    @Synchronized
    internal fun authorizedOcrService(context: Context): OcrService? {
        val account = AccountContext.find(context) ?: return null
        return try {
            val file = ocrFile(account)
            if (!file.isFile) return null
            val config = configuredOcrService(account)
            val endpoint = config?.endpoint?.authorizedBy(file.readText())
            if (endpoint == null) {
                revokeOcr(account)
                return null
            }
            OcrService(endpoint, config.vision, config.fallback, config.path)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "识别授权不可用，类型=${e.javaClass.simpleName}")
            null
        }
    }

    @Synchronized
    fun setAiOcrEnabled(context: Context, enabled: Boolean, expected: AuthorizationTarget? = null): Boolean {
        val account = AccountContext.find(context) ?: return false
        if (!enabled) return revokeOcr(account)
        val service = configuredOcrService(account)?.endpoint ?: return false
        if (service.target != expected || !revokeOcr(account)) return false
        return saveGrant(ocrFile(account), service) { revokeOcr(account) }
    }

    private fun revokeSharedTarget(context: Context) {
        revokeOcr(context)
        revokeAiTags(context)
    }

    private fun ocrFile(account: AccountContext) = File(account.noBackupFilesDir, "ai_ocr_grant_v2_${account.scope.key}")

    private fun revokeOcr(context: Context): Boolean {
        val account = AccountContext.find(context) ?: return false
        return try {
            val file = ocrFile(account)
            if (!file.exists()) return true
            if (!file.delete()) file.writeText("")
            Log.d(TAG, "已撤销本机识别授权")
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "撤销识别授权失败，类型=${e.javaClass.simpleName}")
            false
        }
    }

    // ============ AI Tag 槽 ============
    // 标签授权仅在本机当前账号生效，与 OCR 的图片/文字授权相互独立。

    /**
     * AI Tag 专用模型。默认 deepseek-chat（JSON 输出稳定 + 价格低）。
     * 与 OCR 的 [getModel] 独立存储。
     */
    fun getTagModel(context: Context): String {
        return getPrefs(context).getString(KEY_TAG_MODEL, DEFAULT_TAG_MODEL) ?: DEFAULT_TAG_MODEL
    }

    @Synchronized
    fun setTagModel(context: Context, model: String) {
        if (model != getTagModel(context)) revokeAiTags(context)
        getPrefs(context).edit { putString(KEY_TAG_MODEL, model) }
    }

    /** 是否启用 AI 标签生成（默认关闭，用户主动开启） */
    fun isAiTagEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_AI_TAG_ENABLED, false)
    }

    @Synchronized
    fun setAiTagEnabled(context: Context, enabled: Boolean) {
        if (enabled && isAiTagEnabled(context)) return
        if (!revokeAiTags(context) && enabled) return
        getPrefs(context).edit { putBoolean(KEY_AI_TAG_ENABLED, enabled) }
        Log.d(TAG, "标签功能开关=$enabled")
    }

    /** 仅用于展示待授权目标，不能用此快照发起请求。 */
    @Synchronized
    internal fun configuredTagTarget(context: Context): AuthorizationTarget? = configuredService(context)?.target

    private fun configuredService(context: Context): AiServiceEndpoint? {
        val account = AccountContext.find(context) ?: return null
        if (!isAiTagEnabled(account)) return null
        return AiServiceEndpoint.configured(account.scope.key, getApiEndpoint(account), getTagModel(account), getApiKey(account))
    }

    @Synchronized
    internal fun authorizedTagService(context: Context): AiServiceEndpoint? {
        val account = AccountContext.find(context) ?: return null
        return try {
            if (!isAiTagEnabled(account)) return null
            val grant = grantFile(account)
            if (!grant.isFile) return null
            val service = configuredService(account)?.authorizedBy(grant.readText())
            if (service == null) revokeAiTags(account)
            service
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "读取标签授权失败，类型=${e.javaClass.simpleName}")
            null
        }
    }

    fun isAiTagPrivacyAgreed(context: Context): Boolean = authorizedTagService(context) != null

    fun isAiTagReady(context: Context): Boolean = isAiTagPrivacyAgreed(context)

    /** 只接受用户已核对的目标。旧调用可以撤销，但不能用一个布尔值代替本次同意。 */
    @Synchronized
    fun setAiTagPrivacyAgreed(context: Context, agreed: Boolean, expected: AuthorizationTarget? = null): Boolean {
        val account = AccountContext.find(context) ?: return false
        if (!agreed) return revokeAiTags(account)
        val service = configuredService(account) ?: return false
        if (service.target != expected) return false
        if (!revokeAiTags(account)) return false
        return saveGrant(grantFile(account), service) { revokeAiTags(account) }
    }

    private fun saveGrant(file: File, service: AiServiceEndpoint, revoke: () -> Unit): Boolean = try {
        val record = service.newGrant()
        file.writeText(record)
        check(file.readText() == record)
        Log.d(TAG, "已记录本机 AI 授权")
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "保存授权失败，类型=${e.javaClass.simpleName}")
        revoke()
        false
    }

    /** 监听器只应立即取消对应 scopeKey 的任务。注册者在生命周期结束时 close。 */
    fun observeAiTagRevocations(listener: (scopeKey: String) -> Unit): AutoCloseable {
        revocations.add(listener)
        return AutoCloseable { revocations.remove(listener) }
    }

    private fun revokeAiTags(context: Context): Boolean {
        val account = AccountContext.find(context) ?: return false
        val revoked = try {
            val file = grantFile(account)
            if (!file.exists()) return true
            check(file.delete())
            Log.d(TAG, "已撤销本机标签授权")
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "撤销标签授权失败，关闭标签功能，类型=${e.javaClass.simpleName}")
            getPrefs(account).edit { putBoolean(KEY_AI_TAG_ENABLED, false) }
            false
        }
        revocations.forEach { listener ->
            try {
                listener(account.scope.key)
            } catch (e: Exception) {
                Log.e(TAG, "通知标签授权撤销失败，类型=${e.javaClass.simpleName}")
            }
        }
        return revoked
    }

    // 不在备份导出的配置或密钥文件里存授权。远程目录由 AccountContext 隔离，本地还需区分空间。
    private fun grantFile(account: AccountContext) = File(account.noBackupFilesDir, "ai_tags_grant_v2_${account.scope.key}")
}