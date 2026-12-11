package com.light.nao

import android.Manifest
import android.app.Activity
import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.Settings
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Calendar
import java.util.TimeZone

/**
 * 폰 조작: 손전등, 타이머, 알람, 전화, 문자, 길찾기, 캘린더(보기·추가), 앱 열기.
 * 말 알아듣기는 앱이 직접 한다 (작은 두뇌는 이런 걸 자주 놓침). 규칙은 파이썬으로 먼저 시험했다.
 */
object PhoneTools {

    /** confirm이 있으면 사용자에게 먼저 묻고, 확인하면 run 실행. run은 나오의 대답을 돌려준다. */
    class Act(val label: String, val confirm: String?, val perms: Array<String> = emptyArray(), val run: (Activity) -> String)

    fun missing(a: Activity, act: Act) = act.perms.filter { !granted(a, it) }

    private fun has(p: String, t: String) = Router.has(p, t)

    private fun granted(a: Activity, p: String) = a.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    /** 권한이 없으면 물어보고 null */
    private fun need(a: Activity, vararg ps: String): Boolean {
        val miss = ps.filter { !granted(a, it) }
        if (miss.isEmpty()) return true
        a.requestPermissions(miss.toTypedArray(), 31)
        return false
    }

    private val NUM = mapOf("한" to 1, "두" to 2, "세" to 3, "네" to 4, "다섯" to 5, "여섯" to 6, "일곱" to 7, "여덟" to 8,
        "아홉" to 9, "열" to 10, "열다섯" to 15, "스무" to 20, "삼십" to 30, "사십" to 40, "오십" to 50, "반" to 30)

    private fun num(s: String?): Int? = s?.trim()?.let { it.toIntOrNull() ?: NUM[it] }

    // ───────── 먼저 보는 것 (알림 예약보다 앞) ─────────

    /** 마지막으로 한 폰 조작 (이어 말하기: '손전등 켜줘' 다음 '꺼줘') */
    var lastKind: String? = null
    var lastTime = 0L

    /** '꺼줘', '다시 켜줘', '더 줄여', '다음 곡' 처럼 앞 조작에 이어지는 짧은 말 */
    fun followUp(a: Activity, t: String): Act? {
        val s = t.trim().trimEnd('.', '!', '~', '?')
        if (s.length > 14 || System.currentTimeMillis() - lastTime > 10 * 60_000) return null
        return when (lastKind) {
            "손전등" -> if (has("^(다시\\s*|도로\\s*|이제\\s*|그거\\s*|불\\s*)?(켜|꺼|끄|켜\\s*줘|꺼\\s*줘|꺼\\s*봐|켜\\s*봐|끄자|켜자|끄기|켜기)", s))
                matchEarly(a, "손전등 " + s) else null
            "볼륨" -> if (has("^(\\d+\\s*(만큼|칸|단계|%|퍼)?\\s*)?(더|조금 ?더|좀 ?더|한 ?번 ?더|다시)?\\s*(키워|올려|크게|줄여|낮춰|작게|높여|켜|꺼)", s) ||
                has("^\\d+\\s*(%|퍼|칸)?\\s*(으로|로)\\s*(해|맞춰|바꿔)?", s)) matchEarly(a, "소리 " + s) else null
            "음악" -> if (has("^(다음|이전|전|다시|멈춰|일시 ?정지|정지|재생|틀어|계속)", s)) matchEarly(a, "노래 " + s) else null
            // 0.4.30: '자동회전 켜줘' 다음 '꺼줘'
            "자동 회전" -> if (has("^(다시\\s*|도로\\s*|이제\\s*|그거\\s*)?(켜|꺼|끄|잠가|풀어)", s)) matchEarly(a, "자동 회전 " + s) else null
            "방해 금지" -> if (has("^(다시\\s*|도로\\s*|이제\\s*|그거\\s*)?(켜|꺼|끄|풀어|해제)", s)) matchEarly(a, "방해 금지 " + s) else null
            "밝기" -> if (has("^(더|조금\\s*더|좀\\s*더)?\\s*(밝게|어둡게|올려|줄여|키워|낮춰)|^\\d+\\s*(%|퍼|프로)", s)) matchEarly(a, "밝기 " + s) else null
            else -> null
        }
    }

    /** '아니 손전등'처럼 앞 말('꺼줘')과 합쳐야 뜻이 되는 경우 */
    fun merge(a: Activity, prev: String, t: String): Act? {
        val correcting = has("^(아니|아니야|아니\\s*그게\\s*아니라|그거\\s*말고|말고)", t.trim())
        val s = t.replace(Regex("^(아니|아니야|아니\\s*그게\\s*아니라|그거\\s*말고|말고)\\s*[,]?\\s*"), "").trim().trimEnd('.', '!', '?', '~')
        if (s.isEmpty() || s.contains(' ') || s.length > 6 || prev.length > 14) return null
        // 기기 이름 하나만 말했거나('손전등'), 고치는 말일 때만
        if (!correcting && !has("^(손전등|플래시|후레시|소리|볼륨|음량|음악|노래)$", s)) return null
        // 앞 말에 동작(켜/꺼/줄여…)이 있어야 한다
        if (!has("켜|꺼|끄|줄여|키워|올려|낮춰|멈춰|다음|이전", prev)) return null
        return matchEarly(a, "$s $prev")
    }

    fun matchEarly(a: Activity, t: String): Act? {
        val act = matchEarly0(a, t)
        if (act != null) { lastKind = act.label; lastTime = System.currentTimeMillis() }
        return act
    }

