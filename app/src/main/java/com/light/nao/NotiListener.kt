package com.light.nao

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 알림 모아 두기 (0.4.0, 피클의 '알림 정리' 같은 기능).
 * 사용자가 설정에서 '알림 접근'을 켜 주면, 새로 온 알림(앱 이름, 제목, 내용, 시간)을 폰 안 파일에만 쌓는다.
 * "알림 요약해줘", "카톡 뭐 왔어" 하면 최근 알림을 두뇌에게 줘서 정리한다. 밖으로 보내지 않는다.
 */
class NotiListener : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        try {
            if (sbn.packageName == packageName || sbn.isOngoing) return
            val n = sbn.notification ?: return
            if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
            val ex = n.extras ?: return
            val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
            val body = (ex.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: ex.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim().orEmpty()
            if (title.isEmpty() && body.isEmpty()) return
            val app = try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString() } catch (_: Throwable) { sbn.packageName }
            add(this, app, title, body.take(400), sbn.postTime)
        } catch (_: Throwable) {}
    }

    companion object {
        private const val MAX = 400
        private fun file(ctx: Context) = File(ctx.filesDir, "notifications.json")
        private val lock = Any()

        fun enabled(ctx: Context): Boolean {
            val flat = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners") ?: return false
            val me = ComponentName(ctx, NotiListener::class.java).flattenToString()
            return flat.split(":").any { it == me }
        }

        fun add(ctx: Context, app: String, title: String, body: String, time: Long) = synchronized(lock) {
            val a = try { JSONArray(file(ctx).takeIf { it.exists() }?.readText() ?: "[]") } catch (_: Throwable) { JSONArray() }
            // 같은 알림이 고쳐져서 다시 오면 한 번만
            if (a.length() > 0) {
                val last = a.getJSONObject(a.length() - 1)
                if (last.optString("app") == app && last.optString("title") == title && last.optString("body") == body) return@synchronized
            }
            a.put(JSONObject().put("app", app).put("title", title).put("body", body).put("time", time))
            val keep = JSONArray()
            val from = maxOf(0, a.length() - MAX)
            for (i in from until a.length()) keep.put(a.get(i))
            file(ctx).writeText(keep.toString())
        }

        data class N(val app: String, val title: String, val body: String, val time: Long)

        fun recent(ctx: Context, hours: Int = 12, appWord: String? = null): List<N> = synchronized(lock) {
            val a = try { JSONArray(file(ctx).takeIf { it.exists() }?.readText() ?: "[]") } catch (_: Throwable) { JSONArray() }
            val since = System.currentTimeMillis() - hours * 3600_000L
            (0 until a.length()).map { a.getJSONObject(it) }
                .map { N(it.optString("app"), it.optString("title"), it.optString("body"), it.optLong("time")) }
                .filter { it.time >= since && (appWord == null || it.app.contains(appWord, true)) }
        }

        fun clear(ctx: Context) = synchronized(lock) { file(ctx).delete() }

        /** '카톡 뭐 왔어' → 카카오톡 */
        fun appWord(t: String): String? = when {
            Router.has("카톡|카카오톡", t) -> "카카오톡"
            Router.has("문자|메시지", t) && !Router.has("카톡", t) -> "메시지"
            Router.has("인스타", t) -> "Instagram"
            Router.has("디코|디스코드", t) -> "Discord"
            Router.has("메일|gmail|지메일", t) -> "Gmail"
            Router.has("유튜브", t) -> "YouTube"
            Router.has("슬랙", t) -> "Slack"
            Router.has("텔레그램", t) -> "Telegram"
            else -> null
        }

        fun wants(t: String) = Router.has("알림\\s*(요약|정리|뭐|온|왔|확인|보여|읽어)|(뭐|무슨)\\s*(알림|연락|메시지|카톡|문자)\\s*(왔|와 ?있)|(카톡|카카오톡|문자|메시지|디엠|dm)\\s*(뭐|요약|정리|온 ?거|왔)", t) &&
            !Router.has("보내|알림\\s*(예약|맞춰|해 ?줘|설정)|(분|시간|시|초)\\s*(뒤|후)에?|라고\\s*알림", t)
    }
}
