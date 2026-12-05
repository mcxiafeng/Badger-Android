package top.mcxiafeng.badger.ui.components

import android.os.Build
import android.util.Log
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.SearchBar
import top.yukonga.miuix.kmp.basic.SearchBarDefaults

@Composable
internal fun BadgerSearchField(
    query: String, onQueryChange: (String) -> Unit, onSearch: () -> Unit,
    label: String, focusOnEntry: Boolean = false, onFocusRequested: () -> Unit = {},
) {
    val interactions = remember { MutableInteractionSource() }
    val focused by interactions.collectIsFocusedAsState()
    var focusRequested by remember { mutableStateOf(false) }
    val expanded = focused || focusRequested
    LaunchedEffect(focused) {
        if (focused) focusRequested = false
        Log.d("BadgerSearchFieldTester", "搜索框焦点变化，focused=$focused")
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, focusOnEntry) {
        if (focusOnEntry) lifecycle.withResumed {
            focusRequested = true
            onFocusRequested()
            Log.d("BadgerSearchFieldTester", "Requested search field focus")
        }
    }
    // The route owns the results and Back. Only the input field needs to expand for focus.
    SearchBar(
        modifier = Modifier.fillMaxWidth().padding(vertical = BadgerSpacing.sm),
        onExpandedChange = {},
        inputField = {
            val legacyCollapsed = !expanded && Build.VERSION.SDK_INT <= Build.VERSION_CODES.O_MR1
            Box {
                InputField(
                    query = query,
                    onQueryChange = onQueryChange,
                    onSearch = { onSearch() },
                    expanded = expanded,
                    interactionSource = interactions,
                    onExpandedChange = { if (!focused) focusRequested = it },
                    modifier = if (legacyCollapsed) Modifier.clearAndSetSemantics {} else
                        Modifier.semantics { contentDescription = label },
                    label = label,
                    leadingIcon = {
                        Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.padding(
                            start = SearchBarDefaults.LeadingIconStartPadding,
                            end = SearchBarDefaults.LeadingIconEndPadding,
                        ))
                    },
                    trailingIcon = {
                        val slot = Modifier.height(BadgerSize.minimumTouchTarget)
                        Spacer(if (query.isEmpty()) slot else slot.width(BadgerSize.minimumTouchTarget))
                    },
                )
                // Miuix disables the collapsed editor on Android 8. Its activation target needs its own focus.
                if (legacyCollapsed) Box(Modifier.matchParentSize().clickable(onClickLabel = "开始搜索") {
                    focusRequested = true
                }.semantics { contentDescription = label })
                if (query.isNotEmpty()) IconButton(
                    onClick = { onQueryChange("") }, modifier = Modifier.align(Alignment.CenterEnd),
                    minWidth = BadgerSize.minimumTouchTarget, minHeight = BadgerSize.minimumTouchTarget,
                ) { Icon(Icons.Default.Close, "清除搜索") }
            }
        },
    ) {}
}
