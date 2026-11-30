package top.mcxiafeng.badger.pages.social

/**
 * HCE 操作回调接口，封装需要 Activity 的 NFC 操作，
 * 使 ViewModel 不直接持有 Activity 引用（与 [NfcActivityHandler] 同一模式）。
 */
interface HceActivityHandler {
    /** 在该 Activity 上启用 ReaderMode 并注册标签回调 */
    fun enableReaderMode(onTagDiscovered: (android.nfc.Tag) -> Unit)

    /** 禁用 ReaderMode（卡模拟恢复） */
    fun disableReaderMode()

    /** 启用前台分发：系统标签 intent 优先送入本 Activity（卡模拟保持） */
    fun enableForegroundDispatch()

    /** 禁用前台分发（进入 ReaderMode 前调用，两者物理互斥） */
    fun disableForegroundDispatch()
}
