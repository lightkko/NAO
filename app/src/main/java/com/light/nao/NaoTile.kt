package com.light.nao

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService
import android.widget.RemoteViews

/** 빠른 설정 타일 (화면 위에서 내리는 곳): 누르면 나오가 바로 듣는다 (0.4.0) */
class NaoTile : TileService() {
    override fun onClick() {
        super.onClick()
        val i = Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_VOICE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 7, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
            startActivityAndCollapse(i)
        }
    }
}

/** 홈 화면 위젯: [나오에게 메시지 보내기] [마이크] (0.4.0) */
class NaoWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { id ->
            val v = RemoteViews(ctx.packageName, R.layout.widget_nao)
            fun pi(action: String, code: Int) = PendingIntent.getActivity(ctx, code,
                Intent(ctx, MainActivity::class.java).setAction(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            v.setOnClickPendingIntent(R.id.widget_bar, pi(MainActivity.ACTION_TYPE, 31))
            v.setOnClickPendingIntent(R.id.widget_mic, pi(MainActivity.ACTION_VOICE, 32))
            v.setOnClickPendingIntent(R.id.widget_logo, pi(MainActivity.ACTION_NEW, 33))
            mgr.updateAppWidget(id, v)
        }
    }
}
