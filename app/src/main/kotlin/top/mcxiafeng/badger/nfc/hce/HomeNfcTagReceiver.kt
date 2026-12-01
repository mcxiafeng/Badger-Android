package top.mcxiafeng.badger.nfc.hce

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

internal class HomeNfcTagReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        HomeNfcReception.acceptTagIntent(intent)
    }
}
