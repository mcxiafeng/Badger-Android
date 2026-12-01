package top.mcxiafeng.badger.pages.social

import android.app.Activity
import android.nfc.NfcAdapter
import android.nfc.Tag
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import top.mcxiafeng.badger.ocr.FIELD_DEF_MAP
import top.mcxiafeng.badger.pages.social.NfcWriteViewModel.Phase
import top.mcxiafeng.badger.pages.social.NfcWriteViewModel.Processing
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun HomeNfcWriteFace(
    viewModel: NfcWriteViewModel,
    platformKey: String,
    source: String?,
    active: Boolean,
    onClose: () -> Unit,
    isTargetCurrent: () -> Boolean,
) {
    NfcWriteSession(viewModel, source, useConfiguredShortLink = false, active,
        onOpenShortLinkSettings = {}, isTargetCurrent = isTargetCurrent,
    ) { state, onAction ->
        NfcWriteCardContent(FIELD_DEF_MAP[platformKey]?.displayName ?: platformKey, source, state, onClose, onAction,
            active = active)
    }
}

@Composable
internal fun NfcWriteSession(
    viewModel: NfcWriteViewModel, source: String?, useConfiguredShortLink: Boolean, active: Boolean,
    onOpenShortLinkSettings: () -> Unit, isTargetCurrent: () -> Boolean,
    content: @Composable (NfcWriteViewModel.UiState, () -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val reader = remember(activity) { activity?.let(::ActivityNfcWriteReader) }
    if (active && reader != null && source != null) {
        LifecycleResumeEffect(reader, source) {
            viewModel.enter(reader, source, useConfiguredShortLink, isTargetCurrent)
            onPauseOrDispose { viewModel.leave() }
        }
    }
    content(state) {
        when (viewModel.state.value.phase) {
            Phase.NfcOff -> NfcHelper.openNfcSettings(context)
            Phase.ShortLinkSettings, Phase.ShortLinkUnknown -> onOpenShortLinkSettings()
            Phase.Confirm, Phase.Verify -> viewModel.confirmOrVerify()
            else -> viewModel.start()
        }
    }
}

@Composable
internal fun NfcWriteCardContent(
    platform: String, source: String?, state: NfcWriteViewModel.UiState, onBack: () -> Unit, onAction: () -> Unit,
    active: Boolean = true,
) {
    val phase = state.phase
    val status = when {
        source == null -> NfcCardStatus.Notice
        phase == Phase.Waiting -> NfcCardStatus.Waiting
        phase == Phase.Working -> NfcCardStatus.Processing
        phase == Phase.Done -> NfcCardStatus.Complete
        phase == Phase.Failed -> NfcCardStatus.Failed
        else -> NfcCardStatus.Notice
    }
    val showActions = status != NfcCardStatus.Waiting && status != NfcCardStatus.Processing && status != NfcCardStatus.Complete
    NfcCardFace("nfc_write_face", content = {
        NfcStatusMark(status)
        val title = if (source == null) "链接不可用" else homeWriteTitle(state)
        Text(title, style = MiuixTheme.textStyles.title3, textAlign = TextAlign.Center)
        if (source != null) {
            HomeWriteDetails(platform, source, state, showActions)
        }
    }, actions = if (showActions) {
        { NfcWriteRecoveryActions(state.phase, source != null, onBack, onAction) }
    } else null)
    ReturnAfterNfcSuccess(active && status == NfcCardStatus.Complete, NfcReaderMode.WRITE_RELEASE_DELAY_MS, onBack)
}

@Composable
private fun HomeWriteDetails(platform: String, source: String, state: NfcWriteViewModel.UiState, showTarget: Boolean) {
    if (showTarget) {
        Text(platform, style = MiuixTheme.textStyles.subtitle)
        Text(state.url ?: source, style = MiuixTheme.textStyles.footnote1, textAlign = TextAlign.Center)
    }
    val text = if (state.phase == Phase.Waiting) {
        state.text?.let { "$platform · $it" } ?: platform
    } else state.text
    text?.let {
        Text(it, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            textAlign = TextAlign.Center)
    }
}

private fun homeWriteTitle(state: NfcWriteViewModel.UiState): String = when (state.processing) {
    Processing.Inspecting -> "正在检查标签"
    Processing.Writing -> "正在写入标签"
    Processing.Verifying -> "正在核对标签"
    null -> nfcWritePhaseTitle(state.phase)
}

@Composable
private fun NfcWriteRecoveryActions(phase: Phase, hasSource: Boolean, onBack: () -> Unit, onAction: () -> Unit) {
    val label = if (phase == Phase.Confirm) "确认更改" else nfcWriteActionLabel(phase)
    val action = label?.takeIf { hasSource }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = if (action == null) Arrangement.End else Arrangement.SpaceBetween) {
        action?.let { CardTextAction(it, onAction, emphasized = true) }
        CardTextAction("返回名片", onBack)
    }
}

