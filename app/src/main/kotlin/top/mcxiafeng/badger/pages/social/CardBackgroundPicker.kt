package top.mcxiafeng.badger.pages.social

import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import top.mcxiafeng.badger.ui.components.CropConfig
import top.mcxiafeng.badger.ui.components.ImageCropDialog
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.utils.Methods
import kotlin.math.roundToInt

internal class CardBackgroundPicker(val isCropping: Boolean, val open: () -> Unit)

@Composable
internal fun rememberCardBackgroundPicker(onSave: (Bitmap) -> Unit): CardBackgroundPicker {
    var cropSource by rememberSaveable { mutableStateOf<Uri?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { cropSource = it }
    cropSource?.let { source ->
        ImageCropDialog(
            imageUri = source,
            onConfirm = { bitmap ->
                cropSource = null
                onSave(bitmap)
            },
            onDismiss = { cropSource = null },
            cropConfig = CropConfig(
                outputWidth = Methods.COLLECTION_BG_SIZE,
                outputHeight = (Methods.COLLECTION_BG_SIZE / BadgerSize.SOCIAL_CARD_ASPECT_RATIO).roundToInt(),
                lockAspectRatio = true,
            ),
        )
    }
    return CardBackgroundPicker(isCropping = cropSource != null, open = {
        Log.d("MyCardBackgroundTester", "打开名片背景选图")
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    })
}
