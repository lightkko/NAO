package com.light.nao

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/**
 * 생활 기록 (0.4.7): 말로 쓰는 가계부, 출근·퇴근 근무 기록과 급여, 수업 시간표.
 * 전부 폰 안에만 저장한다. 두뇌를 거치지 않고 앱이 바로 처리해서 숫자가 틀리지 않는다.
 */
object Life {

    private fun has(p: String, t: String) = Regex(p, RegexOption.IGNORE_CASE).containsMatchIn(t)
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("nao_life", Context.MODE_PRIVATE)
    private fun load(ctx: Context, key: String): MutableList<JSONObject> {
        val a = try { JSONArray(prefs(ctx).getString(key, "[]")) } catch (_: Throwable) { JSONArray() }
        return MutableList(a.length()) { a.getJSONObject(it) }
    }
    private fun save(ctx: Context, key: String, items: List<JSONObject>) {
        val a = JSONArray(); items.forEach { a.put(it) }
        prefs(ctx).edit().putString(key, a.toString()).apply()
    }
    private fun getNum(ctx: Context, key: String): Long = prefs(ctx).getString(key, "")?.toLongOrNull() ?: 0L
    private fun setNum(ctx: Context, key: String, v: Long) = prefs(ctx).edit().putString(key, v.toString()).apply()

