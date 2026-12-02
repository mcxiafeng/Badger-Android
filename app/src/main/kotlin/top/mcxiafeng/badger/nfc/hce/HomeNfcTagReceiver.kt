package top.mcxiafeng.badger.nfc.hce

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/** Older controllers may still poll locally while the user is presenting a card. */
internal class HomeNfcTagReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Log.d("HomeNfcTagReceiverTester", "发送期间收到本机标签分发 action=${intent.action}")
    }
}