private const val NFC_FACE_LARGE_FONT_SCALE = 1.5f

@Composable
internal fun NfcCardFace(
    tag: String, content: @Composable () -> Unit, actions: (@Composable () -> Unit)? = null,
) {
    val expandHeight = actions != null || LocalDensity.current.fontScale > NFC_FACE_LARGE_FONT_SCALE
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val faceSize = if (expandHeight) Modifier.heightIn(min = maxWidth / BadgerSize.SOCIAL_CARD_ASPECT_RATIO)
        else Modifier.aspectRatio(BadgerSize.SOCIAL_CARD_ASPECT_RATIO)
        Column(Modifier.fillMaxWidth().then(faceSize).testTag(tag).padding(BadgerSpacing.lg),
            verticalArrangement = if (actions != null) Arrangement.SpaceBetween else Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val body = when {
                !expandHeight -> Modifier.weight(1f)
                actions != null -> Modifier.padding(bottom = BadgerSpacing.sm)
                else -> Modifier
            }
            Box(body.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(
                    modifier = (if (expandHeight) Modifier else Modifier.verticalScroll(rememberScrollState()))
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    verticalArrangement = Arrangement.spacedBy(BadgerSpacing.xs),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    content()
                }
            }
            actions?.invoke()
        }
    }
}

internal fun nfcWritePhaseTitle(phase: Phase): String = when (phase) {
    Phase.Idle -> "准备写卡"
    Phase.Waiting -> "等待标签"
    Phase.Working -> "正在处理标签"
    Phase.Confirm -> "确认更改标签"
    Phase.Verify -> "等待核对"
    Phase.Done -> "标签内容已确认"
    Phase.Failed -> "写卡未完成"
    Phase.NoNfc, Phase.NfcOff -> "NFC 不可用"
    Phase.ShortLinkSettings -> "短链接未配置"
    Phase.ShortLinkUnknown -> "短链接更新结果待确认"
}

internal fun nfcWriteActionLabel(phase: Phase): String? = when (phase) {
    Phase.Idle -> "开始写卡"
    Phase.Confirm -> "确认"
    Phase.Verify -> "核对标签"
    Phase.Done -> "写下一张"
    Phase.Failed -> "重试"
    Phase.NfcOff -> "开启 NFC"
    Phase.ShortLinkSettings, Phase.ShortLinkUnknown -> "短链接设置"
    else -> null
}

private class ActivityNfcWriteReader(private val activity: Activity) : NfcWriteReader {
    private val adapter get() = NfcAdapter.getDefaultAdapter(activity)
    override val supported get() = adapter != null
    override val enabled get() = adapter?.isEnabled == true

    override fun start(onTag: (Tag) -> Unit): Boolean = NfcReaderMode.start(
        activity,
        NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or NfcAdapter.FLAG_READER_NFC_F or
            NfcAdapter.FLAG_READER_NFC_V or NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS,
        onTag,
    )

    override fun stop(verified: Boolean) = NfcReaderMode.stop(activity,
        if (verified) NfcReaderMode.WRITE_RELEASE_DELAY_MS else 0L)
}
