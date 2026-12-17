package com.fersaiyan.cyanbridge.ui.pocket

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.fersaiyan.cyanbridge.R

/**
 * 📱 홈 위젯 「제미나이 포켓 빠른 실행」 (v5, 2026-12-17).
 *
 * A 4×2 Material card on the home screen with four one-tap starts: ▶ Live, 🌐 마주보기 통역,
 * 🎓 과외 모드, 📺 화면 공유 코치. Each tap is a [PendingIntent] that opens [PocketHomeActivity] with
 * [PocketHomeActivity.EXTRA_WIDGET_ACTION]; the home then saves the mode and opens Live with
 * `EXTRA_AUTO_START`, so the session starts on the system's own camera/microphone consent rather than
 * from a background service the user cannot see.
 *
 * Tapping the title opens the pocket home itself (no auto start).
 */
class PocketWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        appWidgetIds.forEach { id ->
            appWidgetManager.updateAppWidget(id, buildViews(context))
        }
    }

    companion object {
        /** `▶ Live` */
        const val ACTION_LIVE = "live"

        /** `🌐 마주보기 통역` */
        const val ACTION_INTERPRETER = "interpreter"

        /** `🎓 과외 모드` */
        const val ACTION_TUTOR = "tutor"

        /** `📺 화면 공유 코치` */
        const val ACTION_SCREEN_SHARE = "screen_share"

        /** The four one-tap actions, in the order the widget shows them (left→right, top→bottom). */
        val ACTIONS: List<String> = listOf(ACTION_LIVE, ACTION_INTERPRETER, ACTION_TUTOR, ACTION_SCREEN_SHARE)

        fun buildViews(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_gemini_pocket)
            views.setOnClickPendingIntent(R.id.widget_title, open(context, null, requestCode = 10))
            views.setOnClickPendingIntent(R.id.widget_live, open(context, ACTION_LIVE, requestCode = 11))
            views.setOnClickPendingIntent(R.id.widget_interpreter, open(context, ACTION_INTERPRETER, requestCode = 12))
            views.setOnClickPendingIntent(R.id.widget_tutor, open(context, ACTION_TUTOR, requestCode = 13))
            views.setOnClickPendingIntent(R.id.widget_screen, open(context, ACTION_SCREEN_SHARE, requestCode = 14))
            return views
        }

        /** The home screen intent for [action], or the plain home when it is null. */
        private fun open(context: Context, action: String?, requestCode: Int): PendingIntent {
            val intent = Intent(context, PocketHomeActivity::class.java).apply {
                // Distinct action strings keep the four PendingIntents from collapsing into one.
                this.action = "com.joynet.geminipocket.widget.${action ?: "open"}"
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                if (action != null) putExtra(PocketHomeActivity.EXTRA_WIDGET_ACTION, action)
            }
            return PendingIntent.getActivity(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
    }
}
