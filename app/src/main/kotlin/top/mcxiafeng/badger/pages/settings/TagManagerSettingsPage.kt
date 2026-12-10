package top.mcxiafeng.badger.pages.settings

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.navigationBarsPadding
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.Alignment
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import top.mcxiafeng.badger.pages.search.SearchSuggestionViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import top.mcxiafeng.badger.data.Tag
import top.mcxiafeng.badger.ui.components.SkeletonListPlaceholder
import top.mcxiafeng.badger.ui.glass.Scaffold
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState

internal sealed interface TagManagerDialog {
    data class Editor(val tag: Tag? = null) : TagManagerDialog
    data class Delete(val tags: List<Tag>) : TagManagerDialog
    data class Merge(val source: Tag) : TagManagerDialog
    data class BatchColor(val ids: List<Long>) : TagManagerDialog
}

@Stable
internal class TagManagerPresentation {
    var dialog by mutableStateOf<TagManagerDialog?>(null)
        private set

    fun open(value: TagManagerDialog?) {
        Log.d("TagManagerSettingsPageTester", "Dialog=${value?.javaClass?.simpleName ?: "closed"}")
        dialog = value
    }

    companion object {
        private const val NEW_TAG_ID = -1L
        private const val BATCH_COLOR_ID = -2L
        val Saver = listSaver<TagManagerPresentation, Any>(
            save = { state ->
                val editor = state.dialog as? TagManagerDialog.Editor
                val batch = state.dialog as? TagManagerDialog.BatchColor
                when {
                    batch != null -> listOf(BATCH_COLOR_ID) + batch.ids
                    editor == null -> emptyList()
                    editor.tag == null -> listOf(NEW_TAG_ID)
                    else -> listOf(editor.tag.id, editor.tag.name, editor.tag.color, editor.tag.showDot)
                }
            },
            restore = { saved ->
                TagManagerPresentation().apply {
                    if (saved.isNotEmpty()) {
                        val id = saved[0] as Long
                        if (id == BATCH_COLOR_ID) open(TagManagerDialog.BatchColor(saved.drop(1).map { it as Long }))
                        else {
                            val tag = if (id == NEW_TAG_ID) null else Tag(id = id, name = saved[1] as String,
                                color = saved[2] as Long, showDot = saved[3] as Boolean)
                            open(TagManagerDialog.Editor(tag))
                        }
                    }
                }
            },
        )
    }
}

@Composable
fun TagManagerSettingsPage(
    onBack: () -> Unit,
    viewModel: TagManagerSettingsViewModel = hiltViewModel(),
    searchSuggestions: SearchSuggestionViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val editorError by viewModel.editorError.collectAsStateWithLifecycle()
    val presentation = rememberSaveable(saver = TagManagerPresentation.Saver) { TagManagerPresentation() }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val success = state as? TagManagerUiState.Success
    val onEvent = viewModel::onEvent
    val open: (TagManagerDialog) -> Unit = { dialog ->
        viewModel.clearEditorError()
        presentation.open(dialog)
    }
    val back = {
        when {
            success?.multiSelect == true -> onEvent(TagManagerEvent.ExitMultiSelect)
            else -> onBack()
        }
    }
    BackHandler(enabled = presentation.dialog == null && success?.multiSelect == true, onBack = back)
    LaunchedEffect(viewModel) {
        viewModel.messages.collectLatest {
            snackbar.newestSnackbarData()?.dismiss()
            Log.d("TagManagerSettingsPageTester", "Show latest feedback")
            snackbar.showSnackbar(it.text)
        }
    }
    TagManagerScaffold(state, snackbar, back, onEvent, open, searchSuggestions)
    TagManagerDialogHost(
        dialog = presentation.dialog, tags = success?.tags.orEmpty(),
        busy = success?.isWorking == true, error = editorError,
        onDismiss = { presentation.open(null) }, onEvent = onEvent,
        onSave = { tag, name, color, dot ->
            scope.launch {
                if (viewModel.saveTag(tag?.id, name, color, dot)) presentation.open(null)
            }
        },
    )
}

@Composable
private fun TagManagerScaffold(
    state: TagManagerUiState,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    onEvent: (TagManagerEvent) -> Unit,
    onOpen: (TagManagerDialog) -> Unit,
    searchSuggestions: SearchSuggestionViewModel,
) {
    val success = state as? TagManagerUiState.Success
    val pager = rememberPagerState(initialPage = success?.filterMode?.ordinal ?: TagFilterMode.All.ordinal) {
        TagFilterMode.entries.size
    }
    val paging = pager.isScrollInProgress || (success != null && pager.settledPage != success.filterMode.ordinal)
    Scaffold(
        topBar = { TagManagerTopBar(success, onBack, onEvent, onOpen, interactionEnabled = !paging) },
        bottomBar = {
            val selecting = success?.multiSelect == true
            Column(if (selecting) Modifier else Modifier.navigationBarsPadding()) {
                SnackbarHost(state = snackbar)
                if (selecting) TagManagerBatchBar(requireNotNull(success), onOpen, interactionEnabled = !paging)
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Box(Modifier.widthIn(max = BadgerSize.contentMaxWidth).fillMaxWidth().fillMaxHeight()) {
            when (state) {
                TagManagerUiState.Loading -> SkeletonListPlaceholder(
                    modifier = Modifier.fillMaxSize(), rowCount = TAG_SKELETON_ROWS, avatar = false,
                )
                is TagManagerUiState.Error -> TagManagerEmptyContent(
                    title = "标签加载失败", action = "重试",
                    onAction = { onEvent(TagManagerEvent.Refresh) },
                )
                is TagManagerUiState.Success -> TagManagerContent(state, onEvent, onOpen, searchSuggestions, pager)
            }
            }
        }
    }
}

@Composable
private fun TagManagerDialogHost(
    dialog: TagManagerDialog?, tags: List<Tag>, busy: Boolean, error: String?,
    onDismiss: () -> Unit,
    onEvent: (TagManagerEvent) -> Unit,
    onSave: (Tag?, String, Long, Boolean) -> Unit,
) {
    when (dialog) {
        null -> Unit
        is TagManagerDialog.Editor -> TagManagerEditorDialog(
            dialog.tag, busy, error, onDismiss,
        ) { name, color, dot -> onSave(dialog.tag, name, color, dot) }
        is TagManagerDialog.Delete -> TagManagerDeleteDialog(dialog.tags, onDismiss) {
            onDismiss()
            onEvent(TagManagerEvent.BatchDelete(dialog.tags.map { it.id }))
        }
        is TagManagerDialog.Merge -> TagManagerMergePicker(
            dialog.source, tags, onDismiss,
        ) { target ->
            onDismiss()
            onEvent(TagManagerEvent.Merge(dialog.source.id, target.id))
        }
        is TagManagerDialog.BatchColor -> TagManagerColorDialog(onDismiss) { color ->
            onDismiss()
            onEvent(TagManagerEvent.BatchSetColor(dialog.ids, color))
        }
    }
}

private const val TAG_SKELETON_ROWS = 7
