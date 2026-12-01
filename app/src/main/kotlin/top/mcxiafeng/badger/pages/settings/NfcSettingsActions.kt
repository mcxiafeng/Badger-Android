package top.mcxiafeng.badger.pages.settings

import android.util.Log
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import top.mcxiafeng.badger.nfc.hce.BadgerExchangePayload
import top.mcxiafeng.badger.ocr.FIELD_DEF_MAP
import top.mcxiafeng.badger.pages.social.HceViewModel
import top.mcxiafeng.badger.pages.social.NfcHelper
import top.mcxiafeng.badger.pages.social.NfcWriteDialog
import top.mcxiafeng.badger.pages.social.NfcWriteSession
import top.mcxiafeng.badger.pages.social.NfcWriteViewModel
import top.mcxiafeng.badger.pages.social.SocialViewModel
import top.mcxiafeng.badger.pages.social.SocialUiState
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

private const val TAG = "NfcSettingsActionsTester"

@Composable
internal fun NfcSharingOptions(state: HceViewModel.HceUiState, card: SocialUiState, viewModel: HceViewModel) {
    if (!state.supported) return
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        SwitchPreference(
            title = "允许回传名片",
            summary = state.message ?: "在首页收到对方碰一碰时，也提供自己的名片",
            checked = state.enabled,
            enabled = card.profile != null,
            onCheckedChange = viewModel::setEnabled,
        )
        SwitchPreference(
            title = "在首页接收名片",
            checked = state.accepting,
            onCheckedChange = viewModel::setAccepting,
        )
    }
}

@Composable
internal fun NfcLabelOptions(
    card: SocialUiState, nfcOn: Boolean, selectedKey: String?, onSelect: (String) -> Unit, onWrite: (String) -> Unit,
) {
    val context = LocalContext.current
    val keys = remember(card.platforms) {
        card.platforms.filter { BadgerExchangePayload.isShareUrl(it.second.jumpLink) }.map { it.first }
    }
    val defaultKey = card.platforms.getOrNull(card.selectedPlatformIndex)?.first
    val key = selectedKey?.takeIf { it in keys } ?: defaultKey?.takeIf { it in keys } ?: keys.firstOrNull()
    val labels = remember(keys) { keys.map { FIELD_DEF_MAP[it]?.displayName ?: it } }
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        when {
            !card.nfcSupported -> BasicComponent(title = "写入 NFC 标签", summary = "此设备不支持 NFC")
            !nfcOn -> ArrowPreference(title = "开启系统 NFC", summary = "开启后可写入实体标签", onClick = {
                Log.d(TAG, "从实体标签设置打开系统 NFC 设置")
                NfcHelper.openNfcSettings(context)
            })
            key == null -> BasicComponent(title = "写入 NFC 标签", summary = "请先在名片中添加带 HTTPS 链接的平台")
            else -> {
                val index = keys.indexOf(key)
                if (keys.size > 1) OverlayDropdownPreference(
                    items = labels, selectedIndex = index, title = "写入平台",
                    onSelectedIndexChange = { onSelect(keys[it]) },
                )
                ArrowPreference(title = "写入 NFC 标签", summary = labels[index], onClick = {
                    Log.d(TAG, "打开实体标签写入")
                    onWrite(key)
                })
            }
        }
    }
}


@Composable
internal fun NfcSettingsWriteDialog(
    target: NfcWriteViewModel.WriteTarget, cards: SocialViewModel, writer: NfcWriteViewModel,
    onClose: () -> Unit, onShortLinkSettings: () -> Unit,
) {
    NfcWriteSession(writer, target.url, useConfiguredShortLink = true, active = true,
        onOpenShortLinkSettings = { writer.leaveForShortLinkSettings(); onShortLinkSettings() },
        isTargetCurrent = { cards.uiState.value.linkForWrite(target.platformKey) == target.url },
    ) { state, onAction -> NfcWriteDialog(state, onDismiss = onClose, onAction = onAction) }
}

internal fun SocialUiState.linkForWrite(key: String): String? =
    platforms.firstOrNull { it.first == key }?.second?.jumpLink?.takeIf(BadgerExchangePayload::isShareUrl)
