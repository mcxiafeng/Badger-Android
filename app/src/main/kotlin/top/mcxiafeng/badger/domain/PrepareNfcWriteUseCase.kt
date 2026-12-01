package top.mcxiafeng.badger.domain

import android.content.Context
import android.util.Log
import top.mcxiafeng.badger.network.ShortLinkService
import javax.inject.Inject

class PrepareNfcWriteUseCase @Inject constructor() {
    suspend operator fun invoke(context: Context, targetUrl: String, onError: (String) -> Unit): String? {
        if (!ShortLinkService.isEnabled(context)) {
            Log.d(TAG, "短链接关闭，写入平台原链接")
            return targetUrl
        }
        val shortUrl = ShortLinkService.getShortUrl(context)
        if (shortUrl == null || !ShortLinkService.isConfigured(context)) {
            Log.d(TAG, "短链接设置未完成")
            onError("请先完成短链接配置")
            return null
        }
        return ShortLinkService.updateLinkDestination(context, targetUrl).fold(
            onSuccess = { shortUrl },
            onFailure = { error ->
                Log.w(TAG, "短链接更新失败，停止准备写入", error)
                onError("短链接目标更新失败，请重试")
                null
            },
        )
    }

    private companion object { const val TAG = "PrepareNfcWriteUseCaseTester" }
}
