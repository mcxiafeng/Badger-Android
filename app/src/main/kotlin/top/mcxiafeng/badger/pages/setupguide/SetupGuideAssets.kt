package top.mcxiafeng.badger.pages.setupguide

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.mcxiafeng.badger.data.setOnboardingCompleted
import top.mcxiafeng.badger.utils.BILIBILI_HEADERS
import top.mcxiafeng.badger.utils.HttpUtil
import top.mcxiafeng.badger.utils.Methods
import java.util.UUID
import javax.inject.Inject

class SetupGuideAssets @Inject constructor(@ApplicationContext private val context: Context) {
    suspend fun loadAvatar(path: String?, url: String?): Bitmap? = withContext(Dispatchers.IO) {
        if (!path.isNullOrBlank()) return@withContext Methods.loadAvatarBitmap(path, context)
        if (url.isNullOrBlank()) return@withContext null
        val headers = if (url.contains("hdslb.com") || url.contains("bilibili.com")) BILIBILI_HEADERS else null
        HttpUtil.downloadBitmap(url, headers = headers)
    }

    suspend fun saveAvatar(bitmap: Bitmap): String = withContext(Dispatchers.IO) {
        val file = Methods.saveBitmapAsAvatar(context, bitmap, "setup_avatar_${UUID.randomUUID()}.webp")
        Log.d("SetupGuideAssetsTester", "引导头像草稿已保存")
        file.absolutePath
    }

    fun complete() {
        setOnboardingCompleted(context)
        setSetupGuideCompleted(context)
        Log.d("SetupGuideAssetsTester", "资料已确认，引导完成")
    }
}
