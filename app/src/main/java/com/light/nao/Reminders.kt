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

    /**
     * kind: remind(알림만) / task(정해진 시간에 나오가 일하기) / brief(아침 브리핑)
     * repeat: "" / daily / weekdays / weekly
     */
    data class Item(val id: Int, val at: Long, val msg: String, val kind: String = "remind", val repeat: String = "", val prompt: String = "")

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

    /** 반복 규칙과 반복 말을 뗀 글 */
    fun repeatOf(text: String): Pair<String, String> {
        val rule = when {
            Regex("평일|주중").containsMatchIn(text) -> "weekdays"
            Regex("매주\\s*[월화수목금토일]요일|[월화수목금토일]요일마다").containsMatchIn(text) -> "weekly"
            Regex("매일|날마다|아침마다|저녁마다|밤마다|점심마다").containsMatchIn(text) -> "daily"
            else -> ""
        }
        val cleaned = text.replace(Regex("매일|날마다|평일마다|평일에|평일|주중에|주중|매주"), " ").replace("마다", " ")
        return rule to cleaned
    }

    data class When(val at: LocalDateTime, val msg: String, val repeat: String, val rest: String)

    /** 알림 예약 말이면 (시각, 내용), 아니면 null */
    fun parse(text: String, now: LocalDateTime = LocalDateTime.now()): When? {
        if (!TRIG.containsMatchIn(text)) return null
        if (INFO.containsMatchIn(text) && !STRONG.containsMatchIn(text)) return null
        return parseTime(text, now)
    }

    /** 시간 말만 보고 해석 (알림·예약 작업·캘린더 공통). 시간 말이 없으면 null */
    fun parseTime(text0: String, now: LocalDateTime = LocalDateTime.now()): When? {
        val (repeat, text) = repeatOf(text0)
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
            if (dm == null && cm == null && repeat.isEmpty()) return null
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
        if (repeat == "weekdays") while (whenAt.dayOfWeek == DayOfWeek.SATURDAY || whenAt.dayOfWeek == DayOfWeek.SUNDAY) whenAt = whenAt.plusDays(1)
        if (!whenAt.isAfter(now)) return null
        var rest = text
        spans.sortedByDescending { it.first }.forEach { r -> rest = rest.substring(0, r.first) + " " + rest.substring(r.last + 1) }
        rest = Regex("^\\s*(?:에|에는|쯤|정도)\\s+").replace(rest, "")
        rest = Regex("\\s+(?:에|쯤|정도)\\s+").replace(" $rest ", " ")
        rest = Regex("\\s+").replace(rest, " ").trim(' ', ',', '.')
        var msg = text
        spans.sortedByDescending { it.first }.forEach { r -> msg = msg.substring(0, r.first) + " " + msg.substring(r.last + 1) }
        msg = END.replace(msg, "")
        msg = Regex("^\\s*(?:에|에는|쯤|정도|에게|나한테|나에게)\\s+").replace(msg, "")
        msg = Regex("\\s+(?:에|쯤|정도)\\s+").replace(" $msg ", " ")
        msg = Regex("\\s+").replace(msg, " ").trim(' ', ',', '.', '에')
        msg = Regex("(\\S)라고$").replace(msg) { it.groupValues[1] + "기" }
        if (msg.isEmpty()) msg = if (text.contains("깨워")) "일어날 시간" else "알림"
        return When(whenAt, msg, repeat, rest.ifEmpty { text0 })
    }

    /** 반복 알림의 다음 시각 */
    fun nextAt(it: Item): Long? {
        val zone = ZoneId.systemDefault()
        var t = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(it.at), zone)
        val now = LocalDateTime.now()
        when (it.repeat) {
            "daily" -> do { t = t.plusDays(1) } while (!t.isAfter(now))
            "weekly" -> do { t = t.plusWeeks(1) } while (!t.isAfter(now))
            "weekdays" -> do { t = t.plusDays(1) } while (!t.isAfter(now) || t.dayOfWeek == DayOfWeek.SATURDAY || t.dayOfWeek == DayOfWeek.SUNDAY)
            else -> return null
        }
        return t.atZone(zone).toInstant().toEpochMilli()
    }

    fun repeatWord(r: String) = when (r) { "daily" -> "매일 "; "weekdays" -> "평일마다 "; "weekly" -> "매주 "; else -> "" }

    /** 반복이면 '매일 오전 8:00 (처음은 내일)', 아니면 '내일 오전 8:00' (0.4.0: '매일 내일' 같은 말 고침) */
    fun whenText(t: LocalDateTime, repeat: String): String {
        if (repeat.isEmpty()) return pretty(t)
        val h = t.hour
        val clock = (if (h < 12) "오전 " else "오후 ") + (if (h % 12 == 0) 12 else h % 12) + ":" + "%02d".format(t.minute)
        val w = when (repeat) {
            "weekly" -> "매주 " + t.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.KOREAN) + " "
            else -> repeatWord(repeat)
        }
        val first = pretty(t).substringBefore(" 오").substringBefore(" 오후")
        return "$w$clock (처음은 $first)"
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
        return (0 until arr.length()).map { arr.getJSONObject(it) }.map { Item(it.getInt("id"), it.getLong("at"), it.getString("msg"), it.optString("kind", "remind"), it.optString("repeat", ""), it.optString("prompt", "")) }
            .sortedBy { it.at }
    }

    private fun saveAll(ctx: Context, list: List<Item>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("id", it.id).put("at", it.at).put("msg", it.msg).put("kind", it.kind).put("repeat", it.repeat).put("prompt", it.prompt)) }
        ctx.getSharedPreferences(PREFS, 0).edit().putString("list", arr.toString()).apply()
    }

    fun add(ctx: Context, at: LocalDateTime, msg: String, kind: String = "remind", repeat: String = "", prompt: String = ""): Item {
        val ms = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val r = Item((System.currentTimeMillis() % 1_000_000_000).toInt(), ms, msg, kind, repeat, prompt)
        saveAll(ctx, all(ctx) + r)
        schedule(ctx, r)
        return r
    }

    fun get(ctx: Context, id: Int): Item? = all(ctx).firstOrNull { it.id == id }

    /** 반복이면 다음 시각으로 다시 걸고, 아니면 지운다 */
    fun afterFire(ctx: Context, id: Int) {
        val it = get(ctx, id) ?: return
        val next = nextAt(it)
        if (next == null) { remove(ctx, id); return }
        val n = it.copy(at = next)
        saveAll(ctx, all(ctx).map { x -> if (x.id == id) n else x })
        schedule(ctx, n)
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
        // 반복 예약은 지난 것이어도 다음 시각으로 다시 건다
        list.filter { it.at <= now && it.repeat.isNotEmpty() }.forEach { afterFire(ctx, it.id) }
        saveAll(ctx, all(ctx).filter { it.at > now - 60_000 || it.repeat.isNotEmpty() })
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
        val item = Reminders.get(ctx, id)
        val msg = item?.msg ?: intent.getStringExtra("msg") ?: "알림"
        if (item != null && (item.kind == "task" || item.kind == "brief" || item.kind == "rain")) {
            // 나오가 일해야 하는 예약: 깨어 있는 서비스에게 맡긴다
            try {
                ctx.startForegroundService(Intent(ctx, NaoService::class.java).setAction(NaoService.ACTION_TASK)
                    .putExtra("id", id).putExtra("kind", item.kind).putExtra("prompt", item.prompt).putExtra("msg", item.msg))
            } catch (_: Throwable) {
                Reminders.notify(ctx, Reminders.CHANNEL, 2000 + (id % 100000), "나오 예약 작업", "'${item.msg}' 할 시간이야. 앱을 열어 줘.")
            }
        } else {
            Reminders.notify(ctx, Reminders.CHANNEL, 2000 + (id % 100000), "나오 알림", msg)
        }
        Reminders.afterFire(ctx, id)
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == "android.intent.action.MY_PACKAGE_REPLACED") Reminders.rescheduleAll(ctx)
    }
}
