package top.mcxiafeng.badger.pages.social

import android.content.Context
import android.content.Intent
import android.nfc.NfcManager
import android.provider.Settings

internal object NfcHelper {
    fun isNfcSupported(context: Context): Boolean =
        context.getSystemService(NfcManager::class.java)?.defaultAdapter != null

    fun openNfcSettings(context: Context) {
        context.startActivity(Intent(Settings.ACTION_NFC_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
