package top.mcxiafeng.badger.pages.social

import android.nfc.Tag

interface HceActivityHandler {
    fun enableReaderMode(onTagDiscovered: (Tag) -> Unit): Boolean
    fun disableReaderMode()
}
