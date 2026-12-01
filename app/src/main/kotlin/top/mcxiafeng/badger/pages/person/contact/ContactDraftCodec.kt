package top.mcxiafeng.badger.pages.person.contact

import android.os.Bundle
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import top.mcxiafeng.badger.data.PlatformEntry

/** Text only: never put avatar bitmaps into the saved-instance-state Binder payload. */
internal object ContactDraftCodec {
    private val gson = Gson()
    private val platformsType = object : TypeToken<Map<String, PlatformEntry>>() {}.type

    fun encode(draft: ContactDraft): Bundle = Bundle().apply {
        putString("name", draft.name)
        putString("note", draft.note)
        putString("bio", draft.bio)
        putLongArray("collections", draft.collectionIds.toLongArray())
        putString("gender", draft.gender)
        putString("birthday", draft.birthday)
        putString("country", draft.country)
        putString("region", draft.region)
        putLongArray("tags", draft.tagIds.toLongArray())
        // 平台条目是纯文本 data class，JSON 化后入 Bundle（不含位图）
        putString("platforms", if (draft.platforms.isEmpty()) null else gson.toJson(draft.platforms))
    }

    fun decode(bundle: Bundle?): ContactDraft {
        if (bundle == null) return ContactDraft()
        return ContactDraft(
            name = bundle.getString("name").orEmpty(),
            note = bundle.getString("note").orEmpty(),
            bio = bundle.getString("bio").orEmpty(),
            collectionIds = bundle.getLongArray("collections")?.toSet().orEmpty(),
            gender = bundle.getString("gender").orEmpty(),
            birthday = bundle.getString("birthday").orEmpty(),
            country = bundle.getString("country").orEmpty(),
            region = bundle.getString("region").orEmpty(),
            tagIds = bundle.getLongArray("tags")?.toSet().orEmpty(),
            platforms = bundle.getString("platforms")?.let { json ->
                runCatching { gson.fromJson<Map<String, PlatformEntry>>(json, platformsType) }
                    .getOrNull().orEmpty()
            }.orEmpty(),
        )
    }
}
