package top.mcxiafeng.badger.pages.social

/**
 * Twin Pulse 主视觉状态：只由真实 NFC 状态推导，动画永不控制通信。
 *
 * 边界状态由 [sendFaceVisual] / [exchangeFaceVisual] 从 ViewModel 真值映射；
 * [Exchanging] 内部的连接、双程流动编排由动画组件的时间轴驱动，不代表真实分段进度。
 */
internal enum class NfcExchangeVisual {
    /** NFC 未开启或无进行中动作：设备静止，信号环熄灭。 */
    Notice,

    /** 本机发送模式申请中：本机设备轮廓逐层点亮。 */
    Preparing,

    /** 等待对方贴近：双设备静止，呼吸光环与交替波纹。 */
    Waiting,

    /** 交换进行中：连接建立 + 双程数据流（回传第二程仅当本机确实回传时编排）。 */
    Exchanging,

    /** 双向交换成功：双侧亮起，勾号由路径绘制完成。 */
    MutualSuccess,

    /** 仅单向接收成功：只有对方→本机的光流完成，不得画成双向成功。 */
    IncomingOnly,

    /** 通信失败：光带断开，粒子自然消散。 */
    Failed,
}

/** 发送面（HceSendFace）：本机点名片发起碰一碰后的视觉状态。 */
internal fun sendFaceVisual(phase: HomeNfcSend.Phase, nfcOn: Boolean): NfcExchangeVisual = when {
    !nfcOn -> NfcExchangeVisual.Notice
    phase == HomeNfcSend.Phase.Preparing -> NfcExchangeVisual.Preparing
    phase == HomeNfcSend.Phase.Waiting -> NfcExchangeVisual.Waiting
    else -> NfcExchangeVisual.Failed
}

/** 接收面（HceExchangeFace）：本机读卡交换的视觉状态。 */
internal fun exchangeFaceVisual(state: HceViewModel.HceUiState): NfcExchangeVisual = when {
    state.receiving -> NfcExchangeVisual.Exchanging
    state.retrySuggested -> NfcExchangeVisual.Failed
    state.outcome == HceViewModel.ExchangeOutcome.IncomingOnly -> NfcExchangeVisual.IncomingOnly
    state.outcome == HceViewModel.ExchangeOutcome.Mutual -> NfcExchangeVisual.MutualSuccess
    else -> NfcExchangeVisual.Notice
}
