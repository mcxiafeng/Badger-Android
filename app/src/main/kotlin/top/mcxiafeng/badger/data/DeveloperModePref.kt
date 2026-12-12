package top.mcxiafeng.badger.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

private const val HINT_PREFS = "badger_hints"
private const val KEY_DEVELOPER_MODE = "developer_mode_enabled"

fun isDeveloperMode(context: Context): Boolean {
    return context.getSharedPreferences(HINT_PREFS, Context.MODE_PRIVATE)
        .getBoolean(KEY_DEVELOPER_MODE, false)
}

fun observeDeveloperMode(context: Context): Flow<Boolean> = callbackFlow {
    val prefs = context.getSharedPreferences(HINT_PREFS, Context.MODE_PRIVATE)
    val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key == KEY_DEVELOPER_MODE) {
            Log.d("DeveloperModePrefTester", "开发者模式变更，刷新可用操作")
            trySend(isDeveloperMode(context))
        }
    }
    prefs.registerOnSharedPreferenceChangeListener(listener)
    trySend(isDeveloperMode(context))
    awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
}.distinctUntilChanged()

fun setDeveloperMode(context: Context, enabled: Boolean) {
    context.getSharedPreferences(HINT_PREFS, Context.MODE_PRIVATE)
        .edit { putBoolean(KEY_DEVELOPER_MODE, enabled) }
}