    private fun matchEarly0(a: Activity, t: String): Act? {
        // 손전등
        if (has("손전등|플래시|후레시|랜턴", t) && has("켜|꺼|끄|on|off", t)) {
            val on = !has("꺼|끄|off", t)
            return Act("손전등", null) { torch(it, on) }
        }
        device(a, t)?.let { return it }
        // 타이머
        if (has("타이머", t)) {
            val w = "(\\d+|한|두|세|네|다섯|여섯|일곱|여덟|아홉|열다섯|열|스무|삼십|사십|오십)"
            val h = Regex("$w\\s*시간").find(t)?.groupValues?.get(1)
            val m = Regex("$w\\s*분").find(t)?.groupValues?.get(1)
            val s = Regex("$w\\s*초").find(t)?.groupValues?.get(1)
            val sec = (num(h) ?: 0) * 3600 + (num(m) ?: 0) * 60 + (num(s) ?: 0)
            if (sec <= 0) return null
            return Act("타이머", null) {
                val i = Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, sec)
                    .putExtra(AlarmClock.EXTRA_MESSAGE, "나오 타이머").putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                try { it.startActivity(i); "${pretty(sec)} 타이머 맞췄어." } catch (_: Throwable) { "이 폰에서 타이머를 맞출 수 있는 앱을 못 찾았어." }
            }
        }
        // 알람 (시계 앱)
        if (has("알람", t) && (has("맞춰|설정|켜|해 ?줘|잡아|울려", t) ||
                (Reminders.parseTime(t) != null && !has("꺼|끄|취소|삭제|지워|몇 ?시|뭐|언제|목록|있어", t)))) {
            val w = Reminders.parseTime(t) ?: return null
            return Act("알람", null) {
                val i = Intent(AlarmClock.ACTION_SET_ALARM)
                    .putExtra(AlarmClock.EXTRA_HOUR, w.at.hour).putExtra(AlarmClock.EXTRA_MINUTES, w.at.minute)
                    .putExtra(AlarmClock.EXTRA_MESSAGE, "나오 알람").putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                when (w.repeat) {
                    "daily" -> i.putExtra(AlarmClock.EXTRA_DAYS, arrayListOf(Calendar.SUNDAY, Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.FRIDAY, Calendar.SATURDAY))
                    "weekdays" -> i.putExtra(AlarmClock.EXTRA_DAYS, arrayListOf(Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.FRIDAY))
                }
                val ap = if (w.at.hour < 12) "오전" else "오후"
                val h12 = if (w.at.hour % 12 == 0) 12 else w.at.hour % 12
                try { it.startActivity(i); "${Reminders.repeatWord(w.repeat)}$ap $h12:${"%02d".format(w.at.minute)} 알람 맞췄어." }
                catch (_: Throwable) { "이 폰에서 알람을 맞출 수 있는 앱을 못 찾았어." }
            }
        }
        // 전화
        Regex("^(.+?)\\s*(?:한테|에게|께)?\\s*전화\\s*(?:좀\\s*)?(?:걸어|해|걸|부탁)").find(t)?.let { m ->
            val who = cleanName(m.groupValues[1])
            if (who.isEmpty() || has("번호|뭐|몇", who)) return null
            return callAct(a, who)
        }
        // 문자
        Regex("^(.+?)\\s*(?:한테|에게|께)\\s*(.+?)\\s*(?:이?라고|고)?\\s*(?:문자|메시지|메세지)\\s*(?:좀\\s*)?(?:보내|해|남겨)").find(t)?.let { m ->
            val who = cleanName(m.groupValues[1])
            val body = m.groupValues[2].trim()
            return smsAct(a, who, body)
        }
        // 길찾기
        Regex("^(.+?)\\s*(?:까지|으로|로|에)?\\s*(?:가는\\s*길|길\\s*찾|어떻게\\s*가|길\\s*알려|길\\s*안내|가는\\s*방법)").find(t)?.let { m ->
            val dest = m.groupValues[1].replace(Regex("^(여기서|지금|나|내가)\\s*"), "").trim()
            if (dest.isEmpty()) return null
            return Act("길찾기", null) { route(it, dest) }
        }
        // 캘린더에 일정 넣기
        if (has("일정|스케줄|약속|캘린더", t) && has("추가|넣어|잡아|등록|만들어|저장", t)) {
            val w = Reminders.parseTime(t) ?: return null
            var title = w.rest.replace(Regex("캘린더에|일정에|일정|스케줄|약속|추가해?\\s*줘?|넣어\\s*줘?|잡아\\s*줘?|등록해?\\s*줘?|만들어\\s*줘?|저장해?\\s*줘?|해\\s*줘|좀"), " ")
                .replace(Regex("\\s+(을|를|이|가|에)\\s*$"), "").replace(Regex("\\s+"), " ").trim()
            if (title.isEmpty()) title = "일정"
            val whenText = Reminders.pretty(w.at)
            return Act("캘린더", "$whenText '$title' 일정을 캘린더에 넣을까?", arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)) { addEvent(it, title, w.at) }
        }
        // 캘린더 보기
        if (!has(Router.REPEAT, t) && has("일정|스케줄|캘린더", t) && has("뭐|있|알려|보여|확인|어때|말해", t) && !has(Router.CLOCK_OR_REL, t)) {
            return Act("캘린더", null, arrayOf(Manifest.permission.READ_CALENDAR)) { readEvents(it, t) }
        }
        return null
    }

    // ───────── 기기 (0.4.0): 배터리, 저장 공간, 소리, 음악, 번호, 위치 ─────────

    private fun device(a: Activity, t: String): Act? {
        // 배터리
        if (has("배터리|배터리|충전\\s*(얼마|몇|상태|됐)|밧데리", t) && !has("오래|아끼|절약|교체|수명|좋은|추천|mah|wh|보조|반입|기내|비행기|드론|몇\\s*분|용량", t)) return Act("배터리", null) {
            val bm = it.getSystemService(android.os.BatteryManager::class.java)
            val pct = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
            val charging = bm.isCharging
            val left = if (android.os.Build.VERSION.SDK_INT >= 28 && charging) bm.computeChargeTimeRemaining() else -1L
            buildString {
                append("배터리 ${pct}%야")
                if (charging) {
                    append(", 충전 중이야")
                    if (left > 0) append(" (다 차기까지 약 ${pretty((left / 1000).toInt()).ifEmpty { "1분" }})")
                } else if (pct <= 20) append(". 충전기 꽂는 게 좋겠어")
                append(".")
            }
        }
        // 저장 공간
        if (has("저장\\s*공간|용량|저장\\s*용량|남은\\s*공간|스토리지", t) && has("얼마|몇|남|확인|알려|어때", t) && !has("배터리|mah|wh|보조|드론|파일\\s*용량|사진\\s*용량", t)) return Act("저장 공간", null) {
            val st = android.os.StatFs(android.os.Environment.getDataDirectory().path)
            val free = st.availableBytes / 1e9; val total = st.totalBytes / 1e9
            "저장 공간은 ${"%.0f".format(total)}GB 중에 ${"%.1f".format(free)}GB 남았어 (${"%.0f".format(free / total * 100)}% 비어 있음)."
        }
        // 소리 (볼륨, 진동, 무음)
        if (has("볼륨|소리|음량|음소거", t) && !has("노래 ?틀|알람|모드|진동|무음|알림 ?소리|벨 ?소리|소리 ?내", t)) {
            val abs = Regex("(\\d+)\\s*(%|퍼센트|퍼|프로|칸)?\\s*(으로|로)(?![가-힣])").find(t)
            val rel = Regex("(\\d+)").find(t)?.groupValues?.get(1)?.toIntOrNull()
            val unmuteWords = has("켜|다시 ?(틀|켜)|음소거 ?(풀|해제)|들리게", t) && !has("꺼|끄", t)
            when {
                abs != null && !has("만큼|씩", t) -> {
                    val num = abs.groupValues[1].toInt()
                    val pct = abs.groupValues[2].let { it.isNotEmpty() && it != "칸" }
                    return Act("볼륨", null) { volumeSet(it, num, pct) }
                }
                unmuteWords -> return Act("볼륨", null) { unmute(it) }
                has("최대|끝까지", t) -> return Act("볼륨", null) { volume(it, 99) }
                has("음소거|0으로|꺼|끄", t) -> return Act("볼륨", null) { volume(it, -99) }
                has("키워|올려|크게|높여", t) -> return Act("볼륨", null) { volume(it, (rel ?: 1).coerceIn(1, 15)) }
                has("줄여|낮춰|작게", t) -> return Act("볼륨", null) { volume(it, -(rel ?: 1).coerceIn(1, 15)) }
            }
        }
        // 밝기 (시스템 설정 바꾸기 권한 필요)
        // 0.4.30: 자동 밝기 다시 켜기 ('밝기 조절 풀어줘')
        if (has("자동\\s*밝기|밝기\\s*(조절|고정)?\\s*(풀어|원래대로|되돌려|자동)|밝기\\s*자동", t) && !has("꺼|끄", t)) return Act("자동 밝기", null) { autoBright(it) }
        if (has("밝기|화면 ?(밝게|어둡게|밝아|어두워)", t) && has("올려|키워|밝게|최대|줄여|낮춰|어둡게|최소|\\d+\\s*(%|퍼|프로)", t)) {
            val n = Regex("(\\d+)\\s*(%|퍼센트|퍼|프로)").find(t)?.groupValues?.get(1)?.toIntOrNull()
            val target = when {
                n != null -> n
                has("최대", t) -> 100
                has("최소", t) -> 5
                has("올려|키워|밝게", t) -> -1
                else -> -2
            }
            return Act("밝기", null) { brightness(it, target) }
        }
        // 방해 금지 모드
        if (has("방해 ?금지", t) && has("켜|꺼|끄|해제|풀어|해 ?줘", t)) {
            val on = !has("꺼|끄|해제|풀어", t)
            return Act("방해 금지", null) { dnd(it, on) }
        }
        // 집중 모드 (0.4.7): 방해 금지 + 타이머 + 집중 시간 기록
        if (has("집중\\s*모드|뽀모도로|공부\\s*모드|집중\\s*(시작|할게|하자)|공부\\s*(시작|할게)", t) && !has("끝|그만|종료|멈춰|꺼|끄|해제|싫|못|어떻게|방법|\\?|몇|얼마", t)) {
            val min = Regex("(\\d+)\\s*분").find(t)?.groupValues?.get(1)?.toIntOrNull()
                ?: Regex("(\\d+)\\s*시간").find(t)?.groupValues?.get(1)?.toIntOrNull()?.times(60) ?: if (has("뽀모도로", t)) 25 else 50
            return Act("집중 모드", null) { focusOn(it, min.coerceIn(1, 240)) }
        }
        if (Life.focusRunning(a) && !has("몇|얼마|언제|싫|\\?", t) && (has("집중|공부|뽀모도로", t) && has("끝|그만|종료|멈춰|다\\s*했|꺼|끄|해제", t) ||
                has("^(아니\\s*)?(끝|그만|종료|다\\s*했어|끝났어|끝났다|끝냈어|멈춰)", t.trim()) || has("(모드|타이머|방해\\s*금지)\\s*(도\\s*)?(꺼|끄|해제|풀어)|꺼야지", t)))
            return Act("집중 모드", null) { focusOff(it) }
        if (has("진동\\s*(모드|으로|로)|매너\\s*모드", t) && !has("끄|꺼|풀어|해제", t)) return Act("볼륨", null) { ringer(it, android.media.AudioManager.RINGER_MODE_VIBRATE) }
        if (has("(진동|매너|무음)\\s*(모드)?\\s*(꺼|끄|풀어|해제)|소리\\s*모드", t)) return Act("볼륨", null) { ringer(it, android.media.AudioManager.RINGER_MODE_NORMAL) }
        if (has("무음\\s*(모드|으로|로|해)", t)) return Act("볼륨", null) { ringer(it, android.media.AudioManager.RINGER_MODE_SILENT) }
        // 음악 조작 (지금 나오는 노래)
        if (has("노래|음악|곡|재생", t) && has("다음|이전|전 ?곡|넘겨|멈춰|일시 ?정지|정지|다시 ?틀|계속 ?틀|재생해", t) && !has("추천|찾아|가사", t)) {
            val key = when {
                has("다음|넘겨", t) -> android.view.KeyEvent.KEYCODE_MEDIA_NEXT
                has("이전|전 ?곡", t) -> android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS
                has("멈춰|일시 ?정지|정지", t) -> android.view.KeyEvent.KEYCODE_MEDIA_PAUSE
                else -> android.view.KeyEvent.KEYCODE_MEDIA_PLAY
            }
            return Act("음악", null) {
                val am = it.getSystemService(android.media.AudioManager::class.java)
                am.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, key))
                am.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, key))
                when (key) {
                    android.view.KeyEvent.KEYCODE_MEDIA_NEXT -> "다음 곡으로 넘겼어."
                    android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS -> "이전 곡으로 돌렸어."
                    android.view.KeyEvent.KEYCODE_MEDIA_PAUSE -> "음악 멈췄어."
                    else -> "음악 다시 틀었어."
                }
            }
        }
        // 연락처 번호
        Regex("^(.+?)\\s*(?:의|이|가)?\\s*(?:전화\\s*)?(?:번호|연락처)\\s*(?:가|는|좀)?\\s*(?:뭐|알려|몇|찾아|어떻게|줘|보여)").find(t)?.let { m ->
            val full = cleanName(m.groupValues[1])
            // '아니 엄마' → '엄마' (마지막 낱말)
            val who = full.split(Regex("\\s+")).lastOrNull()?.let { cleanName(it) } ?: full
            if (who.isEmpty() || has("^(내|나의|우리 ?집|비상|긴급|고객|센터|주민|계좌|카드)$", who)) return@let
            return Act("연락처", null, arrayOf(Manifest.permission.READ_CONTACTS)) {
                (lookup(it, who) ?: if (full != who) lookup(it, full) else null)
                    ?.let { f -> "${f.first} 번호는 ${f.second}야. '${f.first}한테 전화해줘' 하면 걸어 줄게." } ?: "연락처에서 '$who'를 못 찾았어."
            }
        }
        // 카톡으로 보내기: 카카오톡 공유 화면에 글을 넣어서 연다 (받는 사람은 사용자가 고름)
        Regex("^(?:(.+?)\\s*(?:한테|에게|께)\\s*)?(.+?)\\s*(?:이?라고)?\\s*(?:카톡|카카오톡)\\s*(?:으로|로)?\\s*(?:좀\\s*)?(?:보내|전해|남겨)").find(t)?.let { m ->
            val who = m.groupValues[1].trim()
            val body = m.groupValues[2].trim().trim('"', '\'', '“', '”').replace(Regex("(이?라고)$"), "").replace(Regex("다고$"), "다").trim()
            if (body.isEmpty()) return@let
            return Act("카톡", null) {
                val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, body).setPackage("com.kakao.talk")
                try { it.startActivity(i); "카카오톡에 '$body'를 넣어 뒀어. " + (if (who.isNotEmpty()) "'$who'를 고르고 " else "받는 사람을 고르고 ") + "보내기만 누르면 돼." }
                catch (_: Throwable) { "카카오톡이 없거나 열 수 없어." }
            }
        }
        // 폰 상태 한눈에 (0.4.7)
        if (has("(폰|휴대폰|핸드폰|기기|스마트폰)\\s*(상태|점검|정보|사양)|램\\s*(얼마|몇)|메모리\\s*(얼마|몇|남)", t)) return Act("폰 상태", null) { phoneStatus(it) }
        // 지금 나오는 노래 (알림 접근 필요)
        if (has("(지금|이)\\s*(나오는|듣는|재생\\s*중인|틀어진)?\\s*(노래|곡|음악)\\s*(뭐|제목|누구)|무슨\\s*노래(야|지|예요)|노래\\s*제목\\s*(뭐|알려)", t) && !has("추천|찾아|가사|만들", t))
            return Act("노래", null) { nowPlaying(it) }
        // 설정 창 열기 (안드로이드는 앱이 와이파이·블루투스를 직접 켜고 끄는 걸 막아 둬서 창을 열어 준다)
        if (has("와이파이|wifi|wi-fi|와파", t) && has("켜|꺼|끄|연결|설정|on|off|바꿔", t) && !has("비번|비밀번호|추천|공유기", t))
            return Act("와이파이", null) { panel(it, Settings.Panel.ACTION_WIFI, Settings.ACTION_WIFI_SETTINGS, "와이파이") }
        if (has("블루투스|bluetooth", t) && has("켜|꺼|끄|연결|설정|on|off", t) && !has("이어폰\\s*추천|스피커\\s*추천", t))
            return Act("블루투스", null) { panel(it, Settings.ACTION_BLUETOOTH_SETTINGS, Settings.ACTION_WIRELESS_SETTINGS, "블루투스") }
        if (has("모바일\\s*데이터|데이터\\s*(켜|꺼|끄)|lte|5g", t) && has("켜|꺼|끄|설정", t))
            return Act("데이터", null) { panel(it, Settings.Panel.ACTION_INTERNET_CONNECTIVITY, Settings.ACTION_DATA_ROAMING_SETTINGS, "인터넷 연결") }
        if (has("nfc|엔에프씨", t) && has("켜|꺼|끄|설정", t)) return Act("NFC", null) { panel(it, Settings.Panel.ACTION_NFC, Settings.ACTION_NFC_SETTINGS, "NFC") }
        if (has("비행기\\s*모드", t)) return Act("비행기 모드", null) { panel(it, Settings.ACTION_AIRPLANE_MODE_SETTINGS, Settings.ACTION_WIRELESS_SETTINGS, "비행기 모드") }
        if (has("핫스팟|테더링", t) && has("켜|꺼|끄|설정|열어", t)) return Act("핫스팟", null) { panel(it, "android.settings.TETHER_SETTINGS", Settings.ACTION_WIRELESS_SETTINGS, "핫스팟") }
        if (has("(위치|gps|지피에스)\\s*(켜|꺼|끄|설정)", t)) return Act("위치 설정", null) { panel(it, Settings.ACTION_LOCATION_SOURCE_SETTINGS, Settings.ACTION_SETTINGS, "위치") }
        if (has("절전\\s*모드|배터리\\s*세이버|저전력", t) && has("켜|꺼|끄|설정", t)) return Act("절전 모드", null) { panel(it, Settings.ACTION_BATTERY_SAVER_SETTINGS, Settings.ACTION_SETTINGS, "절전 모드") }
        if (has("다크\\s*모드|야간\\s*모드|어두운\\s*테마", t) && has("켜|꺼|끄|설정|바꿔", t)) return Act("다크 모드", null) { panel(it, Settings.ACTION_DISPLAY_SETTINGS, Settings.ACTION_SETTINGS, "화면(다크 모드)") }
        // 자동 회전 · 화면 꺼짐 시간 (시스템 설정 바꾸기 권한)
        if (has("(자동\\s*)?화면\\s*회전|자동\\s*회전", t) && has("켜|꺼|끄|잠가|잠금|풀어", t)) {
            val on = !has("꺼|끄|잠가|잠금", t) || has("잠금\\s*(풀어|해제)", t)
            return Act("자동 회전", null) { systemSetting(it, Settings.System.ACCELEROMETER_ROTATION, if (on) 1 else 0, if (on) "자동 회전을 켰어." else "자동 회전을 껐어 (화면이 지금 방향으로 고정돼).") }
        }
        Regex("화면\\s*(?:자동\\s*)?(?:꺼짐|꺼지는|켜짐)\\s*(?:시간)?\\s*(?:을|를)?\\s*(\\d+)\\s*(초|분)").find(t)?.let { m ->
            val ms = m.groupValues[1].toInt() * (if (m.groupValues[2] == "분") 60_000 else 1000)
            if (ms < 10_000 || ms > 30 * 60_000) return@let
            return Act("화면 꺼짐", null) { systemSetting(it, Settings.System.SCREEN_OFF_TIMEOUT, ms, "화면이 ${m.groupValues[1]}${m.groupValues[2]} 동안 안 쓰면 꺼지게 바꿨어.") }
        }
        // 내 위치
        if (has("(내|지금|현재)\\s*(위치|어디)|여기\\s*(어디|주소)|내가\\s*어디", t) && !has("날씨|가는 ?길|맛집|근처", t))
            return Act("위치", null, arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)) { whereAmI(it) }
        return null
    }

    private fun focusOn(a: Activity, min: Int): String {
        val nm = a.getSystemService(android.app.NotificationManager::class.java)
        val dndOk = nm.isNotificationPolicyAccessGranted
        a.getSharedPreferences("nao", 0).edit().putBoolean("focusDndWas", false).apply()
        if (dndOk) try {
            nm.setInterruptionFilter(android.app.NotificationManager.INTERRUPTION_FILTER_PRIORITY)
            a.getSharedPreferences("nao", 0).edit().putBoolean("focusDnd", true).putBoolean("focusDndWas", true).apply()
        } catch (_: Throwable) {}
        val timerOk = try {
            a.startActivity(Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, min * 60)
                .putExtra(AlarmClock.EXTRA_MESSAGE, "나오 집중 끝").putExtra(AlarmClock.EXTRA_SKIP_UI, true)); true
        } catch (_: Throwable) { false }
        Life.focusStart(a, min)
        return "집중 모드 시작! ${min}분 동안 집중해 보자." +
            (if (dndOk) " 방해 금지를 켰어." else " (방해 금지 권한을 주면 알림도 막아 줄게: 설정 → 권한)") +
            (if (timerOk) " ${min}분 타이머도 맞췄어." else "") + "\n끝나면 '집중 끝'이라고 말해 줘. 집중한 시간을 기록해 둘게."
    }

    private fun focusOff(a: Activity): String {
        val p = a.getSharedPreferences("nao", 0)
        if (p.getBoolean("focusDnd", false)) {
            try { a.getSystemService(android.app.NotificationManager::class.java).setInterruptionFilter(android.app.NotificationManager.INTERRUPTION_FILTER_ALL) } catch (_: Throwable) {}
            p.edit().putBoolean("focusDnd", false).apply()
        }
        val plan = Life.focusPlan(a)
        val m = Life.focusEnd(a)
        if (m < 0) return "집중 모드가 켜져 있지 않았어."
        val today = Life.studyToday(a)
        if (m < plan) return "집중 모드 껐어. 이번에 **${m}분** 집중했어 (오늘 모두 ${today / 60}시간 ${today % 60}분)." +
            (if (p.getBoolean("focusDndWas", true)) " 방해 금지도 풀었어." else "") + "\n시계 앱의 ${plan}분 타이머는 나오가 끌 수 없어서, 알림이 울리면 꺼 줘."
        return "수고했어! 이번에 **${m}분** 집중했어. 오늘 모두 ${today / 60}시간 ${today % 60}분이야."
    }

    /** 설정 창 열기: 먼저 작은 창(패널), 안 되면 설정 화면 */
    private fun panel(a: Activity, action: String, fallback: String, name: String): String {
        val ok = try { a.startActivity(Intent(action)); true } catch (_: Throwable) { try { a.startActivity(Intent(fallback)); true } catch (_: Throwable) { false } }
        return if (ok) "$name 창을 열었어. 거기서 한 번만 눌러 줘. (안드로이드는 다른 앱이 이걸 직접 켜고 끄는 걸 막아 둬서 창까지만 열 수 있어)"
        else "$name 설정 화면을 열지 못했어."
    }

    /** 시스템 설정 값 바꾸기 ('시스템 설정 변경' 허용 필요) */
    private fun systemSetting(a: Activity, key: String, v: Int, done: String): String {
        if (!Settings.System.canWrite(a)) {
            try { a.startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + a.packageName))) } catch (_: Throwable) {}
            return "이걸 바꾸려면 '시스템 설정 변경' 허용이 필요해. 열린 화면에서 나오를 켜고 다시 말해 줘."
        }
        return try { Settings.System.putInt(a.contentResolver, key, v); done } catch (_: Throwable) { "이 폰에서는 바꾸지 못했어." }
    }

    /** 배터리·온도·저장 공간·메모리·켠 시간 */
    private fun phoneStatus(a: Activity): String {
        val bm = a.getSystemService(android.os.BatteryManager::class.java)
        val pct = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val bi = try { a.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED)) } catch (_: Throwable) { null }
        val temp = (bi?.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1) / 10.0
        val st = android.os.StatFs(android.os.Environment.getDataDirectory().path)
        val am = a.getSystemService(android.app.ActivityManager::class.java)
        val mi = android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val upMin = android.os.SystemClock.elapsedRealtime() / 60_000
        val up = if (upMin >= 1440) "${upMin / 1440}일 ${upMin % 1440 / 60}시간" else "${upMin / 60}시간 ${upMin % 60}분"
        return buildString {
            append("폰 상태야 (${android.os.Build.MODEL}, 안드로이드 ${android.os.Build.VERSION.RELEASE}).\n")
            append("- 배터리: ${pct}%" + (if (bm.isCharging) " (충전 중)" else "") + (if (temp > 0) ", 온도 ${"%.1f".format(temp)}°C" else "") + "\n")
            append("- 저장 공간: ${"%.0f".format(st.totalBytes / 1e9)}GB 중 ${"%.1f".format(st.availableBytes / 1e9)}GB 남음\n")
            append("- 메모리(RAM): ${"%.1f".format(mi.totalMem / 1e9)}GB 중 ${"%.1f".format(mi.availMem / 1e9)}GB 여유\n")
            append("- 켠 지: $up")
            if (temp >= 40) append("\n폰이 좀 뜨거워. 잠깐 쉬게 해 주는 게 좋아.")
            if (upMin >= 7 * 1440) append("\n일주일 넘게 안 껐네. 가끔 다시 켜 주면 빨라져.")
        }
    }

    /** 지금 나오는 노래 (알림 접근이 켜져 있어야 볼 수 있음) */
    private fun nowPlaying(a: Activity): String {
        return try {
            val msm = a.getSystemService(android.media.session.MediaSessionManager::class.java)
            val ss = msm.getActiveSessions(android.content.ComponentName(a, NotiListener::class.java))
            val c = ss.firstOrNull { it.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING } ?: ss.firstOrNull()
                ?: return "지금 재생 중인 음악이 없어."
            val md = c.metadata ?: return "재생 중인 앱은 있는데 곡 정보를 못 받았어."
            val title = md.getString(android.media.MediaMetadata.METADATA_KEY_TITLE) ?: "제목 모름"
            val artist = md.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST) ?: md.getString(android.media.MediaMetadata.METADATA_KEY_ALBUM_ARTIST) ?: ""
            val playing = c.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING
            "${if (playing) "지금 나오는" else "멈춰 있는"} 노래는 **$title**" + (if (artist.isNotEmpty()) " - $artist" else "") + "야."
        } catch (_: SecurityException) {
            "지금 나오는 노래를 보려면 '알림 접근'을 켜 줘야 해. 설정 → 권한에서 알림 접근을 켜 줘."
        } catch (_: Throwable) { "곡 정보를 못 받았어." }
    }

    /** 미디어 소리. step: 칸 수 (폰 소리 칸 15칸 기준), ±99는 최대/끄기 (0.4.3: 한 번에 너무 많이 줄여서 꺼지던 문제) */
    private fun volume(a: Activity, step: Int): String {
        val am = a.getSystemService(android.media.AudioManager::class.java)
        val s = android.media.AudioManager.STREAM_MUSIC
        val max = am.getStreamMaxVolume(s)
        val now = am.getStreamVolume(s)
        val unit = maxOf(1, max / 15)
        if (step <= -99 && now > 0) a.getSharedPreferences("nao", 0).edit().putInt("lastVol", now).apply()
        val target = when {
            step >= 99 -> max
            step <= -99 -> 0
            step < 0 -> maxOf(if (now > 0) unit else 0, now + step * unit)   // 줄이기는 0까지 안 감 (끄려면 '소리 꺼')
            else -> minOf(max, now + step * unit)
        }
        am.setStreamVolume(s, target, android.media.AudioManager.FLAG_SHOW_UI)
        val lv = (target + unit / 2) / unit
        return when {
            target == 0 -> "미디어 소리를 껐어. 다시 들으려면 '소리 켜줘'라고 해 줘."
            step < 0 && target == now -> "이미 가장 작아 (15칸 중 ${lv}칸). 끄려면 '소리 꺼줘'."
            step in 1..98 && target == now -> "이미 가장 커."
            else -> "미디어 소리를 15칸 중 ${lv}칸(${target * 100 / max}%)으로 맞췄어."
        }
    }

    /** '소리 50%로' (pct) 또는 '소리 5로' (15칸 기준) */
    private fun volumeSet(a: Activity, n: Int, pct: Boolean): String {
        val am = a.getSystemService(android.media.AudioManager::class.java)
        val s = android.media.AudioManager.STREAM_MUSIC
        val max = am.getStreamMaxVolume(s)
        val target = if (pct) (max * n.coerceIn(0, 100) + 50) / 100 else (max * n.coerceIn(0, 15) + 7) / 15
        am.setStreamVolume(s, target, android.media.AudioManager.FLAG_SHOW_UI)
        return if (target == 0) "미디어 소리를 껐어." else "미디어 소리를 ${target * 100 / max}%로 맞췄어."
    }

    private fun unmute(a: Activity): String {
        val am = a.getSystemService(android.media.AudioManager::class.java)
        val s = android.media.AudioManager.STREAM_MUSIC
        val max = am.getStreamMaxVolume(s)
        val now = am.getStreamVolume(s)
        if (now > 0) return "미디어 소리는 지금 ${now * 100 / max}%로 켜져 있어."
        val back = a.getSharedPreferences("nao", 0).getInt("lastVol", 0).takeIf { it > 0 } ?: (max * 4 / 10)
        am.setStreamVolume(s, back, android.media.AudioManager.FLAG_SHOW_UI)
        return "미디어 소리를 다시 켰어 (${back * 100 / max}%)."
    }

    /** 밝기: target 0~100, -1 밝게, -2 어둡게. '시스템 설정 변경' 권한이 없으면 그 화면을 연다 */
    private fun autoBright(a: Activity): String {
        if (!Settings.System.canWrite(a)) {
            try { a.startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + a.packageName))) } catch (_: Throwable) {}
            return "자동 밝기를 켜려면 '시스템 설정 변경' 허용이 필요해. 열린 화면에서 나오를 켜고 다시 말해 줘."
        }
        return try { Settings.System.putInt(a.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC); "자동 밝기를 다시 켰어. 이제 주변 밝기에 맞춰 바뀌어." } catch (_: Throwable) { "이 폰에서는 자동 밝기를 못 켰어." }
    }

    private fun brightness(a: Activity, target: Int): String {
        if (!Settings.System.canWrite(a)) {
            try { a.startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + a.packageName))) } catch (_: Throwable) {}
            return "밝기를 바꾸려면 '시스템 설정 변경' 허용이 필요해. 열린 화면에서 나오를 켜고 다시 말해 줘."
        }
        val cr = a.contentResolver
        try { Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL) } catch (_: Throwable) {}
        val now = try { Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS) } catch (_: Throwable) { 128 }
        val v = when (target) {
            -1 -> minOf(255, now + 50)
            -2 -> maxOf(5, now - 50)
            else -> (target.coerceIn(1, 100) * 255 / 100)
        }
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, v)
        // 지금 화면에도 바로 적용
        a.runOnUiThread { a.window.attributes = a.window.attributes.apply { screenBrightness = v / 255f } }
        return "화면 밝기를 ${v * 100 / 255}%로 맞췄어. (자동 밝기는 꺼졌어)"
    }

    private fun dnd(a: Activity, on: Boolean): String {
        val nm = a.getSystemService(android.app.NotificationManager::class.java)
        if (!nm.isNotificationPolicyAccessGranted) {
            try { a.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) } catch (_: Throwable) {}
            return "방해 금지를 바꾸려면 '방해 금지 권한'이 필요해. 열린 목록에서 '나오'를 켜고 다시 말해 줘."
        }
        nm.setInterruptionFilter(if (on) android.app.NotificationManager.INTERRUPTION_FILTER_PRIORITY else android.app.NotificationManager.INTERRUPTION_FILTER_ALL)
        return if (on) "방해 금지 모드를 켰어." else "방해 금지 모드를 껐어."
    }

    private fun ringer(a: Activity, mode: Int): String {
        val am = a.getSystemService(android.media.AudioManager::class.java)
        val nm = a.getSystemService(android.app.NotificationManager::class.java)
        if (mode == android.media.AudioManager.RINGER_MODE_SILENT && !nm.isNotificationPolicyAccessGranted) {
            try { a.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) } catch (_: Throwable) {}
            return "무음 모드는 '방해 금지 권한'이 있어야 바꿀 수 있어. 열린 화면에서 나오를 허용하고 다시 말해 줘. (진동 모드는 바로 돼)"
        }
        return try {
            am.ringerMode = mode
            when (mode) { android.media.AudioManager.RINGER_MODE_VIBRATE -> "진동 모드로 바꿨어."; android.media.AudioManager.RINGER_MODE_SILENT -> "무음 모드로 바꿨어."; else -> "소리 모드로 돌렸어." }
        } catch (_: Throwable) {
            try { a.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) } catch (_: Throwable) {}
            "소리 모드를 바꾸려면 '방해 금지 권한'이 필요해. 열린 화면에서 나오를 허용해 줘."
        }
    }

    private fun whereAmI(a: Activity): String {
        if (!granted(a, Manifest.permission.ACCESS_COARSE_LOCATION)) {
            need(a, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
            return "위치를 보려면 권한이 필요해. 허용하고 다시 말해 줘."
        }
        val p = Weather.here(a) ?: return "지금 위치를 아직 못 잡았어. 지도 앱을 한 번 열었다가 다시 물어봐 줘."
        val addr = Weather.address(a, p.lat, p.lon)
        val clean = addr?.replace(Regex("\\s*\\d+(-\\d+)?\\s*$"), "")?.replace(Regex("\\s*(산\\s*)?\\d+(-\\d+)?(번지)?$"), "")
        return if (clean != null) "지금 대략 $clean 근처야." else "지금 대략 ${p.name} 근처야."
    }

    // ───────── 나중에 보는 것 (알림 예약 다음) ─────────

    fun matchOpen(a: Activity, t: String): Act? {
        val m = Regex("^(.+?)\\s*(?:앱|어플)?\\s*(?:좀\\s*)?(?:열어|켜\\s*줘|켜|실행해|실행|틀어)\\s*(?:줘|봐|줄래)?[.!~ ]*$").find(t) ?: return null
        val name = m.groupValues[1].trim()
        settingsIntent(name)?.let { i -> return Act("설정", null) { try { it.startActivity(i); "$name 열었어." } catch (_: Throwable) { "그 설정을 열 수 없어." } } }
        if (has("노래|음악|뮤직", name)) {
            val pkg = listOf("com.iloen.melon", "com.spotify.music", "com.google.android.apps.youtube.music", "com.ktmusic.geniemusic",
                "skplanet.musicmate", "com.sec.android.app.music").firstOrNull { a.packageManager.getLaunchIntentForPackage(it) != null }
                ?: return null
            return Act("앱", null) { it.startActivity(it.packageManager.getLaunchIntentForPackage(pkg)!!); "음악 앱 열었어." }
        }
        val words = name.split(Regex("\\s+"))
        val app = (words.indices.map { i -> words.drop(i).joinToString(" ") }).firstNotNullOfOrNull { findApp(a, it) } ?: return null
        return Act("앱", null) {
            try { it.startActivity(app.second); "${app.first} 열었어." } catch (_: Throwable) { "${app.first}을 열 수 없어." }
        }
    }

    // ───────── 실제 동작 ─────────

    private fun pretty(sec: Int): String {
        val h = sec / 3600; val m = sec % 3600 / 60; val s = sec % 60
        return listOfNotNull(if (h > 0) "${h}시간" else null, if (m > 0) "${m}분" else null, if (s > 0) "${s}초" else null).joinToString(" ")
    }

    private fun torch(a: Activity, on: Boolean): String = try {
        val cm = a.getSystemService(CameraManager::class.java)
        val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
        if (id == null) "이 폰에서 손전등을 찾지 못했어."
        else { cm.setTorchMode(id, on); if (on) "손전등 켰어." else "손전등 껐어." }
    } catch (e: Throwable) { "손전등을 못 켰어. (${e.message})" }

    private fun cleanName(s: String) = s.replace(Regex("^(지금|빨리|얼른|나오야|나오)\\s*"), "")
        .replace(Regex("(으로|로|에|한테|에게|께)$"), "").trim()

    /** 이름 → (보이는 이름, 번호). 숫자로 된 번호면 그대로 */
    private fun lookup(a: Activity, who: String): Pair<String, String>? {
        val digits = who.replace(Regex("[^0-9+]"), "")
        if (digits.length >= 3 && digits.length >= who.replace(" ", "").length - 3) return who to digits
        if (!granted(a, Manifest.permission.READ_CONTACTS)) return null
        a.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?", arrayOf("%$who%"), null,
        )?.use { c -> if (c.moveToFirst()) return c.getString(0) to c.getString(1) }
        return null
    }

    private fun callAct(a: Activity, who: String): Act {
        val found = lookup(a, who)
        if (found == null && !granted(a, Manifest.permission.READ_CONTACTS)) return Act("전화", null, arrayOf(Manifest.permission.READ_CONTACTS)) { "연락처 권한이 필요해." }
        if (found == null) return Act("전화", null) { "연락처에서 '$who'를 못 찾았어. 이름을 다시 말해 주거나 번호를 알려 줘." }
        return Act("전화", "${found.first}(${found.second})에게 전화 걸까?") {
            val call = granted(it, Manifest.permission.CALL_PHONE)
            if (!call) need(it, Manifest.permission.CALL_PHONE)
            val i = Intent(if (call) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(found.second)))
            try { it.startActivity(i); if (call) "${found.first}에게 전화 거는 중이야." else "전화 앱에 번호를 넣어 뒀어. 통화 버튼만 누르면 돼." }
            catch (_: Throwable) { "전화를 걸 수 없어." }
        }
    }

    private fun smsAct(a: Activity, who: String, body: String): Act {
        val found = lookup(a, who)
        if (found == null && !granted(a, Manifest.permission.READ_CONTACTS)) return Act("문자", null, arrayOf(Manifest.permission.READ_CONTACTS)) { "연락처 권한이 필요해." }
        if (found == null) return Act("문자", null) { "연락처에서 '$who'를 못 찾았어." }
        return Act("문자", null) {
            val i = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(found.second))).putExtra("sms_body", body)
            try { it.startActivity(i); "${found.first}에게 보낼 문자를 써 뒀어: \"$body\"\n보내기만 누르면 돼." } catch (_: Throwable) { "문자 앱을 열 수 없어." }
        }
    }

    private fun route(a: Activity, dest: String): String {
        val pm = a.packageManager
        val enc = Uri.encode(dest)
        val i = when {
            pm.getLaunchIntentForPackage("com.nhn.android.nmap") != null ->
                Intent(Intent.ACTION_VIEW, Uri.parse("nmap://route/public?dname=$enc&appname=com.light.nao"))
            pm.getLaunchIntentForPackage("net.daum.android.map") != null ->
                Intent(Intent.ACTION_VIEW, Uri.parse("kakaomap://search?q=$enc"))
            else -> Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/dir/?api=1&destination=$enc&travelmode=transit"))
        }
        return try { a.startActivity(i); "$dest 가는 길을 지도에서 열었어." } catch (_: Throwable) { "지도 앱을 열 수 없어." }
    }

    private fun addEvent(a: Activity, title: String, at: LocalDateTime): String {
        val zone = ZoneId.systemDefault()
        val begin = at.atZone(zone).toInstant().toEpochMilli()
        val end = begin + 60 * 60 * 1000
        if (granted(a, Manifest.permission.WRITE_CALENDAR) && granted(a, Manifest.permission.READ_CALENDAR)) {
            val calId = a.contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.IS_PRIMARY, CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL),
                "${CalendarContract.Calendars.VISIBLE} = 1 AND ${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ${CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR}",
                null, "${CalendarContract.Calendars.IS_PRIMARY} DESC",
            )?.use { c -> if (c.moveToFirst()) c.getLong(0) else null }
            if (calId != null) {
                val v = ContentValues().apply {
                    put(CalendarContract.Events.CALENDAR_ID, calId)
                    put(CalendarContract.Events.TITLE, title)
                    put(CalendarContract.Events.DTSTART, begin)
                    put(CalendarContract.Events.DTEND, end)
                    put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
                }
                val uri = try { a.contentResolver.insert(CalendarContract.Events.CONTENT_URI, v) } catch (_: Throwable) { null }
                if (uri != null) return "${Reminders.pretty(at)}에 '$title' 일정 넣었어."
            }
        } else need(a, Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        // 권한이 없거나 실패하면 캘린더 앱에 미리 채워서 연다
        val i = Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin).putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end)
            .putExtra(CalendarContract.Events.TITLE, title)
        return try { a.startActivity(i); "캘린더 앱에 '$title' 일정을 채워 뒀어. 저장만 누르면 돼. (캘린더 권한을 허용하면 다음부턴 바로 넣을게)" }
        catch (_: Throwable) { "캘린더 앱을 찾지 못했어." }
    }

    /** 오늘/내일/모레/이번 주/다음 주 일정 */
    fun readEvents(a: Activity, t: String): String {
        if (!granted(a, Manifest.permission.READ_CALENDAR)) { need(a, Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR); return "캘린더를 보려면 권한이 필요해. 허용하고 다시 물어봐 줘." }
        val today = LocalDate.now()
        val (label, from, to) = when {
            has("다음\\s*주", t) -> Triple("다음 주", today.plusDays((8 - today.dayOfWeek.value).toLong()), today.plusDays((15 - today.dayOfWeek.value).toLong()))
            has("이번\\s*주|주간", t) -> Triple("이번 주", today, today.plusDays((8 - today.dayOfWeek.value).toLong()))
            has("모레", t) -> Triple("모레", today.plusDays(2), today.plusDays(3))
            has("내일", t) -> Triple("내일", today.plusDays(1), today.plusDays(2))
            else -> Triple("오늘", today, today.plusDays(1))
        }
        val ev = events(a, from, to)
        if (ev.isEmpty()) return "$label 캘린더에 일정이 없어."
        return "$label 일정 ${ev.size}개야.\n" + ev.joinToString("\n") { "- $it" }
    }

    /** 캘린더 일정 목록 (권한이 없으면 빈 목록) — 브리핑에서도 씀 */
    fun events(ctx: android.content.Context, from: LocalDate, to: LocalDate): List<String> {
        if (ctx.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return emptyList()
        val zone = ZoneId.systemDefault()
        val b = from.atStartOfDay(zone).toInstant().toEpochMilli()
        val e = to.atStartOfDay(zone).toInstant().toEpochMilli()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also { ContentUris.appendId(it, b); ContentUris.appendId(it, e) }.build()
        val out = mutableListOf<String>()
        try {
            ctx.contentResolver.query(uri, arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.EVENT_LOCATION), null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
                while (c.moveToNext()) {
                    val title = c.getString(0) ?: "(제목 없음)"
                    val at = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(c.getLong(1)), zone)
                    val allDay = c.getInt(2) == 1
                    val loc = c.getString(3)?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
                    val day = if (from.plusDays(1) == to) "" else "${at.monthValue}/${at.dayOfMonth} "
                    val time = if (allDay) "하루 종일" else (if (at.hour < 12) "오전 " else "오후 ") + (if (at.hour % 12 == 0) 12 else at.hour % 12) + ":" + "%02d".format(at.minute)
                    out.add("$day$time $title$loc")
                }
            }
        } catch (_: Throwable) {}
        return out
    }

    private fun settingsIntent(name: String): Intent? = when {
        has("와이파이|wifi|wi-fi", name) -> Intent(Settings.ACTION_WIFI_SETTINGS)
        has("블루투스", name) -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
        has("배터리", name) -> Intent(Intent.ACTION_POWER_USAGE_SUMMARY)
        has("화면|디스플레이|밝기", name) -> Intent(Settings.ACTION_DISPLAY_SETTINGS)
        has("소리|음량|볼륨", name) -> Intent(Settings.ACTION_SOUND_SETTINGS)
        has("^설정$|^설정 ?앱$", name) -> Intent(Settings.ACTION_SETTINGS)
        else -> null
    }

    private val ALIAS = mapOf(
        "유튜브" to "youtube", "카톡" to "카카오톡", "카카오톡" to "카카오톡", "인스타" to "instagram", "인스타그램" to "instagram",
        "크롬" to "chrome", "구글" to "google", "지메일" to "gmail", "네이버" to "naver", "페이스북" to "facebook",
        "트위터" to "x", "엑스" to "x", "넷플릭스" to "netflix", "쿠팡" to "쿠팡", "배민" to "배달의민족", "당근" to "당근",
        "토스" to "토스", "카메라" to "카메라", "갤러리" to "갤러리", "사진" to "갤러리", "계산기" to "계산기", "시계" to "시계",
        "메모" to "notes", "캘린더" to "캘린더", "달력" to "캘린더", "지도" to "지도", "플레이스토어" to "play 스토어", "스포티파이" to "spotify",
        "멜론" to "melon", "디스코드" to "discord", "틱톡" to "tiktok", "업비트" to "업비트",
    )

    /** 이름으로 앱 찾기 → (앱 이름, 여는 인텐트) */
    private fun findApp(a: Activity, name0: String): Pair<String, Intent>? {
        val name = name0.replace(Regex("(을|를|좀)$"), "").trim()
        if (name.isEmpty() || name.length > 20) return null
        val want = (ALIAS[name] ?: name).lowercase().replace(" ", "")
        val pm = a.packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        val scored = apps.mapNotNull { ri ->
            val label = ri.loadLabel(pm).toString()
            val l = label.lowercase().replace(" ", "")
            val score = when {
                l == want -> 3
                l.startsWith(want) -> 2
                l.contains(want) || (want.length >= 3 && want.contains(l) && l.length >= 2) -> 1
                else -> 0
            }
            if (score == 0 || ri.activityInfo.packageName == a.packageName) null else Triple(score, label, ri)
        }.sortedByDescending { it.first }
        val best = scored.firstOrNull() ?: return null
        val i = pm.getLaunchIntentForPackage(best.third.activityInfo.packageName) ?: return null
        return best.second to i
    }
}
