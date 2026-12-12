package top.mcxiafeng.badger.pages.scanner

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import top.mcxiafeng.badger.ui.designsystem.BadgerShapes
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import top.mcxiafeng.badger.ui.designsystem.continuousClip as clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.MergeChoice
import top.mcxiafeng.badger.network.NetworkResolveResult
import top.mcxiafeng.badger.ocr.ExtractedContactInfo
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import top.mcxiafeng.badger.ui.glass.LocalGlassStyle

/**
 * 「本次扫描标记 Tag」配置。
 *
 * 由 ResultDialog 顶部 UI 维护 → 透传给 ScannerPage 的 onConfirm / onAttachToExisting,
 * 后者用 [tagId] 给本次保存的所有联系人打同一个标记 Tag。
 *
 * 是否启用 = [tagId] != null（选了 Tag 即启用,选「无」即关闭）。不再保留中间态。
 *
 * @property tagId 选中的 Tag.id;`null` 表示「无」(显式清空或不标记)
 * @property tagName / tagColor 仅用于 chip 展示,实际写入靠 tagId
 */
data class ScanMarkerConfig(
    val tagId: Long? = null,
    val tagName: String = "",
    val tagColor: Long = 0xFF1976D2L,
) {
    /** 是否启用了标记:tagId != null 即视为开启 */
    val enabled: Boolean get() = tagId != null
}

/**
 * 结果对话框顶部「本次扫描标记」配置行 —— 由 ScannerDialogs 内统一调用。
 *
 * UI: `标记扫描:` + 两个 chip(`标签` / `无`),互斥单选。
 * - 点 `标签` → 弹 [ScanMarkerPickerDialog] 选已有 / 新建 Tag
 * - 点 `无`   → 清空当前选择
 *
 * 只在 [enabled]=true 且 [isImportToProfile]=false 时调用。
 */
@Composable
internal fun ScanMarkerConfigRow(
    markerConfig: ScanMarkerConfig,
    onMarkerConfigChange: (ScanMarkerConfig) -> Unit,
    viewModel: ScannerViewModel,
    enabled: Boolean = true,
) {
    if (!enabled) return  // 导入到我的名片时跳过
    val cs = MiuixTheme.colorScheme
    var showPicker by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "标记扫描",
            style = MiuixTheme.textStyles.body2,
            color = cs.onSurface,
        )
        // chip 工厂:统一背景/圆角/内边距,只换 content 和 selected
        @Composable
        fun ChoiceChip(
            text: String,
            selected: Boolean,
            onClick: () -> Unit,
            leading: (@Composable () -> Unit)? = null,
        ) {
            Box(
                modifier = Modifier
                    .clip(BadgerShapes.rounded(10.dp)).background(if (selected) cs.primary.copy(alpha = 0.14f)
                        else cs.surfaceContainer
                    )
                    .clickable(onClick = onClick,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = LocalIndication.current)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (leading != null) {
                        leading()
                        Spacer(modifier = Modifier.size(6.dp))
                    }
                    Text(
                        text = if (selected && LocalGlassStyle.current.enabled) "✓ $text" else text,
                        style = MiuixTheme.textStyles.body2,
                        color = if (selected) cs.primary else cs.onSurface,
                    )
                }
            }
        }

        ChoiceChip(
            text = if (markerConfig.tagId == null) "标签" else markerConfig.tagName,
            selected = markerConfig.tagId != null,
            onClick = { showPicker = true },
            leading = if (markerConfig.tagId != null) {
                {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(Color(markerConfig.tagColor))
                    )
                }
            } else null,
        )
        ChoiceChip(
            text = "无",
            selected = markerConfig.tagId == null,
            onClick = { onMarkerConfigChange(ScanMarkerConfig()) },
        )
    }

    if (showPicker) {
        ScanMarkerPickerDialog(
            show = true,
            viewModel = viewModel,
            currentTagId = markerConfig.tagId,
            onDismiss = { showPicker = false },
            onPicked = { pickedId, pickedName, pickedColor ->
                onMarkerConfigChange(
                    ScanMarkerConfig(
                        tagId = pickedId,
                        tagName = pickedName,
                        tagColor = pickedColor,
                    )
                )
            },
        )
    }
}

/**
 * 扫描结果对话框
 *
 * 拍照模式（isPhotoMode=true）：所有二维码和 OCR 结果属于同一个人，
 * 合并展示为字段级列表，用户可勾选要添加的字段。
 *
 * 扫码模式（isPhotoMode=false）：每个二维码可能属于不同人，
 * 展示为联系人级列表，用户可勾选要添加的联系人。
 *
 * 顶部「本次扫描标记 Tag」配置面板(`isImportToProfile=false` 时显示):
 * 让用户在 ResultDialog 顶部就能选择本次扫描要打的标记 Tag,
 * 通过 [onConfirm] / [onAttachToExisting] 的 markerConfig 参数透传给 ScannerPage。
 *
 * @param viewModel 承接解析、查重和写入
 * @param show 是否显示
 * @param qrCodeContents 所有二维码原始内容
 * @param ocrExtractedInfo OCR 提取的联系人信息（拍照模式）
 * @param isPhotoMode 是否拍照模式（true=合并为一人，false=独立联系人列表）
 * @param isProcessingPhoto 是否正在处理拍照（图片识别阶段）
 * @param aiOcrError AI OCR 错误信息
 * @param onDismiss 关闭回调
 * @param onConfirm 确认保存回调(markerConfig = 本次扫描标记 Tag 配置)
 * @param onAttachToExisting 附加到已有联系人回调(同上)
 */
