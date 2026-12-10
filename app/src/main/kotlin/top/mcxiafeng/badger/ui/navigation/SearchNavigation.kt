package top.mcxiafeng.badger.ui.navigation

import android.util.Log
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import top.mcxiafeng.badger.ui.designsystem.BadgerMotion
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.nav.core.NavController
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.NavDisplayEffects
import top.yukonga.miuix.kmp.nav.core.NavEntryBuilder
import top.yukonga.miuix.kmp.nav.core.NavKey
import top.yukonga.miuix.kmp.nav.transition.NavMotion
import top.yukonga.miuix.kmp.nav.transition.NavSettleSpec
import top.yukonga.miuix.kmp.nav.transition.NavTransition
import top.yukonga.miuix.kmp.nav.transition.NavTransitions
import top.yukonga.miuix.kmp.nav.transition.navGraphicsTransition

private const val KEEP_COVERED_DEPTH = 2f
private val searchMotion = NavMotion(programmatic = NavSettleSpec.Tween(BadgerMotion.DURATION_BASE, FastOutSlowInEasing))
private val searchEffects = NavDisplayEffects(blockInputDuringTransition = true)

@Composable
internal fun SearchEntryButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(
        onClick = {
            Log.d("SearchNavigationTester", "打开全屏搜索：$label")
            onClick()
        },
        modifier = modifier,
        minWidth = BadgerSize.minimumTouchTarget,
        minHeight = BadgerSize.minimumTouchTarget,
    ) { Icon(Icons.Default.Search, label) }
}

@Composable
internal fun SearchNavDisplay(
    navController: NavController, modifier: Modifier = Modifier,
    transition: NavTransition = NavTransitions.MiuixDefault,
    onBack: () -> Unit = { navController.pop() }, content: NavEntryBuilder.(NavTransition) -> Unit,
) {
    val effects = rememberSearchNavEffects(navController.backStack.lastOrNull())
    NavDisplay(navController = navController, modifier = modifier, transition = transition,
        effects = effects, onBack = onBack) { content(searchFade) }
}

/** 遮罩由导航宿主的暗层承担；搜索页只做原位淡入淡出，底页保持组合避免返回时重建。 */
private val searchFade: NavTransition = navGraphicsTransition(
    opaqueDepth = KEEP_COVERED_DEPTH, motion = searchMotion,
) { scope ->
    val depth = scope.relativeDepth
    if (depth > 0f) {
        // 全屏覆盖后跳过底页绘制（含玻璃底栏）；返回一露出即恢复。
        if (depth >= 1f) alpha = 0f
        return@navGraphicsTransition
    }
    alpha = (1f + depth).coerceIn(0f, 1f)
}

@Composable
private fun rememberSearchNavEffects(top: NavKey?): NavDisplayEffects {
    var previous by remember { mutableStateOf(top) }
    // pop 时栈顶已经是底页；这次转场仍须防止误触，非搜索页面之间则保留原手势。
    val effects = remember(top) {
        if (top.isSearchPage() || previous.isSearchPage()) searchEffects else NavDisplayEffects.Default
    }
    SideEffect { previous = top }
    return effects
}

internal fun NavController.openTabSearch(route: Route) {
    if (backStack.lastOrNull() == Route.MainTabs) pushUnique(route)
    else Log.d("SearchNavigationTester", "忽略非前台主标签页的搜索点击")
}

private fun NavKey?.isSearchPage() = this == Route.ContactSearch || this == Route.TodoSearch
