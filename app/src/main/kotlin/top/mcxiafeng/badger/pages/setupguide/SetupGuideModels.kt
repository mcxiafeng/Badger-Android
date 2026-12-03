package top.mcxiafeng.badger.pages.setupguide

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.Immutable
import androidx.core.content.edit
import top.mcxiafeng.badger.data.ContactPlatform
import top.mcxiafeng.badger.data.PlatformEntry
import top.mcxiafeng.badger.domain.platformNicknameOrNull
import top.mcxiafeng.badger.ocr.FIELD_DEF_MAP

internal const val TAG = "SetupGuideViewModelTester"
private const val HINT_PREFS = "badger_hints"
private const val KEY_SETUP_COMPLETED = "hint_shown_setup_guide_completed"
internal const val DEFAULT_PROFILE_NAME = "用户"

internal enum class SetupStep { Welcome, Platforms, Profile }
internal enum class SetupProfileStatus { Idle, Fetching, Available, Unavailable, Unsupported, Failed }

internal data class SetupProfileRequest(val key: String, val value: String?, val jumpLink: String, val originalLink: String?)

@Immutable
internal data class SetupPlatform(val key: String, val entry: PlatformEntry) {
    val title: String get() = FIELD_DEF_MAP[key]?.displayName ?: key
    val nickname: String? get() = platformNicknameOrNull(key, entry.displayName, entry)
    val request: SetupProfileRequest get() = SetupProfileRequest(key, entry.value, entry.jumpLink, entry.originalLink)
}

@Immutable
internal data class SetupGuideUiState(
    val step: SetupStep = SetupStep.Welcome,
    val isLoaded: Boolean = false,
    val platforms: List<SetupPlatform> = emptyList(),
    val existingName: String? = null,
    val existingAvatarPath: String? = null,
    val existingAvatarUrl: String? = null,
    val nameInput: String? = null,
    val manualAvatarPath: String? = null,
    val cropUri: String? = null,
    val avatarBitmap: Bitmap? = null,
    val isLoadingAvatar: Boolean = false,
    val profileStatus: SetupProfileStatus = SetupProfileStatus.Idle,
    val isSavingAvatar: Boolean = false,
    val isSaving: Boolean = false,
    val isSyncing: Boolean = false,
    val isCompleted: Boolean = false,
    val editingPlatform: SetupPlatform? = null,
    val error: String? = null,
    val failedPlatform: SetupPlatform? = null,
) {
    val suggestedName: String? get() = existingName ?: platforms.firstOrNull()?.nickname
    val effectiveName: String? get() = (nameInput ?: suggestedName)?.trim()?.takeIf { it.isNotEmpty() }
    val avatarPath: String? get() = manualAvatarPath ?: existingAvatarPath
    val avatarUrl: String? get() = when {
        manualAvatarPath != null -> null
        existingAvatarPath != null -> existingAvatarUrl
        else -> existingAvatarUrl ?: platforms.firstOrNull()?.entry?.avatarUrl?.takeIf { it.isNotBlank() }
    }
    val isBusy: Boolean get() = isSaving || isSavingAvatar || isSyncing
    val canContinue: Boolean get() = isLoaded && !isBusy && !isCompleted
}

internal fun ContactPlatform.toSetupPlatform() = SetupPlatform(
    key = platformKey,
    entry = PlatformEntry(displayName = displayName, jumpLink = jumpLink,
        originalLink = originalLink, value = value, avatarUrl = avatarUrl),
)

fun isSetupGuideCompleted(context: Context): Boolean =
    context.getSharedPreferences(HINT_PREFS, Context.MODE_PRIVATE).getBoolean(KEY_SETUP_COMPLETED, false)

fun setSetupGuideCompleted(context: Context) {
    context.getSharedPreferences(HINT_PREFS, Context.MODE_PRIVATE).edit {
        putBoolean(KEY_SETUP_COMPLETED, true)
    }
}
