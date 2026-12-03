package top.mcxiafeng.badger.pages.card

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import top.mcxiafeng.badger.ui.designsystem.continuousClip as clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.mcxiafeng.badger.data.CollectionWithCount
import top.mcxiafeng.badger.ui.components.SkeletonBox
import top.mcxiafeng.badger.ui.components.rememberSkeletonDelayVisible
import top.mcxiafeng.badger.ui.components.textContentColorForBitmap
import top.mcxiafeng.badger.ui.components.subTextColorFor
import top.mcxiafeng.badger.ui.designsystem.BadgerRadius
import top.mcxiafeng.badger.ui.designsystem.BadgerMotion
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.mcxiafeng.badger.utils.Methods
import top.mcxiafeng.badger.ui.components.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import androidx.compose.ui.graphics.asImageBitmap
import top.mcxiafeng.badger.ui.designsystem.BadgerShapes

private const val COLLECTION_THUMBNAIL_SIZE = 256
private const val CARD_SKELETON_ROW_COUNT = 2

@Composable
fun CollectionCard(
    item: CollectionWithCount,
    selected: Boolean = false,
    isInSelectionMode: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val collection = item.collection
    var backgroundBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }

    LaunchedEffect(collection.backgroundImagePath) {
        backgroundBitmap = Methods.loadBackgroundBitmap(collection.backgroundImagePath, context, COLLECTION_THUMBNAIL_SIZE)
    }

    val hasBg = !collection.backgroundImagePath.isNullOrBlank()
    val isDark = isSystemInDarkTheme()
    val selectedBorder by animateColorAsState(
        if (selected) MiuixTheme.colorScheme.primary else Color.Transparent,
        tween(BadgerMotion.DURATION_FAST, easing = FastOutSlowInEasing), label = "collectionCardSelectedBorder",
    )

    Card(
        modifier = modifier.height(200.dp).border(2.dp, selectedBorder, BadgerShapes.Surface),
        pressFeedbackType = PressFeedbackType.Sink,
        onClick = onClick,
        onLongPress = onLongClick,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Crossfade(
                targetState = backgroundBitmap,
                animationSpec = tween(300),
                label = "cardBgCrossfade"
            ) { bmp ->
                if (bmp != null) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize().clip(BadgerShapes.Surface)
                        )
                        // 全图半透明遮罩，保证文字在任何背景上都有最低对比度
                        Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.15f)))
                        // 底部渐变，强化文字区域对比度
                        Box(
                            modifier = Modifier.fillMaxSize().background(
                                Brush.verticalGradient(
                                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)),
                                    startY = 0f
                                )
                            )
                        )
                        if (isDark) {
                            Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.2f)))
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surfaceContainer)
                    )
                }
            }

            // 根据背景图底部区域实际像素亮度决定文字颜色
            val textColor = textContentColorForBitmap(
                backgroundBitmap, collection.dominantColor, MiuixTheme.colorScheme.onBackground
            )
            val subTextColor = subTextColorFor(textColor, MiuixTheme.colorScheme.onSurfaceVariantSummary)

            Column(
                modifier = Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                if (!hasBg || backgroundBitmap == null) {
                    Icon(
                        imageVector = Icons.Outlined.Folder,
                        contentDescription = null,
                        tint = if (hasBg) textColor else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.size(32.dp)
                    )
                } else {
                    Spacer(modifier = Modifier.height(32.dp))
                }

                Column {
                    Text(
                        text = collection.name,
                        color = textColor,
                        style = MiuixTheme.textStyles.title4
                    )
                    if (!collection.description.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = collection.description,
                            color = subTextColor,
                            fontSize = 12.sp,
                            maxLines = 1
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "${item.contactCount} 位",
                        color = subTextColor,
                        fontSize = 12.sp
                    )
                }
            }

            if (isInSelectionMode) {
                val checkTint by animateColorAsState(
                    if (selected) MiuixTheme.colorScheme.primary
                    else MiuixTheme.colorScheme.onSurface.copy(alpha = 0.3f),
                    tween(BadgerMotion.DURATION_FAST, easing = FastOutSlowInEasing), label = "collectionCardCheckTint",
                )
                Icon(
                    imageVector = if (selected) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                    contentDescription = if (selected) "已选中" else "未选中",
                    tint = checkTint,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(12.dp)
                        .size(24.dp)
                )
            }
        }
    }
}

/**
 * 名片夹网格骨架：与 CollectionCard 两列网格同构（200dp 卡 + 文件夹图标 + 名称/计数行），
 * 数据到达前占住网格高度，替代整页转圈/文字占位。
 */
@Composable
internal fun CardGridSkeleton(modifier: Modifier = Modifier) {
    if (!rememberSkeletonDelayVisible()) return
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = BadgerSpacing.cardPadding, start = BadgerSpacing.md, end = BadgerSpacing.md)
    ) {
        repeat(CARD_SKELETON_ROW_COUNT) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.sm)
            ) {
                repeat(2) {
                    Card(modifier = Modifier.weight(1f).height(200.dp), cornerRadius = BadgerRadius.card) {
                        Column(
                            modifier = Modifier.fillMaxSize().padding(BadgerSpacing.cardPadding),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            SkeletonBox(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(BadgerShapes.rounded(BadgerRadius.surface))
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(BadgerSpacing.sm)) {
                                SkeletonBox(
                                    modifier = Modifier
                                        .width(96.dp)
                                        .height(16.dp)
                                        .clip(BadgerShapes.rounded(BadgerRadius.surface))
                                )
                                SkeletonBox(
                                    modifier = Modifier
                                        .width(72.dp)
                                        .height(12.dp)
                                        .clip(BadgerShapes.rounded(BadgerRadius.surface))
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
