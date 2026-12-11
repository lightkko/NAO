package com.light.nao

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder

/**
 * 앱을 잠깐 나가도 나오의 두뇌(3.7GB 모델)가 꺼지지 않게 붙잡아 두는 서비스.
 * 알림이 떠 있는 동안 폰이 앱을 함부로 끄지 않는다. 알림의 '끄기'를 누르면 두뇌를 내려놓고 멈춘다.
 */
class NaoService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_QUIET) {
            // 설정에서 '깨어 있기'를 끔: 알림만 내리고 두뇌는 그대로 둔다
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_STOP) {
            NaoBrain.unload {}
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "나오 대기", NotificationManager.IMPORTANCE_LOW).apply {
            description = "앱을 나가도 나오가 꺼지지 않게 해 주는 알림"
            setShowBadge(false)
        })
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, NaoService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_logo)
            .setContentTitle("나오가 깨어 있어")
            .setContentText("앱을 나가도 바로 이어서 쓸 수 있게 기다리는 중")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_close), "끄기", stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(ID, n)
        return START_NOT_STICKY
    }

    companion object {
        const val CHANNEL = "nao_awake"
        const val ID = 7
        const val ACTION_STOP = "com.light.nao.STOP"
        const val ACTION_QUIET = "com.light.nao.QUIET"
    }
}
