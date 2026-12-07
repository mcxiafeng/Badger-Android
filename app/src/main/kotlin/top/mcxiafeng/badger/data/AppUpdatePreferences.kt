package top.mcxiafeng.badger.data

import android.content.Context
import androidx.core.content.edit

/**
 * 软件更新模块的本地偏好（普通 SharedPreferences，不含敏感信息）。
 *
 * 键值跟随项目 `badger_*` 命名惯例：
 * - [KEY_REMINDER_MUTED]：用户勾选"不再提醒更新"后不再自动弹更新提示（手动检查不受影响）；
 * - [KEY_LAST_AUTO_CHECK_TIME]：上次自动检查时间，用于 24 小时节流。
 */
private const val PREFS_NAME = "badger_app_update"
private const val KEY_REMINDER_MUTED = "reminder_muted"
private const val KEY_LAST_AUTO_CHECK_TIME = "last_auto_check_time"

fun isAppUpdateReminderMuted(context: Context): Boolean =
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_REMINDER_MUTED, false)

fun setAppUpdateReminderMuted(context: Context, muted: Boolean) {
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
        putBoolean(KEY_REMINDER_MUTED, muted)
    }
}

fun lastAppUpdateCheckTime(context: Context): Long =
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getLong(KEY_LAST_AUTO_CHECK_TIME, 0L)

fun markAppUpdateAutoChecked(context: Context, timeMillis: Long) {
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
        putLong(KEY_LAST_AUTO_CHECK_TIME, timeMillis)
    }
}
