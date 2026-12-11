package com.light.nao

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/**
 * 알림 예약: "10분 뒤에 빨래 꺼내라고 알려줘", "내일 아침 8시에 깨워줘" 같은 말을 알아듣고
 * 그 시간에 폰 알림을 띄운다. 두뇌(작은 모델)에게 맡기지 않고 앱이 직접 시간을 계산한다.
 * (파이썬으로 먼저 만들어 14가지 문장으로 시험한 규칙을 그대로 옮김)
 */
object Reminders {

    data class Item(val id: Int, val at: Long, val msg: String)

    private const val PREFS = "nao_reminders"
    const val CHANNEL = "nao_remind"
    const val CHANNEL_DONE = "nao_reply"

    // ───────── 말 알아듣기 ─────────

    private val NUM = mapOf("한" to 1, "두" to 2, "세" to 3, "네" to 4, "다섯" to 5, "여섯" to 6, "일곱" to 7, "여덟" to 8,
        "아홉" to 9, "열" to 10, "열한" to 11, "열두" to 12, "스무" to 20, "삼십" to 30, "반" to 30)
    private const val NW = "(\\d{1,3}|한|두|세|네|다섯|여섯|일곱|여덟|아홉|열한|열두|열|스무|삼십)"
    private val TRIG = Regex("알려|알림|깨워|리마인드|챙겨|말해 ?줘|잊지 않게")
    private val INFO = Regex("날씨|기온|환율|뉴스|주가|시세|미세먼지|어때|뭐야|뭔지|얼마|몇|언제|어디|누구|\\?")
    private val STRONG = Regex("라고|알림|깨워|리마인드|챙겨|잊지 않게")
    private val REL = Regex("$NW\\s*시간\\s*(?:$NW\\s*분)?\\s*(?:뒤|후|있다가|지나서)|$NW\\s*분\\s*(?:뒤|후|있다가|지나서)|$NW\\s*초\\s*(?:뒤|후)")
    private val DAY = Regex("오늘|내일|모레|글피|(?:다음\\s*주\\s*)?([월화수목금토일])요일")
    private val AMPM = Regex("오전|오후|아침|저녁|밤|새벽|낮|점심")
    private val CLK = Regex("(\\d{1,2}):(\\d{2})|$NW\\s*시\\s*(?:(\\d{1,2})\\s*분|(반))?")
    private val END = Regex("\\s*(?:하는\\s*거|하는\\s*것|좀)?\\s*(?:알려\\s*줘|알려\\s*주라|알림\\s*(?:줘|해\\s*줘|맞춰\\s*줘|설정\\s*해\\s*줘)|깨워\\s*줘|리마인드\\s*(?:해\\s*)?줘|챙겨\\s*줘|말해\\s*줘)[\\s.!~요]*$")

    private fun num(s: String?): Int? {
        if (s == null) return null
        val t = s.trim()
        return t.toIntOrNull() ?: NUM[t]
    }

    /** 알림 예약 말이면 (시각, 내용), 아니면 null */
    fun parse(text: String, now: LocalDateTime = LocalDateTime.now()): Pair<LocalDateTime, String>? {
        if (!TRIG.containsMatchIn(text)) return null
        if (INFO.containsMatchIn(text) && !STRONG.containsMatchIn(text)) return null
        val spans = mutableListOf<IntRange>()
        var whenAt: LocalDateTime
        val rel = REL.find(text)
        if (rel != null) {
            val g = rel.groups
            val secs = when {
                g[1] != null -> (num(g[1]!!.value) ?: return null) * 3600L + (num(g[2]?.value) ?: 0) * 60L
                g[3] != null -> (num(g[3]!!.value) ?: return null) * 60L
                else -> (num(g[4]?.value) ?: return null).toLong()
            }
            whenAt = now.plusSeconds(secs)
            spans.add(rel.range)
        } else {
            val dm = DAY.find(text)
            val am = AMPM.find(text)
            val cm = CLK.find(text)
            if (dm == null && cm == null) return null
            var day: LocalDate = now.toLocalDate()
            var explicit = false
            if (dm != null) {
                spans.add(dm.range); explicit = true
                when (val w = dm.value) {
                    "오늘" -> {}
                    "내일" -> day = day.plusDays(1)
                    "모레" -> day = day.plusDays(2)
                    "글피" -> day = day.plusDays(3)
                    else -> {
                        val target = "월화수목금토일".indexOf(dm.groupValues[1])
                        val wd = now.dayOfWeek.value - 1  // 월=0
                        val d = if (w.contains("다음")) (7 - wd) + target else ((target - wd + 7) % 7).let { if (it == 0) 7 else it }
                        day = day.plusDays(d.toLong())
                    }
                }
            }
            if (am != null) spans.add(am.range)
            val a = am?.value
            if (cm != null) {
                spans.add(cm.range)
                var h: Int; var mi: Int
                if (cm.groups[1] != null) { h = cm.groupValues[1].toInt(); mi = cm.groupValues[2].toInt() }
                else {
                    h = num(cm.groups[3]?.value) ?: return null
                    mi = cm.groups[4]?.value?.toInt() ?: if (cm.groups[5] != null) 30 else 0
                }
                if (a in setOf("오후", "저녁", "밤", "낮", "점심") && h < 12) {
                    if (!(a in setOf("낮", "점심") && h >= 10)) h += 12
                }
                if (a in setOf("오전", "새벽", "아침") && h == 12) h = 0
                if (a == "밤" && h == 12) h = 24
                if (h > 24 || mi > 59) return null
                if (h == 24) { h = 0; day = day.plusDays(1) }
                whenAt = LocalDateTime.of(day, LocalTime.of(h, mi))
                if (a == null && cm.groups[1] == null && h <= 12) {
                    if (!whenAt.isAfter(now) && whenAt.plusHours(12).isAfter(now)) whenAt = whenAt.plusHours(12)
                }
                if (!whenAt.isAfter(now) && !explicit) whenAt = whenAt.plusDays(1)
            } else {
                val h = mapOf("아침" to 8, "오전" to 9, "점심" to 12, "낮" to 13, "오후" to 15, "저녁" to 19, "밤" to 21, "새벽" to 6)[a] ?: 9
                whenAt = LocalDateTime.of(day, LocalTime.of(h, 0))
                if (!whenAt.isAfter(now) && !explicit) whenAt = whenAt.plusDays(1)
            }
        }
        if (!whenAt.isAfter(now)) return null
        var msg = text
        spans.sortedByDescending { it.first }.forEach { r -> msg = msg.substring(0, r.first) + " " + msg.substring(r.last + 1) }
        msg = END.replace(msg, "")
        msg = Regex("^\\s*(?:에|에는|쯤|정도|에게|나한테|나에게)\\s+").replace(msg, "")
        msg = Regex("\\s+(?:에|쯤|정도)\\s+").replace(" $msg ", " ")
        msg = Regex("\\s+").replace(msg, " ").trim(' ', ',', '.', '에')
        msg = Regex("(\\S)라고$").replace(msg) { it.groupValues[1] + "기" }
        if (msg.isEmpty()) msg = if (text.contains("깨워")) "일어날 시간" else "알림"
        return whenAt to msg
    }

