package top.mcxiafeng.badger.pages.person

import android.util.Log
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.mcxiafeng.badger.data.CardCollection
import top.mcxiafeng.badger.data.Tag
import top.mcxiafeng.badger.pages.person.contact.ToolbarAction
import top.mcxiafeng.badger.ui.components.TextEditingWindowDialog
import top.mcxiafeng.badger.ui.designsystem.BadgerShapes
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.mcxiafeng.badger.ui.designsystem.continuousClip as clip
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.DropdownImpl
import top.yukonga.miuix.kmp.basic.ListPopupColumn
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.overlay.OverlayListPopup
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun PersonSelectionAddMenu(enabled: Boolean, onCollection: () -> Unit, onTag: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        ToolbarAction(Icons.Default.Add, "添加到…", enabled = enabled, onClick = {
            open = true
            Log.d("BatchPickerTester", "Opened batch destination menu")
        })
        OverlayListPopup(show = open, onDismissRequest = { open = false }) {
            val options = listOf("名片夹" to onCollection, "标签" to onTag)
            ListPopupColumn {
                options.forEachIndexed { index, (label, action) ->
                    DropdownImpl(text = label, optionSize = options.size, isSelected = false, index = index,
                        onSelectedIndexChange = { open = false; action() })
                }
            }
        }
    }
}

/**
 * 批量"添加到名片夹"弹窗（多选模式专用）。
 *
 * 与单联系人 [top.mcxiafeng.badger.pages.person.contact.CollectionPickerDialog] 的 diff 语义
 * （勾/取消 = 加入/移出）不同：批量场景下各位联系人已有归属各不相同，无法统一预勾选，
 * 因此这里只做纯添加——勾选的名片夹会应用到全部选中联系人，不做任何移除。
 * 数据由 [PersonViewModel] 的 StateFlow 提供，新建走 ViewModel，弹窗本身不接触 Repository。
 *
 * @param count 当前选中的联系人数
 * @param collections 名片夹列表；null 表示首次加载中
 * @param onCreateCollection 新建名片夹（返回新 id，弹窗自动勾选）
 * @param onConfirm 确认回调，参数为勾选的名片夹 ID 列表
 */
@Composable
internal fun BatchCollectionPickerDialog(
    count: Int,
    collections: List<CardCollection>?,
    onCreateCollection: suspend (String) -> Long,
    onDismiss: () -> Unit,
    onConfirm: (List<Long>) -> Unit,
) {
    val checkedMap = remember { mutableStateMapOf<Long, Boolean>() }
    val checkedCount = checkedMap.values.count { it }
    TextEditingWindowDialog(show = true, title = "添加到名片夹",
        summary = if (checkedCount == 0) "请勾选要加入的名片夹（将应用到 $count 位联系人）"
        else "已选 $checkedCount 个，将应用到 $count 位联系人",
        onDismissRequest = onDismiss) {
        BatchPickerBody(list = {
            when {
                collections == null -> BatchPickerLoading()
                collections.isEmpty() -> BatchPickerEmpty("暂无名片夹，先新建一个吧")
                else -> LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp),
                    contentPadding = PaddingValues(top = 8.dp + BadgerSpacing.scrollContentTopGap, bottom = 8.dp),
                ) {
                    items(collections, key = { it.id }) { collection ->
                        val checked = checkedMap[collection.id] == true
                        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                state = if (checked) ToggleableState.On else ToggleableState.Off,
                                onClick = { checkedMap[collection.id] = !checked },
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(text = collection.name, style = MiuixTheme.textStyles.body1)
                                if (!collection.description.isNullOrBlank()) {
                                    Text(text = collection.description, style = MiuixTheme.textStyles.body2,
                                        color = MiuixTheme.colorScheme.onBackgroundVariant)
                                }
                            }
                        }
                    }
                }
            }
        }, footer = {
            Spacer(modifier = Modifier.height(8.dp))
            BatchPickerCreateRow(fieldLabel = "新名片夹名称", actionLabel = "新建名片夹", onCreate = onCreateCollection) { id ->
                checkedMap[id] = true
                Log.d("BatchPickerTester", "New collection auto-checked; id=$id")
            }
            Spacer(modifier = Modifier.height(12.dp))
            BatchPickerButtonRow(enabled = checkedCount > 0, onDismiss = onDismiss, onConfirm = {
                val selected = checkedMap.filterValues { it }.keys.toList()
                if (selected.isNotEmpty()) onConfirm(selected)
            })
        })
    }
}

