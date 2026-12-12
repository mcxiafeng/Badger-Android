package top.mcxiafeng.badger.network.adapter

import android.util.Log
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import top.mcxiafeng.badger.network.ContactType
import top.mcxiafeng.badger.utils.HttpUtil

/** GitHub 公开用户资料。组织不提供个人自介，重命名或查询失败时保留账号本身。 */
class GithubAdapter : PlatformAdapter {
    override val platformType = ContactType.GitHub
    override val label = "GitHub"
    override val tagColor = 0xFF24292EL
    override val automaticProfile = AutomaticProfile(::validAccount, "avatars.githubusercontent.com", hasIntroduction = true)

    override suspend fun resolve(content: String): PlatformResolveResult? {
        val address = content.toHttpUrlOrNull() ?: return null
        if (address.host != "github.com" && address.host != "www.github.com") return null
        val username = address.pathSegments.firstOrNull()?.takeIf(::validAccount) ?: return null
        val fallback = PlatformResolveResult(username, null, null, mapOf("github" to username))
        val json = HttpUtil.get("https://api.github.com/users/$username",
            headers = mapOf("Accept" to "application/vnd.github.v3+json")) ?: return fallback
        val root = try {
            JsonParser.parseString(json) as? JsonObject ?: return fallback
        } catch (error: JsonParseException) {
            Log.e(TAG, "公开资料格式错误，类型=${error.javaClass.simpleName}")
            return fallback
        }
        if (!username.equals(root.text("login"), ignoreCase = true)) {
            Log.w(TAG, "GitHub 账号不匹配，保留原始账号")
            return fallback
        }
        val person = root.text("type") == "User"
        Log.d(TAG, "已解析 GitHub 公开资料，个人账号=$person")
        return fallback.copy(name = root.text("name") ?: username, avatarUrl = root.text("avatar_url"),
            signature = root.text("bio").takeIf { person })
    }

    private fun JsonObject.text(key: String): String? =
        (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.asString?.trim()?.takeIf(String::isNotEmpty)

    private fun validAccount(value: String) = usernamePattern.matches(value) && value.lowercase() !in reserved

    private companion object {
        const val TAG = "GithubAdapterTester"
        val usernamePattern = Regex("[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,37}[a-zA-Z0-9])?")
        val reserved = setOf("orgs", "repos", "settings", "notifications", "explore", "trending", "search",
            "features", "marketplace", "pricing", "login", "signup", "topics", "collections", "events")
    }
}