@Composable
internal fun ResultDialog(
    viewModel: ScannerViewModel,
    show: Boolean,
    qrCodeContents: List<String>,
    ocrExtractedInfo: ExtractedContactInfo? = null,
    isPhotoMode: Boolean = false,
    isProcessingPhoto: Boolean = false,
    aiOcrError: String? = null,
    photoNoResult: Boolean = false,
    isImportToProfile: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (List<Pair<String, ExtractedContactInfo>>, Contact?, Map<String, MergeChoice>, ScanMarkerConfig,
                List<NetworkResolveResult>) -> Unit,
    onAttachToExisting: (Contact, ExtractedContactInfo, ScanMarkerConfig, List<NetworkResolveResult>) -> Unit
) {
    val enabled by viewModel.profileCompletionEnabled.collectAsState()
    val preview = remember(viewModel, qrCodeContents, ocrExtractedInfo, isPhotoMode, isImportToProfile, enabled) {
        viewModel.createPreview(qrCodeContents, ocrExtractedInfo.takeIf { isPhotoMode }, isImportToProfile)
    }
    LaunchedEffect(preview) { viewModel.resolvePreview(preview) }

    // 只在确认时取快照。弹窗卸载后，下一轮即使扫到相同内容也不沿用旧结果。
    val confirm: (List<Pair<String, ExtractedContactInfo>>, Contact?, Map<String, MergeChoice>, ScanMarkerConfig) -> Unit =
        { items, existing, choices, marker -> onConfirm(items, existing, choices, marker, preview.resolved()) }
    val attach: (Contact, ExtractedContactInfo, ScanMarkerConfig) -> Unit =
        { contact, info, marker -> onAttachToExisting(contact, info, marker, preview.resolved()) }

    // 防止处理中误触返回键关闭
    BackHandler(enabled = isProcessingPhoto) { /* 拦截返回键 */ }

    // 根据 isProcessingPhoto 决定 onDismissRequest：处理中禁止关闭
    val dismissRequest = if (isProcessingPhoto) {{}} else onDismiss

    val fields by remember(preview) { derivedStateOf { preview.fieldValues() } }
    var duplicates by remember(preview) { mutableStateOf(ScanDuplicates()) }
    LaunchedEffect(preview, fields, isProcessingPhoto) {
        if (!isImportToProfile && !isProcessingPhoto) {
            duplicates = viewModel.findDuplicates(ocrExtractedInfo?.name, fields)
        }
    }

    // 「本次扫描标记 Tag」配置状态
    // [修复防御]: 默认 enabled=false,避免每次扫描都被打上标记(用户需主动开启 + 选 Tag)
    var markerConfig by remember { mutableStateOf(ScanMarkerConfig()) }

    if (isPhotoMode) {
        PhotoModeDialog(
            show = show,
            qrCodeContents = qrCodeContents,
            ocrExtractedInfo = ocrExtractedInfo,
            resolveStates = preview.codes,
            ocrResolveStates = preview.ocr,
            mergedFields = preview.fields,
            isProcessingPhoto = isProcessingPhoto,
            photoNoResult = photoNoResult,
            duplicateFieldKeys = duplicates.keys,
            conflictFieldMap = duplicates.conflicts,
            existingContact = duplicates.contact,
            hasMergeableFields = duplicates.hasMergeableFields,
            isImportToProfile = isImportToProfile,
            viewModel = viewModel,
            markerConfig = markerConfig,
            onMarkerConfigChange = { markerConfig = it },
            onDismiss = dismissRequest,
            onConfirm = confirm,
            onAttachToExisting = attach
        )
    } else {
        ScanModeDialog(
            show = show,
            qrCodeContents = qrCodeContents,
            resolveStates = preview.codes,
            isProcessingPhoto = isProcessingPhoto,
            duplicateFieldKeys = duplicates.keys,
            conflictFieldMap = duplicates.conflicts,
            existingContact = duplicates.contact,
            hasMergeableFields = duplicates.hasMergeableFields,
            isImportToProfile = isImportToProfile,
            viewModel = viewModel,
            markerConfig = markerConfig,
            onMarkerConfigChange = { markerConfig = it },
            onDismiss = dismissRequest,
            onConfirm = confirm,
            onAttachToExisting = attach
        )
    }
}