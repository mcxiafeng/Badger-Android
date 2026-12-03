package top.mcxiafeng.badger.pages.setupguide

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun SetupGuideHeader(state: SetupGuideUiState, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = BadgerSpacing.md),
        verticalAlignment = Alignment.CenterVertically) {
        if (state.step != SetupStep.Welcome) {
            IconButton(onClick = onBack, enabled = !state.isBusy,
                modifier = Modifier.size(BadgerSize.minimumTouchTarget).semantics(mergeDescendants = true) {
                    contentDescription = "上一步"
                    role = Role.Button
                    if (state.isBusy) disabled()
                }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
            }
        } else Box(Modifier.size(BadgerSize.minimumTouchTarget))
        Text(text = "${state.step.ordinal + 1} / ${SetupStep.entries.size}",
            style = MiuixTheme.textStyles.footnote1, textAlign = TextAlign.Center,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.weight(1f).semantics {
                contentDescription = "第 ${state.step.ordinal + 1} 步，共 ${SetupStep.entries.size} 步"
            })
        Box(Modifier.size(BadgerSize.minimumTouchTarget))
    }
}

@Composable
internal fun SetupStepContent(
    title: String,
    scrollable: Boolean = true,
    centered: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scrolling = if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier
    Column(Modifier.fillMaxSize().then(scrolling).padding(BadgerSpacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = if (centered) Arrangement.spacedBy(BadgerSpacing.xl, Alignment.CenterVertically)
            else Arrangement.spacedBy(BadgerSpacing.xl)) {
        Text(title, style = MiuixTheme.textStyles.title2, textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() })
        content()
    }
}

@Composable
internal fun SetupGuideActions(state: SetupGuideUiState, onNext: () -> Unit, onRetry: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = BadgerSpacing.xl, vertical = BadgerSpacing.md),
        verticalArrangement = Arrangement.spacedBy(BadgerSpacing.sm)) {
        state.error?.let {
            Text(it, color = MiuixTheme.colorScheme.error, style = MiuixTheme.textStyles.body2,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        if ((!state.isLoaded || state.failedPlatform != null) && state.error != null) {
            TextButton(text = if (state.failedPlatform != null) "重试保存平台" else "重新加载", onClick = onRetry,
                modifier = Modifier.fillMaxWidth().heightIn(min = BadgerSize.minimumTouchTarget))
        }
        Button(onClick = onNext, colors = ButtonDefaults.buttonColorsPrimary(),
            enabled = state.canContinue || (state.step == SetupStep.Welcome && !state.isBusy),
            modifier = Modifier.fillMaxWidth().heightIn(min = BadgerSize.minimumTouchTarget)) {
            Text(when {
                state.isSaving || state.isSavingAvatar -> "正在保存…"
                state.isSyncing -> "正在获取信息…"
                state.step == SetupStep.Welcome -> "开始"
                state.step == SetupStep.Platforms && state.platforms.isEmpty() -> "暂不添加"
                state.step == SetupStep.Platforms -> "继续"
                else -> "开始使用"
            })
        }
    }
}
