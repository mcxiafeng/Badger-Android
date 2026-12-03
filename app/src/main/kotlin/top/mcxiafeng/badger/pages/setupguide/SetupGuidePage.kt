package top.mcxiafeng.badger.pages.setupguide

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import top.mcxiafeng.badger.ui.designsystem.BadgerMotion
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.glass.Scaffold
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun SetupGuideRoute(
    onComplete: () -> Unit,
    onNavigateToAddPlatform: () -> Unit,
    viewModel: SetupGuideViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val complete by rememberUpdatedState(onComplete)
    LaunchedEffect(state.isCompleted) { if (state.isCompleted) complete() }
    BackHandler(enabled = state.step != SetupStep.Welcome || state.isBusy) { viewModel.back() }
    SetupGuideScreen(state, viewModel::back, viewModel::next, viewModel::retry) {
        when (it) {
            SetupStep.Welcome -> SetupStepWelcome()
            SetupStep.Platforms -> SetupStepPlatforms(state, onNavigateToAddPlatform,
                viewModel::editPlatform, viewModel::savePlatform)
            SetupStep.Profile -> SetupStepProfile(state, viewModel::updateName,
                viewModel::selectAvatar, viewModel::saveAvatar)
        }
    }
}

@Composable
internal fun SetupGuideScreen(
    state: SetupGuideUiState,
    onBack: () -> Unit,
    onNext: () -> Unit,
    onRetry: () -> Unit,
    content: @Composable (SetupStep) -> Unit,
) {
    val focus = LocalFocusManager.current
    Scaffold(topEffects = false) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding(),
            contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = BadgerSize.contentMaxWidth).fillMaxSize()) {
                SetupGuideHeader(state, onBack = { focus.clearFocus(); onBack() })
                AnimatedContent(targetState = state.step, modifier = Modifier.weight(1f),
                    transitionSpec = {
                        fadeIn(tween(BadgerMotion.DURATION_FAST)) togetherWith
                            fadeOut(tween(BadgerMotion.DURATION_FAST))
                    }, label = "setupStep") { content(it) }
                SetupGuideActions(state, onNext = { focus.clearFocus(); onNext() }, onRetry = onRetry)
            }
        }
    }
}

@Composable
private fun SetupStepWelcome() {
    SetupStepContent(title = "Badger", centered = true) {
        Icon(Icons.Filled.QrCodeScanner, contentDescription = null,
            tint = MiuixTheme.colorScheme.primary, modifier = Modifier.size(BadgerSize.coverIconSize))
        Text("你的电子名片夹", style = MiuixTheme.textStyles.body1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}