    private val zone: ZoneId get() = ZoneId.systemDefault()
    private fun ldt(ms: Long) = LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), zone)
    private fun ms(t: LocalDateTime) = t.atZone(zone).toInstant().toEpochMilli()
    private fun md(d: LocalDate) = "${d.monthValue}/${d.dayOfMonth}(${d.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.KOREAN)})"
    private fun w(v: Long) = Kit.n(v) + "원"
    private fun norm(t: String) = t.trim().replace(Regex("[!.~]+$"), "").trim()
    private fun batchim(x: String): Boolean { val c = x.trim().lastOrNull() ?: return false; if (c in '가'..'힣') return (c - '가') % 28 != 0; if (c.isDigit()) return c in "013678"; return c.isLetter() && c.lowercaseChar() in "lmnr" }
    private fun eul(x: String) = if (batchim(x)) "을" else "를"
    /** 겹치지 않는 번호 (같은 1/1000초에 둘을 넣어도 안 겹치게) */
    private var lastId = 0L
    private fun nextId(): Long { lastId = maxOf(System.currentTimeMillis(), lastId + 1); return lastId }
    private fun hm(min: Long): String { val h = min / 60; val m = min % 60; return when { h > 0 && m > 0 -> "${h}시간 ${m}분"; h > 0 -> "${h}시간"; else -> "${m}분" } }

    /** '어제', '그제', '12월 5일', '지난 금요일' → 날짜 */
    private fun dayOf(t: String, today: LocalDate): LocalDate {
        if (has("그저께|그제", t)) return today.minusDays(2)
        if (has("어제", t)) return today.minusDays(1)
        Regex("(지난|저번)\\s*주?\\s*([월화수목금토일])요일").find(t)?.let { m ->
            val dow = DayOfWeek.of("월화수목금토일".indexOf(m.groupValues[2]) + 1)
            return today.with(TemporalAdjusters.previous(dow)).let { if (has("주", m.value) && !it.isBefore(today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)))) it.minusWeeks(1) else it }
        }
        Regex("(\\d{1,2})\\s*월\\s*(\\d{1,2})\\s*일").find(t)?.let { m ->
            return try { LocalDate.of(today.year, m.groupValues[1].toInt(), m.groupValues[2].toInt()).let { if (it.isAfter(today)) it.minusYears(1) else it } } catch (_: Throwable) { today }
        }
        return today
    }

    // ═════════════════════ 가계부 ═════════════════════

    private val CATS = linkedMapOf(
        "카페" to "커피|카페|스타벅스|스벅|이디야|메가\\s*커피|빽다방|투썸|컴포즈|라떼|아메리카노|음료|버블티|공차|스무디",
        "식비" to "밥|점심|저녁|아침|식당|배달|치킨|피자|햄버거|버거|라면|김밥|국밥|떡볶이|분식|고기|삼겹|족발|보쌈|마라|초밥|회|편의점|간식|과자|아이스크림|빵|도시락|식비|외식|야식|술|맥주|소주|짜장|짬뽕|돈가스|돈까스|쌀국수|샌드위치|햄|우동|찌개|탕|덮밥|브런치|맘스터치|맥도날드|롯데리아|버거킹|배민|요기요|쿠팡이츠|gs25|(?<![a-z])cu(?![a-z])|세븐일레븐|이마트24|미니스톱",
        "교통" to "택시|버스|지하철|교통|기름|주유|ktx|기차|srt|고속버스|톨게이트|주차|카카오\\s*t|따릉이|킥보드|비행기|항공",
        "쇼핑" to "옷|신발|쿠팡|다이소|올리브영|쇼핑|무신사|화장품|가방|11번가|지마켓|알리|테무|네이버\\s*페이|이마트|홈플러스|코스트코",
        "생활" to "월세|관리비|통신비|휴대폰\\s*요금|폰\\s*요금|핸드폰\\s*요금|전기|가스|수도|인터넷|생필품|세탁|미용실|이발|머리|보험",
        "문화" to "영화|게임|노래방|pc방|피시방|책|공연|콘서트|넷플릭스|유튜브|구독|스팀|놀이공원|여행|숙소|호텔|전시|볼링|당구",
        "의료" to "병원|약국|약값|치과|안과|진료|피부과",
        "교육" to "학원|교재|등록금|수강|강의|인강|자격증|시험\\s*접수",
        "선물" to "선물|축의금|부조|조의금|경조사|생일",
    )
    fun category(what: String): String = CATS.entries.firstOrNull { has(it.value, what) }?.key ?: "기타"

    private const val SPEND = "썼어|썼다|썼음|씀|샀어|샀다|샀음|냈어|냈다|냄|결제|지출|나갔어|나감|사\\s*먹었어|사먹음|사\\s*줬어|충전했어|긁었어"
    private const val EARN = "들어왔어|들어옴|들어왔다|받았어|받음|받았다|입금|벌었어|벌었다"

    private fun item(id: Long, at: Long, amt: Long, cat: String, memo: String, inc: Boolean) =
        JSONObject().put("id", id).put("at", at).put("amt", amt).put("cat", cat).put("memo", memo).put("inc", inc)

    fun ledger(ctx: Context) = load(ctx, "ledger")

    var lastLedgerAdd = 0L

    private fun range(t: String, today: LocalDate): Triple<LocalDate, LocalDate, String> = when {
        has("오늘", t) -> Triple(today, today, "오늘")
        has("어제", t) -> Triple(today.minusDays(1), today.minusDays(1), "어제")
        has("지난\\s*주|저번\\s*주", t) -> { val a = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(1); Triple(a, a.plusDays(6), "지난주") }
        has("이번\\s*주|금주|일주일", t) -> Triple(today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)), today, "이번 주")
        has("지난\\s*달|저번\\s*달|전달", t) -> { val a = today.minusMonths(1).withDayOfMonth(1); Triple(a, a.with(TemporalAdjusters.lastDayOfMonth()), "지난달(${a.monthValue}월)") }
        has("올해|1년|일년", t) -> Triple(today.withDayOfYear(1), today, "올해")
        else -> Triple(today.withDayOfMonth(1), today, "이번 달(${today.monthValue}월)")
    }

    /** 가계부 말이면 대답, 아니면 null. table=true면 표로 */
    fun ledgerHandle(ctx: Context, t0: String, now: LocalDateTime = LocalDateTime.now()): String? {
        val t = norm(t0)
        val today = now.toLocalDate()
        val isLedger = has("가계부|지출|수입|용돈\\s*기입장", t)
        // 예산
        Regex("(?:한\\s*달|이번\\s*달|월)?\\s*예산\\s*(?:은|을|를)?\\s*(${Kit.AMT})\\s*(?:으로|로)?\\s*(?:잡아|정해|해\\s*줘|설정|할게|야)?").find(t)?.let { m ->
            if (!has("예산", t) || has("얼마|남았|남은|몇", t)) return@let
            val v = Kit.won(m.groupValues[1]) ?: return@let
            setNum(ctx, "budget", v)
            return "한 달 예산을 **${w(v)}**으로 정했어. 가계부를 볼 때 남은 돈도 같이 알려 줄게." + budgetLine(ctx, today)
        }
        if (has("예산", t) && has("얼마|남았|남은|몇", t)) {
            val b = getNum(ctx, "budget")
            return if (b == 0L) "아직 예산이 없어. '한 달 예산 50만원'처럼 말해 줘." else "이번 달 예산은 ${w(b)}이야." + budgetLine(ctx, today)
        }
        // 지우기
        if (isLedger || (now.toLocalDate() == today && System.currentTimeMillis() - lastLedgerAdd < 10 * 60_000)) {
            Regex("(?:가계부\\s*)?(\\d+)\\s*번\\s*(?:지워|삭제|빼|취소)").find(t)?.let { m ->
                if (!isLedger) return@let
                val list = monthItems(ctx, today)
                val k = m.groupValues[1].toInt()
                val it = list.getOrNull(k - 1) ?: return "가계부 ${k}번은 없어. '가계부 보여줘'로 번호를 확인해 줘."
                save(ctx, "ledger", ledger(ctx).filter { x -> x.getLong("id") != it.getLong("id") })
                return "가계부에서 ${k}번(${it.getString("memo")} ${w(it.getLong("amt"))})을 지웠어."
            }
            Regex("(?:가계부\\s*)?(\\d+)\\s*번\\s*(?:을|를)?\\s*(.+?)\\s*(?:으로|로)\\s*(?:바꿔|고쳐|수정|변경)").find(t)?.let { m ->
                if (!isLedger) return@let
                val list = monthItems(ctx, today)
                val k = m.groupValues[1].toInt()
                val it = list.getOrNull(k - 1) ?: return "가계부 ${k}번은 없어."
                val to = m.groupValues[2].trim()
                val all = ledger(ctx)
                val target = all.firstOrNull { x -> x.getLong("id") == it.getLong("id") } ?: return null
                val amt = Kit.won(to)
                when {
                    amt != null && has("원|만|천|\\d", to) -> target.put("amt", amt)
                    CATS.containsKey(to) || to in setOf("기타", "수입") -> target.put("cat", to)
                    else -> target.put("memo", to.take(30))
                }
                save(ctx, "ledger", all)
                return "가계부 ${k}번을 고쳤어: ${target.getString("memo")} ${w(target.getLong("amt"))} (${target.getString("cat")})"
            }
            if (has("^(방금|아까|마지막)\\s*(거|것|꺼)?\\s*(지워|취소|삭제|빼|잘못)", t) || (isLedger && has("방금|마지막", t) && has("지워|취소|삭제|빼", t))) {
                val all = ledger(ctx)
                val last = all.maxByOrNull { it.getLong("id") } ?: return "지울 가계부 기록이 없어."
                save(ctx, "ledger", all.filter { it.getLong("id") != last.getLong("id") })
                lastLedgerAdd = 0L
                return "방금 적은 '${last.getString("memo")} ${w(last.getLong("amt"))}'을 지웠어."
            }
        }
        // 전부 지우기 (한 번 더 물어봄)
        if (pendingClear == "ledger") {
            pendingClear = null
            if (has("^(응|ㅇㅇ|ㅇ|어|웅|그래|네|예|지워|ok|오케이)$", t)) { val k = ledger(ctx).size; save(ctx, "ledger", emptyList()); return "가계부 ${k}건을 모두 지웠어." }
        }
        if (isLedger && has("다\\s*지워|전부\\s*지워|모두\\s*지워|초기화|싹\\s*지워|전체\\s*삭제", t)) {
            val k = ledger(ctx).size
            if (k == 0) return "가계부가 이미 비어 있어."
            pendingClear = "ledger"
            return "가계부 ${k}건을 모두 지울까? 되돌릴 수 없어. 지우려면 '응'이라고 해 줘. (백업은 '내 기록 백업해줘')"
        }
        // 지난달과 비교
        if ((isLedger || has("썼|지출|돈", t)) && has("지난\\s*달|저번\\s*달", t) && has("비교|보다|대비|차이|더\\s*썼|덜\\s*썼|많이|적게", t)) {
            val d = today.dayOfMonth
            fun spent(a: LocalDate, b: LocalDate) = ledger(ctx).filter { !it.optBoolean("inc") }.filter { val x = ldt(it.getLong("at")).toLocalDate(); !x.isBefore(a) && !x.isAfter(b) }.sumOf { it.getLong("amt") }
            val thisM = spent(today.withDayOfMonth(1), today)
            val lm = today.minusMonths(1)
            val lastM = spent(lm.withDayOfMonth(1), lm.withDayOfMonth(minOf(d, lm.lengthOfMonth())))
            val diff = thisM - lastM
            return "이번 달 1~${d}일 지출 **${w(thisM)}**, 지난달 같은 기간(1~${minOf(d, lm.lengthOfMonth())}일) ${w(lastM)}.\n" +
                (if (diff > 0) "지난달보다 **${w(diff)} 더** 썼어." else if (diff < 0) "지난달보다 **${w(-diff)} 덜** 썼어. 잘하고 있어!" else "지난달이랑 똑같아.")
        }
        // 보기·합계
        val ask = has("얼마|몇|보여|알려|정리|합계|총|내역|목록|확인|어때|표로|엑셀|분석|파일|pdf|워드", t) && !has(SPEND + "|" + EARN, t.replace(Regex("얼마\\s*(썼|냈|벌었|받았)"), ""))
        val spendQ = has("얼마\\s*(썼|씀|나갔|냈)|지출|가계부|소비|돈\\s*(얼마|어디)", t)
        if ((isLedger && (ask || t.length <= 8)) || (spendQ && ask) || has("얼마\\s*(썼|씀|나갔|냈)", t)) {
            if (has("예약|알림|할\\s*일|메모", t)) return null
            return summary(ctx, t, today, table = has("보여|내역|목록|표|엑셀|자세히|전부|파일|pdf|워드", t))
        }
        // 적기: 수입
        if (has(EARN, t) || has("^(월급|알바비|용돈|급여|상여|보너스|환급)", t)) {
            val am = Regex(Kit.AMT).findAll(t).map { it.value.trim() }.firstOrNull { (Kit.won(it) ?: 0) >= 10 } ?: return null
            if (!has("원|만|천", am) && !isLedger) return null
            if (has("몇|얼마|\\?|할인|%|퍼|환율|달러|엔", t)) return null
            if (!has("월급|알바비|용돈|급여|상여|보너스|환급|입금|수입|돈|이자|당근|중고|팔아", t) && !isLedger) return null
            val v = Kit.won(am)!!
            val memo = clean(t.replace(am, " "), EARN)
            val d = dayOf(t, today)
            val all = ledger(ctx)
            all.add(item(nextId(), ms(if (d == today) now else d.atTime(12, 0)), v, "수입", memo.ifEmpty { "수입" }, true))
            save(ctx, "ledger", all); lastLedgerAdd = System.currentTimeMillis()
            return "가계부에 수입 **${w(v)}**(${memo.ifEmpty { "수입" }}) 적었어." + monthLine(ctx, today)
        }
        // 적기: 지출
        val spendVerb = has(SPEND, t) || Regex("[가-힣]+(값|비|요금|비용)\\s*(은|는|이|가|으로|로)?\\s*\\d").containsMatchIn(t) && !has("얼마|몇|평균|보통|비싸|싸|\\?", t)
        if (!spendVerb && !isLedger) return null
        if (has("몇|얼마|\\?|할인|%|퍼센트|환율|달러|엔화|유로|나누|명이|n빵|더치", t)) return null
        val am = Regex(Kit.AMT).findAll(t).map { it.value.trim() }.firstOrNull { (Kit.won(it) ?: 0) >= 10 } ?: return null
        if (!has("원|만|천", am) && !isLedger && !spendVerb) return null
        val v = Kit.won(am) ?: return null
        var memo = clean(t.replace(am, " "), SPEND)
        if (memo.isEmpty()) memo = "지출"
        val cat = category(memo)
        val d = dayOf(t, today)
        val all = ledger(ctx)
        all.add(item(nextId(), ms(if (d == today) now else d.atTime(12, 0)), v, cat, memo, false))
        save(ctx, "ledger", all); lastLedgerAdd = System.currentTimeMillis()
        val dayTotal = all.filter { !it.optBoolean("inc") && ldt(it.getLong("at")).toLocalDate() == d }.sumOf { it.getLong("amt") }
        return "가계부에 **$memo ${w(v)}**($cat) 적었어. ${if (d == today) "오늘" else md(d)} 지출 합계는 ${w(dayTotal)}이야." + budgetLine(ctx, today) +
            "\n(잘못 적었으면 '방금 거 지워')"
    }

    // ───── 카드·은행 결제 알림 → 가계부 자동 (켜 둔 사람만) ─────

    fun autoLedgerOn(ctx: Context) = prefs(ctx).getString("autoLedger", "") == "1"
    fun setAutoLedger(ctx: Context, on: Boolean) = prefs(ctx).edit().putString("autoLedger", if (on) "1" else "").apply()

    fun guessMerchant(text: String): String {
        Regex("([가-힣A-Za-z0-9&·]{2,15}(?:\\s[가-힣A-Za-z0-9&·]{1,10})?)에서\\s*(?:[\\d,]+\\s*원|결제|사용|승인)").find(text)?.let { return it.groupValues[1] }
        val s = text.replace(Regex("\\[[^\\]]*]|\\([^)]*\\)|누적.*$|잔액.*$|[\\d,]+\\s*원|\\d{1,2}/\\d{1,2}|\\d{1,2}:\\d{2}|[가-힣]\\*[가-힣]|\\*+|승인|결제|사용|일시불|할부|체크|신용|카드|님|금액|가맹점|안내|알림|Web발신"), " ")
        val parts = s.split(Regex("[\\s,|/:]+")).map { it.trim() }.filter { it.length in 2..15 && !it.all { c -> c.isDigit() } }
        val last = parts.lastOrNull() ?: return ""
        return if (last.endsWith("점") && parts.size >= 2 && !parts[parts.size - 2].endsWith("점")) parts[parts.size - 2] + " " + last else last
    }

    /** 결제 알림이면 가계부에 적고 true */
    fun autoLedgerFromNoti(ctx: Context, app: String, title: String, body: String, time: Long): Boolean {
        if (!autoLedgerOn(ctx)) return false
        val text = "$title $body"
        if (!has("카드|페이|pay|은행|뱅크|bank|토스|체크|국민|신한|우리|하나|농협|기업|현대|삼성|롯데|bc|비씨", "$app $title")) return false
        if (!has("승인|결제|사용|출금", text) || has("취소|거절|실패|입금|충전\\s*완료|잔액\\s*부족|광고|이벤트|혜택|쿠폰|예정|청구", text)) return false
        val m = Regex("([\\d,]{3,})\\s*원").find(text) ?: return false
        val v = m.groupValues[1].replace(",", "").toLongOrNull() ?: return false
        if (v < 100 || v > 10_000_000) return false
        val all = ledger(ctx)
        if (all.any { it.getLong("amt") == v && Math.abs(it.getLong("at") - time) < 5 * 60_000 }) return false
        val shop = guessMerchant(text).ifEmpty { app }
        all.add(item(nextId(), time, v, category(shop), shop, false).put("auto", true))
        save(ctx, "ledger", all)
        return true
    }

    private fun clean(s: String, verbs: String) = s.replace(Regex("(지난|저번)\\s*주?\\s*[월화수목금토일]요일(에|날)?"), " ").replace(Regex("가계부\\s*(에|에다|에다가)?|$verbs|했어|해\\s*줘|적어\\s*줘|적어|기록해?\\s*줘?|넣어\\s*줘?|오늘|어제|그제|그저께|\\d{1,2}\\s*월\\s*\\d{1,2}\\s*일|에서|으로|로|을|를|에|[:：,]"), " ")
        .replace(Regex("\\s+"), " ").trim().trim('을', '를', '에', '로').trim().take(30)

    private fun monthItems(ctx: Context, today: LocalDate) = ledger(ctx).filter { ldt(it.getLong("at")).toLocalDate().let { d -> d.year == today.year && d.monthValue == today.monthValue } }.sortedWith(compareBy({ it.getLong("at") }, { it.getLong("id") }))

    private fun monthLine(ctx: Context, today: LocalDate): String {
        val m = monthItems(ctx, today)
        val inc = m.filter { it.optBoolean("inc") }.sumOf { it.getLong("amt") }
        val out = m.filter { !it.optBoolean("inc") }.sumOf { it.getLong("amt") }
        return " 이번 달 수입 ${w(inc)}, 지출 ${w(out)}."
    }

    private fun budgetLine(ctx: Context, today: LocalDate): String {
        val b = getNum(ctx, "budget"); if (b <= 0) return ""
        val out = monthItems(ctx, today).filter { !it.optBoolean("inc") }.sumOf { it.getLong("amt") }
        val left = b - out
        val daysLeft = ChronoUnit.DAYS.between(today, today.with(TemporalAdjusters.lastDayOfMonth())) + 1
        return if (left >= 0) "\n이번 달 예산 ${w(b)} 중 **${w(left)} 남았어** (하루 ${w(left / daysLeft)}씩 쓸 수 있어)."
        else "\n이번 달 예산 ${w(b)}을 **${w(-left)} 넘었어**."
    }

    fun summary(ctx: Context, t: String, today: LocalDate, table: Boolean): String {
        val (a, b, label) = range(t, today)
        var items = ledger(ctx).filter { val d = ldt(it.getLong("at")).toLocalDate(); !d.isBefore(a) && !d.isAfter(b) }.sortedWith(compareBy({ it.getLong("at") }, { it.getLong("id") }))
        val catQ = CATS.keys.firstOrNull { has(it, t) } ?: CATS.entries.firstOrNull { (k, p) -> has(p, t.replace(Regex("가계부|얼마|썼어|썼|지출"), "")) && k != "기타" }?.key
        if (catQ != null) items = items.filter { it.getString("cat") == catQ || has(CATS[catQ] ?: catQ, it.getString("memo")) }
        val out = items.filter { !it.optBoolean("inc") }
        val inc = items.filter { it.optBoolean("inc") }
        if (items.isEmpty()) return "$label${if (catQ != null) " $catQ" else ""} 가계부 기록이 없어.\n'점심 8000원 썼어'처럼 말하면 바로 적어 줄게."
        val sb = StringBuilder()
        sb.append("$label${if (catQ != null) " $catQ" else ""} 지출은 **${w(out.sumOf { it.getLong("amt") })}**이야 (${out.size}건).")
        if (inc.isNotEmpty()) sb.append(" 수입은 ${w(inc.sumOf { it.getLong("amt") })}.")
        if (catQ == null && out.isNotEmpty()) {
            val byCat = out.groupBy { it.getString("cat") }.mapValues { e -> e.value.sumOf { it.getLong("amt") } }.entries.sortedByDescending { it.value }
            sb.append("\n" + byCat.joinToString(" · ") { "${it.key} ${w(it.value)}" })
        }
        if (label.startsWith("이번 달")) sb.append(budgetLine(ctx, today))
        if (table) {
            val month = monthItems(ctx, today)
            sb.append("\n\n| 번호 | 날짜 | 내용 | 분류 | 금액 |\n| --- | --- | --- | --- | --- |\n")
            sb.append(items.joinToString("\n") { x ->
                val no = month.indexOfFirst { it.getLong("id") == x.getLong("id") }.let { if (it >= 0) "${it + 1}" else "-" }
                "| $no | ${md(ldt(x.getLong("at")).toLocalDate())} | ${x.getString("memo")}${if (x.optBoolean("auto")) " (카드 알림)" else ""} | ${x.getString("cat")} | ${if (x.optBoolean("inc")) "+" else ""}${w(x.getLong("amt"))} |"
            })
            sb.append("\n\n지우려면 '가계부 3번 지워'처럼 말해 줘.")
        }
        return sb.toString()
    }

    // ═════════════════════ 근무 기록 ═════════════════════

    fun shifts(ctx: Context) = load(ctx, "work")
    fun wage(ctx: Context) = getNum(ctx, "wage")

    /** '9시', '오후 6시 반', '18:30' → 시각. 오전/오후 말이 없으면 now에 가까운 지난 시각으로 */
    private fun timeIn(t: String, base: LocalDateTime): LocalDateTime? {
        val m = Regex("(오전|오후|아침|저녁|밤|새벽|낮)?\\s*(\\d{1,2})\\s*(?::\\s*(\\d{2})|시\\s*(?:(\\d{1,2})\\s*분|(반))?)").find(t) ?: return null
        if (!has("시|:", m.value)) return null
        var h = m.groupValues[2].toInt()
        val mi = m.groupValues[3].toIntOrNull() ?: m.groupValues[4].toIntOrNull() ?: if (m.groupValues[5].isNotEmpty()) 30 else 0
        val ap = m.groupValues[1]
        if (h > 23 || mi > 59) return null
        if (ap in setOf("오후", "저녁", "밤") && h < 12) h += 12
        if (ap == "낮" && h < 6) h += 12
        if (ap in setOf("오전", "새벽", "아침") && h == 12) h = 0
        var at = base.toLocalDate().atTime(h, mi)
        if (ap.isEmpty() && h < 12 && m.groupValues[3].isEmpty()) {
            val pm = at.plusHours(12)
            if (!pm.isAfter(base) && pm.isAfter(at)) at = pm
        }
        return at
    }

    private fun shiftMin(s: JSONObject): Long {
        val e = s.optLong("end"); if (e == 0L) return 0
        return ((e - s.getLong("start")) / 60_000 - s.optLong("rest")).coerceAtLeast(0)
    }

    fun workHandle(ctx: Context, t0: String, now: LocalDateTime = LocalDateTime.now()): String? {
        val t = norm(t0)
        val today = now.toLocalDate()
        // 시급
        Regex("시급\\s*(?:은|을|를|이)?\\s*(${Kit.AMT})").find(t)?.let { m ->
            if (has("부터|까지|일했|근무", t)) return@let
            if (has("얼마|몇|\\?", t) && !has("으로|로\\s*(해|정해|바꿔|설정)|이야$|야$", t)) return@let
            val v = Kit.won(m.groupValues[1]) ?: return@let
            if (v < 1000 || v > 1_000_000) return@let
            setNum(ctx, "wage", v)
            return "시급을 **${w(v)}**으로 정했어. 이제 근무 기록을 볼 때 급여도 같이 계산해 줄게."
        }
        // '20시간 일하고 23만원 받았어 시급 얼마야'는 계산 도구로
        if (has("시급|시간당", t) && has("얼마|몇|계산", t) && Regex("\\d+\\s*시간").containsMatchIn(t) && Regex("\\d\\s*(만|천)?\\s*원").containsMatchIn(t)) return null
        val list = shifts(ctx)
        val open = list.firstOrNull { it.optLong("end") == 0L }
        val question = has("몇|얼마|언제|\\?|하기\\s*싫|길|날씨|옷|준비|늦|지각|버스|지하철|막차", t)
        // 출근 중에 '지금까지 얼마 벌었어'
        if (open != null && has("지금까지|현재까지|몇\\s*시간\\s*째|얼마\\s*벌|일한\\s*지", t) && has("얼마|몇|벌", t)) {
            val min = ((System.currentTimeMillis() - open.getLong("start")) / 60_000).coerceAtLeast(0)
            val wg = wage(ctx)
            return "${Kit.clock(ldt(open.getLong("start")).toLocalTime())}부터 지금까지 **${hm(min)}** 일했어." + (if (wg > 0) " 약 **${w(Math.round(wg * min / 60.0))}**이야." else "")
        }
        // 출근
        if (has("^(지금\\s*|방금\\s*|나\\s*)?((오전|오후|아침|낮)?\\s*\\d{1,2}\\s*(시|:)\\s*(\\d{1,2}\\s*분|반|\\d{2})?\\s*(에)?\\s*)?출근(했어|했다|함|완료|!|\\s*찍어\\s*줘?|\\s*기록(해\\s*줘)?|\\s*할게|\\s*해요|했어요)?$", t) && !question) {
            if (open != null) return "이미 출근 중이야 (${md(ldt(open.getLong("start")).toLocalDate())} ${Kit.clock(ldt(open.getLong("start")).toLocalTime())}부터). 끝나면 '퇴근'이라고 말해 줘."
            var at = timeIn(t, now) ?: now
            if (at.isAfter(now.plusMinutes(5))) at = at.minusDays(1)
            list.add(JSONObject().put("id", nextId()).put("start", ms(at)).put("end", 0L).put("rest", 0L))
            save(ctx, "work", list)
            return "출근 기록했어 (**${Kit.clock(at.toLocalTime())}**). 오늘도 힘내! 끝나면 '퇴근'이라고 말해 줘."
        }
        // 퇴근
        if (has("^(지금\\s*|방금\\s*|나\\s*)?((오전|오후|저녁|밤|낮)?\\s*\\d{1,2}\\s*(시|:)\\s*(\\d{1,2}\\s*분|반|\\d{2})?\\s*(에)?\\s*)?퇴근(했어|했다|함|완료|!|\\s*찍어\\s*줘?|\\s*기록(해\\s*줘)?|\\s*할게|했어요)?(\\s*(휴게|쉬는\\s*시간|점심\\s*시간|밥\\s*시간)\\s*\\S+)?$", t) && !question) {
            if (open == null) return "출근 기록이 없어. '9시부터 6시까지 일했어'처럼 한 번에 말해도 돼."
            var at = timeIn(t.replace(Regex("(휴게|쉬는\\s*시간|점심\\s*시간|밥\\s*시간).*$"), ""), now) ?: now
            val st = ldt(open.getLong("start"))
            if (at.isBefore(st)) at = at.plusDays(1)
            val rest = restMin(t)
            open.put("end", ms(at)).put("rest", rest)
            save(ctx, "work", list)
            val min = shiftMin(open)
            val wg = wage(ctx)
            return "퇴근 기록했어! 오늘은 **${hm(min)}** 일했어 (${Kit.clock(st.toLocalTime())}~${Kit.clock(at.toLocalTime())}${if (rest > 0) ", 쉬는 시간 ${rest}분 뺌" else ""})." +
                (if (wg > 0) " 시급 ${w(wg)}으로 **${w(Math.round(wg * min / 60.0))}**이야." else "\n시급을 알려 주면 급여도 계산해 줄게 ('시급 10320원').") + "\n수고했어!"
        }
        // 한 번에: '오늘 9시부터 6시까지 일했어', '어제 10시~4시 알바'
        Regex("(.*?)(\\d{1,2}\\s*(?::\\s*\\d{2}|시\\s*(?:\\d{1,2}\\s*분|반)?))\\s*(?:부터|~|-|에서)\\s*(.*?\\d{1,2}\\s*(?::\\s*\\d{2}|시\\s*(?:\\d{1,2}\\s*분|반)?))\\s*(?:까지)?\\s*(.*)$").find(t)?.let { m ->
            if (!has("일했|근무|알바|일함|출근|일\\s*했|근무했|했어|기록", t) || question) return@let
            if (!has("일했|근무|알바|일함|일\\s*했", t)) return@let
            val d = dayOf(t, today)
            val sa = rangeClock(m.groupValues[1].takeLast(6) + m.groupValues[2]) ?: return@let
            val sb0 = rangeClock(m.groupValues[3]) ?: return@let
            var stMin = sa.first
            if (!sa.second && stMin / 60 in 1..6) stMin += 12 * 60
            var enMin = sb0.first
            if (!sb0.second && enMin <= stMin) enMin += 12 * 60
            while (enMin <= stMin) enMin += 24 * 60
            val startAt = d.atStartOfDay().plusMinutes(stMin.toLong())
            val endAt = d.atStartOfDay().plusMinutes(enMin.toLong())
            val rest = restMin(t)
            val s = JSONObject().put("id", nextId()).put("start", ms(startAt)).put("end", ms(endAt)).put("rest", rest)
            list.add(s); save(ctx, "work", list)
            val min = shiftMin(s); val wg = wage(ctx)
            return "${md(d)} 근무를 적었어: ${Kit.clock(startAt.toLocalTime())}~${Kit.clock(endAt.toLocalTime())}, **${hm(min)}**${if (rest > 0) " (쉬는 시간 ${rest}분 뺌)" else ""}." +
                (if (wg > 0) " 급여 **${w(Math.round(wg * min / 60.0))}**." else "")
        }
        // 시각 없이 시간만: '어제 5시간 일했어', '오늘 알바 4시간 반'
        Regex("(\\d+(?:\\.\\d+)?)\\s*시간\\s*(반|(\\d+)\\s*분)?").find(t)?.let { m ->
            if (question || has("부터|~|시급|뒤|후|전에|마다", t)) return@let
            if (!(has("일했|일함|근무했|근무함|알바했|알바함", t) || (has("알바|근무", t) && has("했|함", t)))) return@let
            val min = (m.groupValues[1].toDouble() * 60).toLong() + (if (m.groupValues[2] == "반") 30 else m.groupValues[3].toLongOrNull() ?: 0)
            if (min <= 0 || min > 24 * 60) return@let
            val d = dayOf(t, today)
            val st = d.atTime(9, 0)
            val s = JSONObject().put("id", nextId()).put("start", ms(st)).put("end", ms(st.plusMinutes(min))).put("rest", 0L).put("only", true)
            list.add(s); save(ctx, "work", list)
            val wg = wage(ctx)
            return "${md(d)} 근무 **${hm(min)}**을 적었어 (시작·끝 시각 없이 시간만)." + (if (wg > 0) " 급여 **${w(Math.round(wg * min / 60.0))}**." else "")
        }
        // 지우기
        Regex("(?:근무|출근|알바)\\s*(?:기록)?\\s*(\\d+)\\s*번\\s*(?:지워|삭제|취소)").find(t)?.let { m ->
            val month = monthShifts(ctx, today)
            val k = m.groupValues[1].toInt()
            val s = month.getOrNull(k - 1) ?: return "근무 기록 ${k}번은 없어."
            save(ctx, "work", list.filter { it.getLong("id") != s.getLong("id") })
            return "근무 기록 ${k}번(${md(ldt(s.getLong("start")).toLocalDate())})을 지웠어."
        }
        if (has("출근|근무", t) && has("취소|지워|잘못", t) && open != null) {
            save(ctx, "work", list.filter { it.getLong("id") != open.getLong("id") })
            return "방금 출근 기록을 지웠어."
        }
        // '시급 얼마야' → 적어 둔 시급 (없으면 두뇌에게)
        if (has("시급", t) && !has("근무|알바비|급여|월급|일했|일한|주휴|이번|지난|오늘|어제|기록|최저", t) && !Regex("\\d+\\s*시간").containsMatchIn(t)) {
            val wg = wage(ctx)
            return if (wg > 0) "지금 적어 둔 시급은 **${w(wg)}**이야. 바꾸려면 '시급 10320원'처럼 말해 줘." else null
        }
        // 보기
        if (has("근무|알바|일했|일한|시급|급여|월급|알바비|주휴", t) && has("몇\\s*시간|얼마|보여|기록|정리|합계|총|계산|알려|엑셀|표", t)) {
            if (has("최저\\s*시급|최저\\s*임금", t)) return null
            return workSummary(ctx, t, today, table = has("보여|기록|표|엑셀|목록|자세히", t))
        }
        return null
    }

    /** '9시', '오후 6시 반', '18:30' → (분, 오전·오후를 말했는지) */
    private fun rangeClock(s: String): Pair<Int, Boolean>? {
        Regex("(\\d{1,2})\\s*:\\s*(\\d{2})").find(s)?.let { m -> val h = m.groupValues[1].toInt(); val mi = m.groupValues[2].toInt(); if (h < 24 && mi < 60) return (h * 60 + mi) to (h >= 13 || h == 0) }
        val m = Regex("(오전|오후|아침|저녁|밤|새벽|낮)?\\s*(\\d{1,2})\\s*시\\s*(?:(\\d{1,2})\\s*분|(반))?").find(s) ?: return null
        var h = m.groupValues[2].toInt(); val mi = m.groupValues[3].toIntOrNull() ?: if (m.groupValues[4].isNotEmpty()) 30 else 0
        val ap = m.groupValues[1]
        if (h > 24 || mi > 59) return null
        if (ap in setOf("오후", "저녁", "밤") && h < 12) h += 12
        if (ap == "낮" && h < 6) h += 12
        if (ap in setOf("오전", "새벽", "아침") && h == 12) h = 0
        return (h % 24 * 60 + mi) to (ap.isNotEmpty() || h >= 13)
    }

    private fun restMin(t: String): Long {
        val m = Regex("(?:휴게|쉬는\\s*시간|점심\\s*시간|밥\\s*시간|휴식)\\s*(?:은|이)?\\s*((?:\\d+(?:\\.\\d+)?|한|두)\\s*시간(?:\\s*반)?(?:\\s*\\d+\\s*분)?|\\d+\\s*분)").find(t) ?: return 0
        val s = m.groupValues[1]
        var v = 0.0
        Regex("(\\d+(?:\\.\\d+)?|한|두)\\s*시간").find(s)?.let { v += (it.groupValues[1].toDoubleOrNull() ?: if (it.groupValues[1] == "한") 1.0 else 2.0) * 60 }
        if (has("반", s)) v += 30
        Regex("(\\d+)\\s*분").find(s)?.let { v += it.groupValues[1].toDouble() }
        return v.toLong()
    }

    private fun monthShifts(ctx: Context, today: LocalDate) = shifts(ctx).filter { ldt(it.getLong("start")).toLocalDate().let { d -> d.year == today.year && d.monthValue == today.monthValue } }.sortedBy { it.getLong("start") }

    fun workSummary(ctx: Context, t: String, today: LocalDate, table: Boolean): String {
        val (a, b, label) = range(t, today)
        val items = shifts(ctx).filter { it.optLong("end") > 0 }.filter { val d = ldt(it.getLong("start")).toLocalDate(); !d.isBefore(a) && !d.isAfter(b) }.sortedBy { it.getLong("start") }
        val open = shifts(ctx).firstOrNull { it.optLong("end") == 0L }
        if (items.isEmpty()) return "$label 근무 기록이 없어." + (if (open != null) " (지금 출근 중: ${Kit.clock(ldt(open.getLong("start")).toLocalTime())}부터)" else "") +
            "\n'출근', '퇴근'이라고 말하거나 '9시부터 6시까지 일했어'처럼 말하면 적어 줄게."
        val total = items.sumOf { shiftMin(it) }
        val wg = wage(ctx)
        val sb = StringBuilder("$label 근무는 **${items.size}일, ${hm(total)}**이야.")
        if (wg > 0) {
            val base = Math.round(wg * total / 60.0)
            // 주휴수당(대략): 주 15시간 이상이면 (그 주 시간/40)×8×시급, 40시간까지
            val weeks = items.groupBy { ldt(it.getLong("start")).toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) }
            val juhu = weeks.values.sumOf { ws -> val h = ws.sumOf { shiftMin(it) } / 60.0; if (h >= 15) Math.round(minOf(h, 40.0) / 40 * 8 * wg) else 0L }
            sb.append("\n시급 ${w(wg)} 기준 급여 **${w(base)}**")
            if (juhu > 0) sb.append(" + 주휴수당 약 ${w(juhu)} = 약 **${w(base + juhu)}**")
            sb.append("\n(세금·보험료를 빼기 전이고, 주휴수당은 주 15시간 이상 일한 주만 대략 계산했어)")
        } else sb.append("\n시급을 알려 주면 급여도 계산해 줄게 ('시급 10320원').")
        if (open != null) sb.append("\n지금 출근 중이야 (${Kit.clock(ldt(open.getLong("start")).toLocalTime())}부터).")
        if (table) {
            val month = monthShifts(ctx, today)
            sb.append("\n\n| 번호 | 날짜 | 시간 | 일한 시간 |" + (if (wg > 0) " 급여 |" else "") + "\n| --- | --- | --- | --- |" + (if (wg > 0) " --- |" else "") + "\n")
            sb.append(items.joinToString("\n") { s ->
                val no = month.indexOfFirst { it.getLong("id") == s.getLong("id") }.let { if (it >= 0) "${it + 1}" else "-" }
                val st = ldt(s.getLong("start")); val en = ldt(s.optLong("end"))
                "| $no | ${md(st.toLocalDate())} | ${Kit.clock(st.toLocalTime())}~${Kit.clock(en.toLocalTime())} | ${hm(shiftMin(s))} |" + (if (wg > 0) " ${w(Math.round(wg * shiftMin(s) / 60.0))} |" else "")
            })
        }
        return sb.toString()
    }

    // ═════════════════════ 시간표 ═════════════════════

    private const val DAYS = "월화수목금토일"
    fun classes(ctx: Context) = load(ctx, "timetable").sortedWith(compareBy({ it.optLong("day") }, { it.optLong("start") }))

    private fun clockMin(m: Long) = Kit.clock(LocalTime.of((m / 60 % 24).toInt(), (m % 60).toInt()))

    /** 수업 시각: 숫자만 말하면 1~7시는 오후로 */
    private fun classTime(s: String): Long? {
        Regex("(\\d{1,2})\\s*:\\s*(\\d{2})").find(s)?.let { m -> val h = m.groupValues[1].toInt(); val mi = m.groupValues[2].toInt(); if (h < 24 && mi < 60) return (if (h in 1..7) h + 12 else h) * 60L + mi }
        val m = Regex("(오전|오후|아침|저녁|밤)?\\s*(\\d{1,2})\\s*시\\s*(?:(\\d{1,2})\\s*분|(반))?").find(s) ?: return null
        var h = m.groupValues[2].toInt(); val mi = m.groupValues[3].toIntOrNull() ?: if (m.groupValues[4].isNotEmpty()) 30 else 0
        val ap = m.groupValues[1]
        if (h > 23 || mi > 59) return null
        if ((ap in setOf("오후", "저녁", "밤") || (ap.isEmpty() && h in 1..7)) && h < 12) h += 12
        return h * 60L + mi
    }

    private fun dayName(d: Long) = "${DAYS[(d - 1).toInt()]}요일"

    var pendingClear: String? = null

    fun timetableHandle(ctx: Context, t0: String, now: LocalDateTime = LocalDateTime.now()): String? {
        val t = norm(t0)
        val tt = has("시간표|수업|강의|교시|공강", t)
        if (!tt) return null
        val list = classes(ctx).toMutableList()
        // 추가: '시간표 추가: 월 9시 정역학', '월수 1시부터 2시 반 3D설계 시간표에 넣어줘'
        if (has("추가|넣어|등록|저장|적어", t) && (has("시간표", t) || has("\\d\\s*시|\\d:\\d{2}", t)) && !has("할\\s*일|메모|알림|예약|일정", t)) {
            val body = t.replace(Regex("할\\s*일"), " ").replace(Regex("(\\d{1,2})\\s*[~\\-]\\s*(\\d{1,2})\\s*시"), "$1시~$2시").replace(Regex("(?<![가-힣])(나|좀|좀요|요|제발|부탁해|부탁)(?![가-힣])|[!?]"), " ").replace(Regex("시간표\\s*(에|에다|에다가)?|수업\\s*(으로)?|추가해?\\s*줘?|넣어\\s*줘?|등록해?\\s*줘?|저장해?\\s*줘?|적어\\s*줘?|[:：](?!\\s*\\d{2})"), " ").trim()
            val dm = Regex("(?<![가-힣])([월화수목금토일]{1,7})(?:요일)?(?:에|엔|마다)?(?![가-힣])(?:\\s*(?:이랑|랑|하고|,|·|/)\\s*([월화수목금토일]{1,7})(?:요일)?(?:에|엔|마다)?(?![가-힣]))*").find(body) ?: return "무슨 요일 수업인지 같이 말해 줘. 예: '시간표 추가: 월수 9시부터 10시 반 정역학'"
            val days = (dm.value.replace(Regex("요일|이랑|랑|하고|마다|에|엔|[,·/\\s]"), "")).toSet().map { DAYS.indexOf(it) + 1L }.filter { it > 0 }.sorted()
            val rest = body.removeRange(dm.range)
            val tm = Regex("((?:오전|오후|아침|저녁)?\\s*\\d{1,2}\\s*(?::\\s*\\d{2}|시\\s*(?:\\d{1,2}\\s*분|반)?))\\s*(?:(?:부터|~|-|에서)\\s*((?:오전|오후|저녁)?\\s*\\d{1,2}\\s*(?::\\s*\\d{2}|시\\s*(?:\\d{1,2}\\s*분|반)?))\\s*(?:까지)?)?").find(rest)
                ?: return "몇 시 수업인지 같이 말해 줘. 예: '시간표 추가: 월 9시 정역학'"
            val st = classTime(tm.groupValues[1]) ?: return null
            var en = tm.groupValues[2].takeIf { it.isNotBlank() }?.let { classTime(it) } ?: (st + 75)
            if (en <= st) en += 12 * 60
            if (en <= st) en = st + 75
            val nameAll = rest.removeRange(tm.range).replace(Regex("\\s+"), " ").trim().trim(',', ' ', '에', '은', '는', '을', '를')
            if (nameAll.isEmpty()) return "수업 이름도 같이 말해 줘. 예: '시간표 추가: 월 9시 정역학'"
            var name = nameAll; var place = ""
            if (nameAll.contains(",")) { name = nameAll.substringBefore(",").trim(); place = nameAll.substringAfter(",").trim() }
            else {
                val toks = nameAll.split(Regex("\\s+"))
                val k = toks.indexOfFirst { Regex("(관|호|실|동|센터|홀|캠퍼스|강의실)$").containsMatchIn(it) || Regex("\\d{3}|-").containsMatchIn(it) || it.startsWith("(") }
                if (k > 0) { name = toks.take(k).joinToString(" "); place = toks.drop(k).joinToString(" ").trim('(', ')') }
            }
            var id = nextId(); lastId += 20
            days.forEach { d -> list.add(JSONObject().put("id", id++).put("day", d).put("start", st).put("end", en).put("name", name).put("place", place)) }
            save(ctx, "timetable", list)
            return "시간표에 **$name**${eul(name)} 넣었어: ${days.joinToString("·") { DAYS[(it - 1).toInt()].toString() }} ${clockMin(st)}~${clockMin(en)}${if (place.isNotEmpty()) " · $place" else ""}." +
                "\n'오늘 수업 뭐야', '다음 수업', '시간표 보여줘'로 볼 수 있어. 수업 10분 전 알림은 '수업 알림 켜줘'."
        }
        // 지우기
        if (has("지워|삭제|빼", t)) {
            Regex("(\\d+)\\s*번").find(t)?.let { m ->
                val k = m.groupValues[1].toInt(); val c = list.getOrNull(k - 1) ?: return "시간표 ${k}번은 없어."
                save(ctx, "timetable", list.filter { it.getLong("id") != c.getLong("id") })
                return "시간표 ${k}번(${dayName(c.getLong("day"))} ${c.getString("name")})을 지웠어."
            }
            if (has("전부|다\\s*지워|모두|전체", t)) {
                if (list.isEmpty()) return "시간표가 이미 비어 있어."
                save(ctx, "timetable", emptyList())
                return "시간표 ${list.size}개를 모두 지웠어."
            }
            val hit = list.filter { c -> t.contains(c.getString("name")) }
            if (hit.isNotEmpty()) {
                save(ctx, "timetable", list.filter { c -> hit.none { it.getLong("id") == c.getLong("id") } })
                return "시간표에서 ${hit.first().getString("name")} ${hit.size}개를 지웠어."
            }
            return "어떤 수업을 지울지 말해 줘. '시간표 보여줘'로 번호를 보고 '시간표 2번 지워'라고 하면 돼."
        }
        if (has("알림", t)) return null   // 수업 알림은 앱 화면에서 처리
        if (list.isEmpty()) return if (has("뭐|보여|알려|있어|언제|몇|다음", t)) "아직 시간표가 없어. '시간표 추가: 월수 9시부터 10시 반 정역학 공학관 301'처럼 말해 줘." else null
        // 공강
        if (has("공강|빈\\s*시간|쉬는\\s*시간", t)) {
            val day = if (has("내일", t)) now.toLocalDate().plusDays(1) else now.toLocalDate()
            val cs = list.filter { it.getLong("day") == day.dayOfWeek.value.toLong() }.sortedBy { it.getLong("start") }
            val label = if (day == now.toLocalDate()) "오늘" else "내일"
            if (cs.isEmpty()) return "${label}은 수업이 없어서 하루 종일 공강이야!"
            val gaps = cs.zipWithNext().mapNotNull { (x, y) -> val g = y.getLong("start") - x.getLong("end"); if (g >= 30) "${clockMin(x.getLong("end"))}~${clockMin(y.getLong("start"))} (${hm(g)})" else null }
            return if (gaps.isEmpty()) "${label}은 수업 사이에 30분 넘는 공강이 없어. 첫 수업 ${clockMin(cs.first().getLong("start"))}, 마지막 수업 ${clockMin(cs.last().getLong("end"))}에 끝나."
            else "$label 공강은 ${gaps.joinToString(", ")}이야. 마지막 수업은 ${clockMin(cs.last().getLong("end"))}에 끝나."
        }
        // 다음 수업
        if (has("다음\\s*(수업|강의)|이번\\s*수업|지금\\s*수업|곧\\s*수업", t)) {
            val nowMin = now.hour * 60L + now.minute
            for (k in 0..7) {
                val d = now.toLocalDate().plusDays(k.toLong())
                val dow = d.dayOfWeek.value.toLong()
                val c = list.filter { it.getLong("day") == dow && (k > 0 || it.getLong("end") > nowMin) }.minByOrNull { it.getLong("start") } ?: continue
                val st = c.getLong("start")
                val ing = k == 0 && st <= nowMin
                val left = if (k == 0 && !ing) st - nowMin else -1
                val whenW = when { ing -> "지금 수업 중"; k == 0 -> "오늘 ${clockMin(st)} (${if (left >= 60) "${left / 60}시간 ${left % 60}분" else "${left}분"} 뒤)"; k == 1 -> "내일 ${clockMin(st)}"; else -> "${md(d)} ${clockMin(st)}" }
                return "다음 수업은 **${c.getString("name")}**이야 — $whenW${if (c.optString("place").isNotEmpty()) ", ${c.optString("place")}" else ""}." +
                    (if (ing) " (${clockMin(c.getLong("end"))}에 끝나)" else "")
            }
        }
        // 오늘·내일·요일 수업
        val dayQ = when {
            has("오늘", t) -> now.toLocalDate()
            has("내일", t) -> now.toLocalDate().plusDays(1)
            has("모레", t) -> now.toLocalDate().plusDays(2)
            else -> Regex("([월화수목금토일])요일").find(t)?.let { m -> now.toLocalDate().with(TemporalAdjusters.nextOrSame(DayOfWeek.of(DAYS.indexOf(m.groupValues[1]) + 1))) }
        }
        if (dayQ != null && has("수업|강의|시간표|교시", t)) {
            val dow = dayQ.dayOfWeek.value.toLong()
            val cs = list.filter { it.getLong("day") == dow }
            val label = if (dayQ == now.toLocalDate()) "오늘(${dayName(dow)})" else if (dayQ == now.toLocalDate().plusDays(1)) "내일(${dayName(dow)})" else md(dayQ)
            if (cs.isEmpty()) return "${label}은 수업이 없어!"
            return "$label 수업 ${cs.size}개야.\n" + cs.joinToString("\n") { "- ${clockMin(it.getLong("start"))}~${clockMin(it.getLong("end"))} **${it.getString("name")}**${if (it.optString("place").isNotEmpty()) " · ${it.optString("place")}" else ""}" }
        }
        // 전체 보기
        if (has("보여|알려|뭐|정리|전체|목록|표|확인", t)) {
            return "시간표야 (${list.size}개).\n\n| 번호 | 요일 | 시간 | 수업 | 장소 |\n| --- | --- | --- | --- | --- |\n" +
                list.mapIndexed { i, c -> "| ${i + 1} | ${DAYS[(c.getLong("day") - 1).toInt()]} | ${clockMin(c.getLong("start"))}~${clockMin(c.getLong("end"))} | ${c.getString("name")} | ${c.optString("place")} |" }.joinToString("\n") +
                "\n\n고치려면 '시간표 2번 지워' 다음 다시 추가해 줘."
        }
        return null
    }

    // ═════════════════════ 디데이·기념일 (음력도) ═════════════════════
    // '디데이 추가: 일본 여행 2027년 1월 24일', '기념일 추가: 엄마 생일 음력 3월 5일', '디데이 보여줘', '디데이 2번 지워'

    fun ddays(ctx: Context) = load(ctx, "dday")

    /** 다음에 올 날 (매년이면 올해/내년, 음력이면 양력으로 바꿔서) */
    fun nextDate(o: JSONObject, today: LocalDate): LocalDate? {
        val y = o.optLong("y").toInt(); val m = o.optLong("m").toInt(); val d = o.optLong("d").toInt()
        val lunar = o.optBoolean("lunar"); val yearly = o.optBoolean("yearly")
        fun at(year: Int): LocalDate? = if (lunar) Kit.lunarToSolar(year, m, d) ?: Kit.lunarToSolar(year, m, minOf(d, 29)) else try { LocalDate.of(year, m, minOf(d, LocalDate.of(year, m, 1).lengthOfMonth())) } catch (_: Throwable) { null }
        if (!yearly) return at(y)
        for (yy in today.year - 1..today.year + 1) { val x = at(yy) ?: continue; if (!x.isBefore(today)) return x }
        return null
    }

    private fun ddText(o: JSONObject, today: LocalDate): String {
        val nd = nextDate(o, today) ?: return "${o.getString("name")}: 날짜 계산 못 함"
        val k = ChronoUnit.DAYS.between(today, nd)
        val dd = when { k == 0L -> "**오늘!**"; k > 0 -> "**D-$k**"; else -> "D+${-k}" }
        val src = if (o.optBoolean("lunar")) " (음력 ${o.optLong("m")}월 ${o.optLong("d")}일)" else ""
        return "${o.getString("name")} · ${nd.year}년 ${md(nd)}$src · $dd" + if (o.optBoolean("yearly")) " · 매년" else ""
    }

    fun ddayHandle(ctx: Context, t0: String, today: LocalDate = LocalDate.now()): String? {
        val t = norm(t0)
        if (!has("디데이|d-?day|기념일|생일\\s*(저장|추가|등록|기억)|(저장|추가|등록)\\s*.*생일", t)) return null
        val list = ddays(ctx)
        val add = has("추가|저장|등록|넣어|기억|만들어|설정", t) || (has("디데이|d-?day", t) && Regex("\\d{1,2}\\s*월\\s*\\d{1,2}\\s*일").containsMatchIn(t) && !has("며칠|언제|몇|남았|\\?|까지", t))
        if (add) {
            val dm = Regex("(음력\\s*)?(?:(\\d{4})\\s*년\\s*)?(\\d{1,2})\\s*월\\s*(\\d{1,2})\\s*일").find(t)
                ?: return "날짜도 같이 말해 줘. 예: '디데이 추가: 일본 여행 2027년 1월 24일', '기념일 추가: 엄마 생일 음력 3월 5일'"
            val lunar = dm.groupValues[1].isNotEmpty()
            val y = dm.groupValues[2].toIntOrNull()
            val m = dm.groupValues[3].toInt(); val d = dm.groupValues[4].toInt()
            if (m !in 1..12 || d !in 1..31) return null
            val yearly = has("생일|기념일|매년|주년", t) && y == null || has("매년", t)
            var name = t.removeRange(dm.range).replace(Regex("디데이|d-?day|기념일|(?<=\\s|^)(로|으로|에|을|를|은|는)(?=\\s|$)|추가해?\\s*줘?|저장해?\\s*줘?|등록해?\\s*줘?|넣어\\s*줘?|기억해?\\s*줘?|만들어\\s*줘?|설정해?\\s*줘?|매년|[:：,]", RegexOption.IGNORE_CASE), " ")
                .replace(Regex("\\s+"), " ").trim().trim('을', '를', '은', '는', '로', '에').trim()
            if (name.isEmpty()) name = if (has("생일", t)) "생일" else "디데이"
            if (name.startsWith("생일 ")) name = name.removePrefix("생일 ").trim() + " 생일"
            val yy = y ?: run {
                // 해를 안 말했으면 다가오는 날로
                var c = today.year
                val probe = JSONObject().put("y", c.toLong()).put("m", m.toLong()).put("d", d.toLong()).put("lunar", lunar).put("yearly", false)
                if (nextDate(probe, today)?.isBefore(today) == true) c++
                c
            }
            val o = JSONObject().put("id", nextId()).put("name", name).put("y", yy.toLong()).put("m", m.toLong()).put("d", d.toLong()).put("lunar", lunar).put("yearly", yearly)
            if (nextDate(o, today) == null) return "그 날짜는 없는 날이야. 다시 확인해 줘."
            list.add(o); save(ctx, "dday", list)
            return "디데이에 넣었어: ${ddText(o, today)}\n'디데이 보여줘'로 모아 볼 수 있고, 브리핑에도 가까운 날이 나와."
        }
        Regex("(\\d+)\\s*번\\s*(?:지워|삭제|빼)").find(t)?.let { m ->
            val sorted = sortedDdays(ctx, today)
            val k = m.groupValues[1].toInt(); val o = sorted.getOrNull(k - 1) ?: return "디데이 ${k}번은 없어."
            save(ctx, "dday", list.filter { it.getLong("id") != o.getLong("id") })
            return "디데이 ${k}번(${o.getString("name")})을 지웠어."
        }
        if (has("지워|삭제", t)) {
            val hit = list.firstOrNull { t.contains(it.getString("name")) } ?: return "어떤 디데이를 지울지 말해 줘. '디데이 보여줘'로 번호를 보고 '디데이 2번 지워'라고 하면 돼."
            save(ctx, "dday", list.filter { it.getLong("id") != hit.getLong("id") })
            return "디데이 '${hit.getString("name")}'을 지웠어."
        }
        // '크리스마스 디데이 며칠' 같은 건 날짜 계산으로 넘긴다
        if (!has("보여|목록|알려|뭐\\s*있|확인|정리|전부|다가오|가까운|남은", t) && !Regex("^(내\\s*)?(디데이|d-?day|기념일)(들)?$", RegexOption.IGNORE_CASE).matches(t)) return null
        if (list.isEmpty()) return "저장한 디데이가 없어. '디데이 추가: 일본 여행 2027년 1월 24일'처럼 말해 줘."
        val sorted = sortedDdays(ctx, today)
        return "디데이 ${sorted.size}개야.\n" + sorted.mapIndexed { i, o -> "${i + 1}. ${ddText(o, today)}" }.joinToString("\n") + "\n\n지우려면 '디데이 2번 지워'."
    }

    private fun sortedDdays(ctx: Context, today: LocalDate) = ddays(ctx).sortedBy { o -> nextDate(o, today)?.let { d -> if (d.isBefore(today)) Long.MAX_VALUE / 2 + ChronoUnit.DAYS.between(d, today) else ChronoUnit.DAYS.between(today, d) } ?: Long.MAX_VALUE }

    /** 브리핑용: 30일 안의 디데이 */
    fun soonDdays(ctx: Context, today: LocalDate = LocalDate.now()): List<String> = sortedDdays(ctx, today).filter { o ->
        nextDate(o, today)?.let { d -> !d.isBefore(today) && ChronoUnit.DAYS.between(today, d) <= 30 } ?: false }.map { ddText(it, today) }

    // ═════════════════════ 습관 세기 (물·커피·운동…) ═════════════════════

    private val HABITS = linkedMapOf("물" to "잔", "커피" to "잔", "영양제" to "번", "운동" to "번", "스트레칭" to "번", "산책" to "번", "팔굽혀펴기" to "개", "스쿼트" to "개", "윗몸일으키기" to "개", "줄넘기" to "개", "계단" to "층")

    fun habitHandle(ctx: Context, t0: String, today: LocalDate = LocalDate.now()): String? {
        val t = norm(t0)
        val h = HABITS.keys.firstOrNull { Regex("(?<![가-힣])$it").containsMatchIn(t) } ?: return null
        val unit = HABITS[h]!!
        val key = "habit_${h}_$today"
        val goalKey = "habitgoal_$h"
        // 목표
        Regex("목표\\s*(?:는|을|를)?\\s*(\\d+)").find(t)?.let { m ->
            setNum(ctx, goalKey, m.groupValues[1].toLong())
            return "하루 $h 목표를 ${m.groupValues[1]}${unit}으로 정했어. (오늘 지금까지 ${getNum(ctx, key)}${unit})"
        }
        val goal = getNum(ctx, goalKey)
        fun status(n: Long) = "오늘 $h **$n$unit**" + (if (goal > 0) " / 목표 $goal$unit" + (if (n >= goal) " 달성!" else " (${goal - n}$unit 남음)") else "")
        // 묻기
        if (has("몇|얼마나|얼마|확인|기록\\s*보여", t)) {
            if (has("이번\\s*주|일주일", t)) {
                val days = (0L..6L).map { today.minusDays(it) }.reversed()
                val vals = days.map { getNum(ctx, "habit_${h}_$it") }
                return "최근 7일 $h: " + days.zip(vals).joinToString(" · ") { (d, v) -> "${d.monthValue}/${d.dayOfMonth} $v" } + " (합 ${vals.sum()}$unit)"
            }
            return status(getNum(ctx, key)) + "."
        }
        // 세기: '물 한 잔 마셨어', '물 2잔', '팔굽혀펴기 20개 했어', '운동했어'
        val verb = has("마셨|마심|마셔따|마셨다|먹었|먹음|했어|했다|했음|함|완료|끝|다녀왔|올라갔|\\+", t)
        if (!verb) return null
        if (has("마시고\\s*싶|먹고\\s*싶|할까|해야|하자|추천|방법|좋아|효과|\\?", t)) return null
        if (has("원|만원|천원", t)) return null   // 가계부 말
        val nm = Regex("(\\d+|한|두|세|네|다섯|여섯|일곱|여덟|아홉|열)\\s*($unit|잔|번|개|층|세트|회|병|컵)").find(t)
        val add = nm?.groupValues?.get(1)?.let { it.toLongOrNull() ?: mapOf("한" to 1L, "두" to 2L, "세" to 3L, "네" to 4L, "다섯" to 5L, "여섯" to 6L, "일곱" to 7L, "여덟" to 8L, "아홉" to 9L, "열" to 10L)[it] } ?: 1L
        if (add > 1000) return null
        val n = getNum(ctx, key) + add
        setNum(ctx, key, n)
        return "기록했어! " + status(n) + "."
    }

    // ═════════════════════ 집중(공부) 시간 ═════════════════════

    fun focusStart(ctx: Context, minutes: Int) { setNum(ctx, "focusStart", System.currentTimeMillis()); setNum(ctx, "focusPlan", minutes.toLong()) }
    fun focusRunning(ctx: Context) = getNum(ctx, "focusStart") > 0
    fun focusPlan(ctx: Context) = getNum(ctx, "focusPlan")

    /** 집중 끝: 한 시간(분)을 기록하고 돌려줌. 시작 기록이 없으면 -1 */
    fun focusEnd(ctx: Context, now: LocalDateTime = LocalDateTime.now()): Long {
        val st = getNum(ctx, "focusStart"); if (st <= 0) return -1
        setNum(ctx, "focusStart", 0)
        val min = ((System.currentTimeMillis() - st) / 60_000).coerceIn(0, 12 * 60)
        val k = "study_${now.toLocalDate()}"
        setNum(ctx, k, getNum(ctx, k) + min)
        return min
    }

    fun studyToday(ctx: Context, d: LocalDate = LocalDate.now()) = getNum(ctx, "study_$d")

    fun studyHandle(ctx: Context, t0: String, today: LocalDate = LocalDate.now()): String? {
        val t = norm(t0)
        Regex("(?:공부|집중|독서|과제)\\s*(?:를|을)?\\s*(\\d+(?:\\.\\d+)?)\\s*시간\\s*(반|(\\d+)\\s*분)?\\s*(?:동안\\s*)?(?:했|함|끝)|(?:공부|집중|독서|과제)\\s*(?:를|을)?\\s*(\\d+)\\s*분\\s*(?:동안\\s*)?(?:했|함|끝)").find(t)?.let { m ->
            if (has("\\?|몇|얼마|해야|할까", t)) return@let
            val min = if (m.groupValues[4].isNotEmpty()) m.groupValues[4].toLong() else (m.groupValues[1].toDouble() * 60).toLong() + (if (m.groupValues[2] == "반") 30 else m.groupValues[3].toLongOrNull() ?: 0)
            if (min <= 0 || min > 16 * 60) return@let
            val k = "study_$today"
            setNum(ctx, k, getNum(ctx, k) + min)
            return "공부 ${hm(min)} 적었어. 오늘 모두 **${hm(getNum(ctx, k))}**이야. 잘했어!"
        }
        if (!has("공부|집중", t) || !has("몇\\s*시간|얼마나|얼마|시간\\s*(알려|보여)|기록|총", t) || has("방법|잘하|팁|추천", t)) return null
        if (has("이번\\s*주|일주일", t)) {
            val days = (0L..6L).map { today.minusDays(it) }.reversed()
            val vals = days.map { studyToday(ctx, it) }
            return "최근 7일 집중 시간: **${hm(vals.sum())}**\n" + days.zip(vals).joinToString(" · ") { (d, v) -> "${md(d)} ${hm(v)}" }
        }
        val run = getNum(ctx, "focusStart").takeIf { it > 0 }?.let { (System.currentTimeMillis() - it) / 60_000 }
        return "오늘 집중한 시간은 **${hm(studyToday(ctx, today))}**이야." + (if (run != null) " (지금 집중 중: ${hm(run)}째)" else "") +
            "\n'집중 모드 50분'처럼 말하면 방해 금지 켜고 타이머를 맞춰 줄게."
    }

    // ═════════════════════ 오늘 하루 정리 ═════════════════════

    fun isDaySummary(t: String) = has("하루\\s*(정리|요약|기록)|오늘\\s*(하루|기록)\\s*(정리|요약|보여|알려)|오늘\\s*뭐\\s*했(지|는지|더라)|오늘\\s*한\\s*(일|거)\\s*(정리|보여|알려)", t)

    fun daySummary(ctx: Context, d: LocalDate = LocalDate.now()): String {
        val sb = StringBuilder()
        val led = ledger(ctx).filter { ldt(it.getLong("at")).toLocalDate() == d }
        val out = led.filter { !it.optBoolean("inc") }; val inc = led.filter { it.optBoolean("inc") }
        if (led.isNotEmpty()) sb.append("- 가계부: 지출 ${w(out.sumOf { it.getLong("amt") })} (${out.size}건)" + (if (inc.isNotEmpty()) ", 수입 ${w(inc.sumOf { it.getLong("amt") })}" else "") +
            (if (out.isNotEmpty()) " · " + out.joinToString(", ") { it.getString("memo") }.take(60) else "") + "\n")
        val sh = shifts(ctx).filter { ldt(it.getLong("start")).toLocalDate() == d }
        sh.filter { it.optLong("end") > 0 }.takeIf { it.isNotEmpty() }?.let { done ->
            val min = done.sumOf { shiftMin(it) }; val wg = wage(ctx)
            sb.append("- 근무: ${hm(min)}" + (if (wg > 0) " (급여 ${w(Math.round(wg * min / 60.0))})" else "") + "\n")
        }
        sh.firstOrNull { it.optLong("end") == 0L }?.let { sb.append("- 근무: 지금 출근 중 (${Kit.clock(ldt(it.getLong("start")).toLocalTime())}부터)\n") }
        val st = studyToday(ctx, d); if (st > 0) sb.append("- 집중(공부): ${hm(st)}\n")
        val hb = HABITS.entries.mapNotNull { (h, u) -> getNum(ctx, "habit_${h}_$d").takeIf { it > 0 }?.let { "$h $it$u" } }
        if (hb.isNotEmpty()) sb.append("- 습관: ${hb.joinToString(", ")}\n")
        val cls = todayClasses(ctx, d); if (cls.isNotEmpty()) sb.append("- 수업: ${cls.joinToString(", ")}\n")
        return sb.toString().trimEnd()
    }

    fun isWeekSummary(t: String) = has("이번\\s*주|일주일|한\\s*주|주간", t) && has("정리|요약|결산|리포트|어땠|돌아보|기록\\s*보여", t) && !has("날씨|일정|할\\s*일", t)

    fun weekSummary(ctx: Context, today: LocalDate = LocalDate.now()): String {
        val a = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val sb = StringBuilder("이번 주(${md(a)}~${md(today)}) 정리야.\n")
        val led = ledger(ctx).filter { val d = ldt(it.getLong("at")).toLocalDate(); !d.isBefore(a) && !d.isAfter(today) }
        val out = led.filter { !it.optBoolean("inc") }
        if (out.isNotEmpty()) {
            val top = out.groupBy { it.getString("cat") }.mapValues { e -> e.value.sumOf { it.getLong("amt") } }.entries.sortedByDescending { it.value }.take(3)
            sb.append("- 지출: **${w(out.sumOf { it.getLong("amt") })}** (${out.size}건) · 많이 쓴 곳: ${top.joinToString(", ") { "${it.key} ${w(it.value)}" }}\n")
        }
        val sh = shifts(ctx).filter { it.optLong("end") > 0 }.filter { val d = ldt(it.getLong("start")).toLocalDate(); !d.isBefore(a) && !d.isAfter(today) }
        if (sh.isNotEmpty()) { val min = sh.sumOf { shiftMin(it) }; val wg = wage(ctx); sb.append("- 근무: ${sh.size}일, ${hm(min)}" + (if (wg > 0) " (약 ${w(Math.round(wg * min / 60.0))})" else "") + "\n") }
        var d = a; var st = 0L
        while (!d.isAfter(today)) { st += studyToday(ctx, d); d = d.plusDays(1) }
        if (st > 0) sb.append("- 집중(공부): ${hm(st)}\n")
        val hb = HABITS.entries.mapNotNull { (h, u) -> var n = 0L; var x = a; while (!x.isAfter(today)) { n += getNum(ctx, "habit_${h}_$x"); x = x.plusDays(1) }; if (n > 0) "$h $n$u" else null }
        if (hb.isNotEmpty()) sb.append("- 습관: ${hb.joinToString(", ")}\n")
        val soon = soonDdays(ctx, today).take(3)
        if (soon.isNotEmpty()) sb.append("- 다가오는 디데이: ${soon.joinToString(" / ")}\n")
        if (sb.lines().size <= 2) sb.append("이번 주는 아직 기록한 게 없어. '점심 8000원 썼어', '출근', '집중 모드'처럼 말하면 쌓여.")
        return sb.toString().trimEnd()
    }

    /** 브리핑용: 오늘 수업 한 줄들 */
    fun todayClasses(ctx: Context, d: LocalDate = LocalDate.now()): List<String> =
        classes(ctx).filter { it.getLong("day") == d.dayOfWeek.value.toLong() }.map { "${clockMin(it.getLong("start"))} ${it.getString("name")}" + if (it.optString("place").isNotEmpty()) " (${it.optString("place")})" else "" }

    /** 수업 알림용: (요일, 시작 분, 이름) */
    fun classSlots(ctx: Context) = classes(ctx).map { Triple(it.getLong("day").toInt(), it.getLong("start").toInt(), it.getString("name")) }
}