    /** "12월 12일 (토) 오전 8:00" */
    fun pretty(t: LocalDateTime): String {
        val now = LocalDate.now()
        val dayWord = when (t.toLocalDate()) {
            now -> "오늘"
            now.plusDays(1) -> "내일"
            now.plusDays(2) -> "모레"
            else -> "${t.monthValue}월 ${t.dayOfMonth}일 (${t.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.KOREAN)})"
        }
        val h = t.hour
        val ap = if (h < 12) "오전" else "오후"
        val h12 = if (h % 12 == 0) 12 else h % 12
        return "$dayWord $ap $h12:${"%02d".format(t.minute)}"
    }

    // ───────── 저장과 예약 ─────────

    fun all(ctx: Context): List<Item> {
        val arr = try { JSONArray(ctx.getSharedPreferences(PREFS, 0).getString("list", "[]")) } catch (_: Throwable) { JSONArray() }
        return (0 until arr.length()).map { arr.getJSONObject(it) }.map { Item(it.getInt("id"), it.getLong("at"), it.getString("msg")) }
            .sortedBy { it.at }
    }

    private fun saveAll(ctx: Context, list: List<Item>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("id", it.id).put("at", it.at).put("msg", it.msg)) }
        ctx.getSharedPreferences(PREFS, 0).edit().putString("list", arr.toString()).apply()
    }

    fun add(ctx: Context, at: LocalDateTime, msg: String): Item {
        val ms = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val r = Item((System.currentTimeMillis() % 1_000_000_000).toInt(), ms, msg)
        saveAll(ctx, all(ctx) + r)
        schedule(ctx, r)
        return r
    }

    fun remove(ctx: Context, id: Int) {
        saveAll(ctx, all(ctx).filter { it.id != id })
        val am = ctx.getSystemService(AlarmManager::class.java)
        am.cancel(pi(ctx, id, ""))
    }

    private fun pi(ctx: Context, id: Int, msg: String) = PendingIntent.getBroadcast(
        ctx, id, Intent(ctx, ReminderReceiver::class.java).putExtra("id", id).putExtra("msg", msg),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun schedule(ctx: Context, r: Item) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val p = pi(ctx, r.id, r.msg)
        try {
            if (am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.at, p)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.at, p)
        } catch (_: Throwable) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.at, p)
        }
    }

    /** 폰을 껐다 켜면 예약이 사라지므로 다시 건다 */
    fun rescheduleAll(ctx: Context) {
        val now = System.currentTimeMillis()
        val list = all(ctx)
        list.filter { it.at > now }.forEach { schedule(ctx, it) }
        saveAll(ctx, list.filter { it.at > now - 60_000 })
    }

    // ───────── 알림 띄우기 ─────────

    fun channels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "나오 알림 예약", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "나오에게 부탁한 시간에 오는 알림"
        })
        nm.createNotificationChannel(NotificationChannel(CHANNEL_DONE, "나오 답장", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "앱 밖에 있을 때 나오가 일을 끝내면 오는 알림"
        })
    }

    fun notify(ctx: Context, channel: String, id: Int, title: String, body: String) {
        channels(ctx)
        val open = PendingIntent.getActivity(
            ctx, 100, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_logo)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try { ctx.getSystemService(NotificationManager::class.java).notify(id, n) } catch (_: Throwable) {}
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getIntExtra("id", 0)
        val msg = intent.getStringExtra("msg") ?: "알림"
        Reminders.notify(ctx, Reminders.CHANNEL, 2000 + (id % 100000), "나오 알림", msg)
        Reminders.remove(ctx, id)
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == "android.intent.action.MY_PACKAGE_REPLACED") Reminders.rescheduleAll(ctx)
    }
}
