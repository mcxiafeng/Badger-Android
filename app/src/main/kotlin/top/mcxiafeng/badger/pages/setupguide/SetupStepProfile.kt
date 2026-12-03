package top.mcxiafeng.badger.pages.setupguide

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import top.mcxiafeng.badger.ui.components.CropConfig
import top.mcxiafeng.badger.ui.components.CropMode
import top.mcxiafeng.badger.ui.components.ImageCropDialog
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.mcxiafeng.badger.ui.designsystem.continuousClip as clip
import top.mcxiafeng.badger.utils.Methods
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun SetupStepProfile(
    state: SetupGuideUiState,
    onNameChange: (String) -> Unit,
    onSelectAvatar: (String?) -> Unit,
    onSaveAvatar: (Bitmap) -> Unit,
) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) onSelectAvatar(uri.toString())
    }
    SetupStepContent(title = "确认你的名片") {
        ProfileAvatar(state) {
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(BadgerSpacing.cardPadding),
                verticalArrangement = Arrangement.spacedBy(BadgerSpacing.sm)) {
                Text("昵称", style = MiuixTheme.textStyles.body2)
                TextField(value = state.nameInput.orEmpty(), onValueChange = onNameChange,
                    label = if (state.nameInput == null) state.suggestedName ?: "选填" else "选填",
                    useLabelAsPlaceholder = true, enabled = state.canContinue, singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("setup_name").semantics {
                        contentDescription = "昵称"
                    })
            }
        }
    }
    state.cropUri?.let { uri ->
        ImageCropDialog(imageUri = Uri.parse(uri), onConfirm = onSaveAvatar,
            onDismiss = { onSelectAvatar(null) },
            cropConfig = CropConfig(mode = CropMode.AVATAR,
                outputWidth = Methods.AVATAR_SIZE, outputHeight = Methods.AVATAR_SIZE))
    }
}

@Composable
private fun ProfileAvatar(state: SetupGuideUiState, onPick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(BadgerSpacing.sm),
        modifier = Modifier.clickable(enabled = state.canContinue, role = Role.Button,
            onClickLabel = "更换头像", onClick = onPick).padding(BadgerSpacing.sm)
            .semantics(mergeDescendants = true) {}) {
        Box(Modifier.size(BadgerSize.coverIconSize).clip(CircleShape)
            .background(MiuixTheme.colorScheme.surfaceContainer), contentAlignment = Alignment.Center) {
            val bitmap = state.avatarBitmap
            if (bitmap != null) {
                Image(bitmap.asImageBitmap(), contentDescription = null,
                    modifier = Modifier.size(BadgerSize.coverIconSize), contentScale = ContentScale.Crop)
            } else {
                Text(state.effectiveName?.take(1) ?: "?", style = MiuixTheme.textStyles.title2,
                    color = MiuixTheme.colorScheme.primary)
            }
        }
        Text(if (state.isLoadingAvatar) "头像加载中…" else "更换头像", style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.primary)
    }
}