/**
 * 批量"打标签"弹窗（多选模式专用）。
 *
 * 视觉沿用单联系人 [top.mcxiafeng.badger.pages.person.contact.TagPickerDialog] 的
 * FlowRow 色块风格，但语义为纯添加：勾选的标签应用到全部选中联系人，
 * 已挂该标签的联系人由数据层跳过（保留原 source/confidence 元数据），不做移除。
 *
 * @param count 当前选中的联系人数
 * @param tags 标签列表；null 表示首次加载中
 * @param onCreateTag 新建标签（返回新 id，弹窗自动勾选）
 * @param onConfirm 确认回调，参数为勾选的标签 ID 列表
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BatchTagPickerDialog(
    count: Int,
    tags: List<Tag>?,
    onCreateTag: suspend (String) -> Long,
    onDismiss: () -> Unit,
    onConfirm: (List<Long>) -> Unit,
) {
    val checkedMap = remember { mutableStateMapOf<Long, Boolean>() }
    val checkedCount = checkedMap.values.count { it }
    TextEditingWindowDialog(show = true, title = "打标签",
        summary = if (checkedCount == 0) "请勾选要添加的标签（将应用到 $count 位联系人）"
        else "已选 $checkedCount 个，将应用到 $count 位联系人",
        onDismissRequest = onDismiss) {
        BatchPickerBody(list = {
            when {
                tags == null -> BatchPickerLoading()
                tags.isEmpty() -> BatchPickerEmpty("暂无标签，先新建一个吧")
                else -> FlowRow(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    tags.forEach { tag ->
                        val checked = checkedMap[tag.id] == true
                        Box(
                            modifier = Modifier
                                .clip(BadgerShapes.rounded(10.dp))
                                .background(
                                    if (checked) MiuixTheme.colorScheme.primary.copy(alpha = 0.16f)
                                    else MiuixTheme.colorScheme.surfaceContainer
                                )
                                .toggleable(value = checked, onValueChange = { checkedMap[tag.id] = it })
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                // Color(tag.color) 在 Long = 0x00000000 时全透明，直接使用原色避免叠加 alpha 的透明陷阱
                                Box(modifier = Modifier.size(12.dp).clip(CircleShape).background(Color(tag.color)))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(text = tag.name, style = MiuixTheme.textStyles.body2,
                                    color = if (checked) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface)
                                if (checked) {
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Icon(imageVector = Icons.Default.Check, contentDescription = "已选中",
                                        tint = MiuixTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
                                }
                            }
                        }
                    }
                }
            }
        }, footer = {
            Spacer(modifier = Modifier.height(8.dp))
            BatchPickerCreateRow(fieldLabel = "新标签名", actionLabel = "新建标签", onCreate = onCreateTag) { id ->
                checkedMap[id] = true
                Log.d("BatchPickerTester", "New tag auto-checked; id=$id")
            }
            Spacer(modifier = Modifier.height(12.dp))
            BatchPickerButtonRow(enabled = checkedCount > 0, onDismiss = onDismiss, onConfirm = {
                val selected = checkedMap.filterValues { it }.keys.toList()
                if (selected.isNotEmpty()) onConfirm(selected)
            })
        })
    }
}

@Composable
private fun BatchPickerBody(list: @Composable () -> Unit, footer: @Composable () -> Unit) {
    Column {
        Box(Modifier.weight(1f, fill = false)) { list() }
        footer()
    }
}

@Composable
private fun BatchPickerLoading() {
    Box(modifier = Modifier.fillMaxWidth().height(80.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(modifier = Modifier.size(32.dp))
    }
}

@Composable
private fun BatchPickerEmpty(text: String) {
    Box(modifier = Modifier.fillMaxWidth().height(80.dp), contentAlignment = Alignment.Center) {
        Text(text, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, style = MiuixTheme.textStyles.body2)
    }
}

/**
 * 批量弹窗共用的"新建行"：点击展开输入框，创建成功后回调 [onCreated] 自动勾选新项。
 * [onCreate] 返回非正 id 时视为失败，保留输入现场供重试。
 */
@Composable
private fun BatchPickerCreateRow(
    fieldLabel: String,
    actionLabel: String,
    onCreate: suspend (String) -> Long,
    onCreated: (Long) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    var createFailed by remember { mutableStateOf(false) }
    if (expanded) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextField(value = name, onValueChange = { name = it }, label = fieldLabel,
                modifier = Modifier.weight(1f), singleLine = true)
            TextButton(text = if (creating) "创建中…" else "创建", enabled = name.isNotBlank() && !creating, onClick = {
                creating = true
                createFailed = false
                scope.launch {
                    try {
                        val id = onCreate(name.trim())
                        if (id > 0) {
                            onCreated(id)
                            name = ""
                            expanded = false
                            Log.d("BatchPickerTester", "Created target in batch picker; id=$id")
                        } else {
                            createFailed = true
                            Log.e("BatchPickerTester", "Create target failed in batch picker; non-positive id")
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        createFailed = true
                        Log.e("BatchPickerTester", "Create target failed in batch picker", error)
                    } finally {
                        creating = false
                    }
                }
            })
        }
        if (createFailed) Text("创建失败，请重试", color = MiuixTheme.colorScheme.error)
    } else {
        Row(
            modifier = Modifier.fillMaxWidth()
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = LocalIndication.current) { expanded = true }
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(imageVector = Icons.Default.Add, contentDescription = actionLabel,
                tint = MiuixTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(text = actionLabel, color = MiuixTheme.colorScheme.primary, style = MiuixTheme.textStyles.body2)
        }
    }
}

@Composable
private fun BatchPickerButtonRow(enabled: Boolean, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(text = "取消", onClick = onDismiss, modifier = Modifier.weight(1f))
        TextButton(text = "确定", onClick = onConfirm, enabled = enabled, modifier = Modifier.weight(1f),
            colors = ButtonDefaults.textButtonColorsPrimary())
    }
}
