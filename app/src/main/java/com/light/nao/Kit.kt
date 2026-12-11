package com.light.nao

import java.security.SecureRandom
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToLong

/**
 * 앱이 바로 정확하게 답하는 작은 도구 모음 (0.4.7). 작은 두뇌는 날짜·숫자·무작위를 자주 틀려서 앱이 한다.
 * - 공휴일·음력: 다음 공휴일, 설날·추석·부처님오신날, 대체공휴일, 연휴, 이번 달 공휴일, 오늘 음력, 음력↔양력
 * - 세계 시간: 뉴욕 지금 몇 시, 도쿄 시차, 뉴욕 오전 9시면 한국은
 * - 시간 계산: 3시간 45분 뒤 몇 시, 9시 반부터 6시까지 몇 시간, 90분은 몇 시간
 * - 나이·띠·별자리: 2005년생 몇 살, 올해 무슨 띠, 8월 30일 별자리
 * - 무작위: 동전, 주사위, 1부터 100 중 하나, A B 중 골라, 팀 나누기, 순서 정하기, 로또, 비밀번호, 점심 메뉴
 * - 돈: 더치페이(N빵), 몇 % 올랐어, A는 B의 몇 %, 숫자 한글로 읽기
 * - 학점 평균, 글자 수 세기
 * 음력 표는 한국천문연구원 자료로 만든 파이썬 패키지(korean_lunar_calendar)에서 1940~2049년을 뽑아 넣었다.
 * 안드로이드 기능을 쓰지 않아서 컴퓨터에서 그대로 시험했다.
 */
object Kit {

    private fun has(p: String, t: String) = Regex(p, RegexOption.IGNORE_CASE).containsMatchIn(t)
    private val num = java.text.DecimalFormat("#,##0.##")
    fun n(v: Double): String = num.format(v)
    fun n(v: Long): String = num.format(v)
    private fun norm(t: String) = t.trim().replace(Regex("[?？!.~]+$"), "").trim()

    private fun batchim(w: String): Boolean {
        val c = w.trim().lastOrNull() ?: return false
        if (c in '가'..'힣') return (c - '가') % 28 != 0
        if (c.isDigit()) return c in "013678"
        return false
    }
    private fun eun(w: String) = if (batchim(w)) "은" else "는"
    private fun iya(w: String) = if (batchim(w)) "이야" else "야"
    private fun wd(d: LocalDate) = d.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.KOREAN)
    private fun wds(d: LocalDate) = d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.KOREAN)
    fun ymd(d: LocalDate) = "${d.year}년 ${d.monthValue}월 ${d.dayOfMonth}일 ${wd(d)}"
    private fun md(d: LocalDate) = "${d.monthValue}월 ${d.dayOfMonth}일(${wds(d)})"
    fun clock(t: LocalTime): String {
        val ap = if (t.hour < 12) "오전" else "오후"
        val h = if (t.hour % 12 == 0) 12 else t.hour % 12
        return "$ap $h:${"%02d".format(t.minute)}"
    }

    // ═════════ 한국식 숫자 읽기 ('8만 7천원', '1억 2천만', '12,000') ═════════

    /** 한국식 금액·숫자를 수로. 모르는 글자가 섞이면 null */
    fun won(s0: String): Long? {
        val s = s0.replace(",", "").replace(Regex("\\s+"), "").replace(Regex("(원|원정|₩)$"), "").replace("₩", "")
        if (s.isEmpty()) return null
        if (s.matches(Regex("\\d+(\\.\\d+)?"))) return s.toDouble().roundToLong()
        val tok = Regex("(\\d+(?:\\.\\d+)?)?(억|만|천|백)?")
        var i = 0; var total = 0.0; var section = 0.0; var any = false
        while (i < s.length) {
            val m = tok.matchAt(s, i) ?: return null
            if (m.value.isEmpty()) return null
            val v = m.groupValues[1].toDoubleOrNull()
            when (m.groupValues[2]) {
                "억" -> { total += (section + (v ?: if (section == 0.0) 1.0 else 0.0)) * 1e8; section = 0.0 }
                "만" -> { total += (section + (v ?: if (section == 0.0) 1.0 else 0.0)) * 1e4; section = 0.0 }
                "천" -> section += (v ?: 1.0) * 1000
                "백" -> section += (v ?: 1.0) * 100
                else -> section += v ?: return null
            }
            any = true; i = m.range.last + 1
        }
        return if (any) (total + section).roundToLong() else null
    }

    /** 금액 낱말 (숫자·만·천·억·콤마·원) 정규식 조각 */
    const val AMT = "(?:(?:\\d[\\d,]*(?:\\.\\d+)?\\s*(?:억|만|천|백)?\\s*)+(?:\\d[\\d,]*)?\\s*원?|(?<![가-힣\\d])[만천]\\s*원)"

    private val DIG = arrayOf("", "일", "이", "삼", "사", "오", "육", "칠", "팔", "구")

    /** 123456789 → 일억 이천삼백사십오만 육천칠백팔십구 (formal=true면 일백·일천처럼 '일'을 붙임) */
    fun korean(v0: Long, formal: Boolean = false): String {
        if (v0 == 0L) return "영"
        var v = v0
        val big = arrayOf("", "만", "억", "조", "경")
        val parts = mutableListOf<String>()
        var k = 0
        while (v > 0) {
            val g = (v % 10000).toInt()
            if (g > 0) {
                val sb = StringBuilder()
                val ds = intArrayOf(g / 1000, g / 100 % 10, g / 10 % 10, g % 10)
                val us = arrayOf("천", "백", "십", "")
                for (j in 0..3) {
                    val d = ds[j]
                    if (d == 0) continue
                    if (d == 1 && j < 3 && !formal) sb.append(us[j]) else sb.append(DIG[d]).append(us[j])
                }
                // 만 단위가 '일만'일 때 보통 '만'으로 읽음
                var w = sb.toString()
                if (!formal && k == 1 && w == "일") w = ""
                parts.add(0, w + big[k])
            }
            v /= 10000; k++
        }
        return if (formal) parts.joinToString("") else parts.joinToString(" ")
    }

    fun koreanReply(t0: String): String? {
        val t = norm(t0)
        if (!has("한글로|읽는\\s*법|어떻게\\s*읽|읽어\\s*줘|한자로|금액\\s*표기|원정", t)) return null
        val m = Regex("($AMT)").find(t) ?: return null
        val v = won(m.value) ?: return null
        if (v <= 0 || v >= 1_0000_0000_0000_0000L) return null
        val read = korean(v)
        val formal = korean(v, formal = true)
        val wonWord = if (has("원", m.value) || has("금액|원정|돈", t)) " 원" else ""
        val tail = read + wonWord
        return "${n(v)}${eun(n(v))} **$read**$wonWord${if (batchim(tail)) "이라고" else "라고"} 읽어.\n" +
            "계약서·영수증처럼 금액을 글로 쓸 때는 보통 **금 ${formal}원정**이라고 써."
    }

    // ═════════ 음력 (1940~2049) ═════════

    private const val Y0 = 1940
    private val START = intArrayOf(-10920, -10566, -10182, -9827, -9472, -9088, -8734, -8380, -7996, -7642, -7258, -6904, -6549, -6165, -5810, -5456, -5072, -4718, -4334, -3980, -3626, -3242, -2887, -2533, -2149, -1794, -1440, -1057, -702, -318, 36, 391, 775, 1129, 1483, 1867, 2221, 2605, 2959, 3314, 3698, 4053, 4407, 4791, 5145, 5529, 5883, 6237, 6622, 6976, 7331, 7715, 8069, 8423, 8806, 9161, 9545, 9900, 10254, 10638, 10992, 11346, 11730, 12084, 12439, 12823, 13177, 13562, 13916, 14270, 14654, 15008, 15362, 15746, 16101, 16485, 16839, 17194, 17578, 17932, 18286, 18670, 19024, 19379, 19763, 20117, 20501, 20856, 21210, 21593, 21948, 22302, 22686, 23041, 23425, 23779, 24133, 24517, 24871, 25225, 25609, 25964, 26319, 26703, 27057, 27441, 27795, 28149, 28533, 28887)
    private val LEAP = intArrayOf(0, 6, 0, 0, 4, 0, 0, 2, 0, 7, 0, 0, 5, 0, 0, 3, 0, 8, 0, 0, 6, 0, 0, 4, 0, 0, 3, 0, 7, 0, 0, 5, 0, 0, 4, 0, 8, 0, 0, 6, 0, 0, 4, 0, 10, 0, 0, 6, 0, 0, 5, 0, 0, 3, 0, 8, 0, 0, 5, 0, 0, 4, 0, 0, 2, 0, 7, 0, 0, 5, 0, 0, 3, 0, 9, 0, 0, 5, 0, 0, 4, 0, 0, 2, 0, 6, 0, 0, 5, 0, 0, 3, 0, 11, 0, 0, 6, 0, 0, 5, 0, 0, 2, 0, 7, 0, 0, 5, 0, 0)
    private val MASK = intArrayOf(1323, 2651, 2413, 2922, 6996, 2980, 2889, 6803, 2709, 5419, 1325, 2733, 5482, 3506, 3492, 7497, 3402, 6805, 2710, 1366, 2741, 2773, 1746, 3749, 3749, 3658, 3222, 2715, 5462, 1386, 2905, 5970, 1874, 1829, 5707, 2635, 4779, 685, 1387, 2921, 3497, 3474, 6949, 3365, 6733, 2646, 694, 5549, 1748, 3497, 7570, 3730, 3366, 2646, 2647, 4790, 2906, 1748, 3785, 1865, 1683, 5415, 1323, 2651, 5466, 874, 6997, 2980, 2889, 6803, 2709, 1325, 2653, 2733, 5546, 1490, 3493, 7498, 3402, 2709, 5421, 1366, 2741, 5546, 1746, 3749, 3749, 3658, 3222, 3227, 1370, 2773, 2921, 5970, 1874, 2853, 5707, 2635, 1195, 1371, 1389, 2921, 6994, 3474, 7461, 3365, 2637, 5293, 694, 1461)

    data class LDate(val y: Int, val m: Int, val d: Int, val leap: Boolean) {
        override fun toString() = "음력 ${y}년 ${if (leap) "윤" else ""}${m}월 ${d}일"
    }

    private fun order(i: Int): List<Pair<Int, Boolean>> {
        val out = mutableListOf<Pair<Int, Boolean>>()
        for (m in 1..12) { out.add(m to false); if (LEAP[i] == m) out.add(m to true) }
        return out
    }
    private fun len(i: Int, k: Int) = if ((MASK[i] shr k) and 1 == 1) 30 else 29

    fun lunarToSolar(y: Int, m: Int, d: Int, leap: Boolean = false): LocalDate? {
        val i = y - Y0
        if (i !in START.indices) return null
        var day = START[i].toLong()
        for ((k, ml) in order(i).withIndex()) {
            val l = len(i, k)
            if (ml.first == m && ml.second == leap) return if (d in 1..l) LocalDate.ofEpochDay(day + d - 1) else null
            day += l
        }
        return null
    }

    fun solarToLunar(s: LocalDate): LDate? {
        val e = s.toEpochDay()
        val i = START.indexOfLast { it <= e }
        if (i < 0) return null
        var day = START[i].toLong()
        for ((k, ml) in order(i).withIndex()) {
            val l = len(i, k)
            if (e < day + l) return LDate(Y0 + i, ml.first, (e - day + 1).toInt(), ml.second)
            day += l
        }
        return null
    }

    // ═════════ 공휴일 ═════════

    data class Holiday(val date: LocalDate, val name: String)

    /** 선거일 (법으로 정해진 것만). 임시공휴일은 미리 알 수 없다 */
    private val ELECTIONS = mapOf(
        LocalDate.of(2026, 6, 3) to "전국동시지방선거일",
        LocalDate.of(2028, 4, 12) to "국회의원 선거일",
    )

    fun holidays(year: Int): List<Holiday> {
        val base = mutableListOf<Holiday>()
        fun add(d: LocalDate?, name: String) { if (d != null && d.year == year) base.add(Holiday(d, name)) }
        add(LocalDate.of(year, 1, 1), "신정")
        lunarToSolar(year, 1, 1)?.let { s -> add(s.minusDays(1), "설날 연휴"); add(s, "설날"); add(s.plusDays(1), "설날 연휴") }
        add(LocalDate.of(year, 3, 1), "삼일절")
        add(LocalDate.of(year, 5, 5), "어린이날")
        add(lunarToSolar(year, 4, 8), "부처님오신날")
        add(LocalDate.of(year, 6, 6), "현충일")
        add(LocalDate.of(year, 8, 15), "광복절")
        lunarToSolar(year, 8, 15)?.let { s -> add(s.minusDays(1), "추석 연휴"); add(s, "추석"); add(s.plusDays(1), "추석 연휴") }
        add(LocalDate.of(year, 10, 3), "개천절")
        add(LocalDate.of(year, 10, 9), "한글날")
        add(LocalDate.of(year, 12, 25), "크리스마스")
        ELECTIONS.forEach { (d, nm) -> add(d, nm) }
        val all = base.sortedBy { it.date }.toMutableList()
        val days = all.map { it.date }.toMutableSet()
        fun count(d: LocalDate) = all.count { it.date == d }
        fun nextFree(after: LocalDate): LocalDate {
            var d = after.plusDays(1)
            while (d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY || d in days) d = d.plusDays(1)
            return d
        }
        val subs = mutableListOf<Holiday>()
        // 설날·추석: 연휴가 일요일이나 다른 공휴일과 겹치면 연휴 다음 첫 평일
        for (nm in listOf("설날", "추석")) {
            val block = all.filter { it.name.startsWith(nm) }.map { it.date }.sorted()
            if (block.isEmpty()) continue
            if (block.any { it.dayOfWeek == DayOfWeek.SUNDAY || count(it) > 1 }) {
                val d = nextFree(block.last()); days.add(d); subs.add(Holiday(d, "대체공휴일($nm)"))
            }
        }
        // 삼일절·어린이날·부처님오신날·광복절·개천절·한글날·크리스마스: 토·일이나 다른 공휴일과 겹치면 다음 첫 평일
        val subOk = setOf("삼일절", "어린이날", "부처님오신날", "광복절", "개천절", "한글날", "크리스마스")
        for (h in all.filter { it.name in subOk }) {
            val wk = h.date.dayOfWeek == DayOfWeek.SATURDAY || h.date.dayOfWeek == DayOfWeek.SUNDAY
            if (wk || count(h.date) > 1) {
                val d = nextFree(h.date); days.add(d); subs.add(Holiday(d, "대체공휴일(${h.name})"))
            }
        }
        return (all + subs).sortedBy { it.date }
    }

    private fun isOff(d: LocalDate, hs: Set<LocalDate>) = d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY || d in hs

    private fun offSet(year: Int) = (holidays(year - 1) + holidays(year) + holidays(year + 1)).map { it.date }.toSet()

    /** d가 들어 있는 쉬는 날 묶음 (주말+공휴일) */
    private fun offRun(d: LocalDate): Pair<LocalDate, LocalDate> {
        val hs = offSet(d.year)
        var a = d; var b = d
        while (isOff(a.minusDays(1), hs)) a = a.minusDays(1)
        while (isOff(b.plusDays(1), hs)) b = b.plusDays(1)
        return a to b
    }

    private fun runText(d: LocalDate): String {
        val (a, b) = offRun(d)
        val n = ChronoUnit.DAYS.between(a, b) + 1
        if (n < 3) return ""
        var x = a; var wk = false
        while (!x.isAfter(b)) { if (x.dayOfWeek == DayOfWeek.SATURDAY || x.dayOfWeek == DayOfWeek.SUNDAY) wk = true; x = x.plusDays(1) }
        return if (wk) " 주말까지 붙여서 **${md(a)}~${md(b)} ${n}일 연휴**야." else " **${md(a)}~${md(b)} ${n}일 연휴**야."
    }

    private fun dday(d: LocalDate, today: LocalDate): String {
        val k = ChronoUnit.DAYS.between(today, d)
        return when { k == 0L -> "오늘"; k == 1L -> "내일"; k > 0 -> "D-$k"; else -> "${-k}일 지남" }
    }

    private const val LUNAR_WORDS = "설날|설 ?연휴|구정|추석|한가위|부처님 ?오신 ?날|석가 ?탄신일|석가탄신일|초파일"

    fun holidayReply(t0: String, today: LocalDate = LocalDate.now()): String? {
        val t = norm(t0)
        // 오늘 음력
        if (has("음력", t) && has("오늘|지금|today", t) && !has("생일", t)) {
            val l = solarToLunar(today) ?: return null
            return "오늘(${ymd(today)})은 **${l}**${iya("일")}."
        }
        // 음력 → 양력: '음력 8월 15일 양력으로', '음력 생일 3월 5일 올해 양력 언제'
        Regex("음력\\s*(?:생일\\s*(?:은|이)?\\s*)?(?:(\\d{4})년\\s*)?(윤\\s*)?(\\d{1,2})월\\s*(\\d{1,2})일").find(t)?.let { m ->
            val m1 = m.groupValues[3].toInt(); val d1 = m.groupValues[4].toInt(); val leap = m.groupValues[2].isNotEmpty()
            val y = m.groupValues[1].toIntOrNull()
            val years = if (y != null) listOf(y) else {
                val base = if (has("내년", t)) today.year + 1 else if (has("작년", t)) today.year - 1 else today.year
                if (has("올해|내년|작년", t)) listOf(base) else listOf(today.year, today.year + 1)
            }
            val out = years.mapNotNull { yy ->
                val s = lunarToSolar(yy, m1, d1, leap) ?: if (d1 == 30) lunarToSolar(yy, m1, 29, leap)?.let { it } else null
                s?.let { "- ${yy}년 음력 ${if (leap) "윤" else ""}${m1}월 ${d1}일 → **양력 ${ymd(it)}**" + (if (lunarToSolar(yy, m1, d1, leap) == null) " (그해 ${m1}월은 29일까지라 29일로 셈)" else "") }
            }
            if (out.isEmpty()) return "음력 ${if (leap) "윤" else ""}${m1}월 ${d1}일은 ${years.joinToString("·")}년에 없는 날이야. (윤달은 몇 년에 한 번만 있어)"
            return out.joinToString("\n")
        }
        // 양력 → 음력
        Regex("(?:양력\\s*)?(?:(\\d{4})년\\s*)?(\\d{1,2})월\\s*(\\d{1,2})일\\s*(?:은|는|이|가)?\\s*음력(?:으로)?").find(t)?.let { m ->
            val y = m.groupValues[1].toIntOrNull() ?: today.year
            val s = try { LocalDate.of(y, m.groupValues[2].toInt(), m.groupValues[3].toInt()) } catch (_: Throwable) { return null }
            val l = solarToLunar(s) ?: return null
            return "양력 ${ymd(s)}은 **${l}**${iya("일")}."
        }
        val lunarWord = has(LUNAR_WORDS, t)
        val holiWord = has("공휴일|빨간\\s*날|쉬는\\s*날|연휴|대체\\s*공휴일", t)
        if (!lunarWord && !holiWord) return null
        if (has("근무|출근|알바|영업|문\\s*(열|닫)|택배|병원|은행|마트|휴무", t) && !lunarWord) return null
        // 설날·추석·부처님오신날
        if (lunarWord) {
            val key = when { has("추석|한가위", t) -> "추석"; has("설날|설\\s*연휴|구정", t) -> "설날"; else -> "부처님오신날" }
            val yMatch = Regex("(\\d{4})년").find(t)?.groupValues?.get(1)?.toIntOrNull()
            fun find(y: Int) = holidays(y).filter { it.name == key || it.name.startsWith("$key ") || it.name == "대체공휴일($key)" }
            var y = yMatch ?: if (has("내년", t)) today.year + 1 else today.year
            var hs = find(y)
            if (yMatch == null && !has("내년|올해", t) && hs.isNotEmpty() && hs.maxOf { it.date } < today) { y++; hs = find(y) }
            val main = hs.firstOrNull { it.name == key } ?: return null
            val sb = StringBuilder()
            sb.append("${y}년 $key${eun(key)} **${ymd(main.date)}**${iya("일")} (${dday(main.date, today)}).")
            if (key != "부처님오신날") {
                val block = hs.filter { !it.name.startsWith("대체") }.map { it.date }.sorted()
                sb.append("\n- 연휴: ${md(block.first())}~${md(block.last())}")
            }
            hs.firstOrNull { it.name.startsWith("대체") }?.let { sb.append("\n- 대체공휴일: ${md(it.date)}") }
            val (ra, rb) = offRun(main.date)
            val rn = ChronoUnit.DAYS.between(ra, rb) + 1
            if (rn >= 2) sb.append("\n- 쉬는 날: ${md(ra)}~${md(rb)} **${rn}일**" + if (rn >= 3) " (주말 포함)".takeIf { (ra..rb).let { _ -> true } && listOf(ra, rb).any { it.dayOfWeek == DayOfWeek.SATURDAY || it.dayOfWeek == DayOfWeek.SUNDAY } } ?: "" else "")
            return sb.toString().trim()
        }
        // 다음 연휴 (3일 이상 쉬는 날)
        if (has("연휴", t) && has("다음|언제|남은|가까운", t)) {
            val hs = offSet(today.year) + offSet(today.year + 1)
            var d = today
            repeat(800) {
                if (isOff(d, hs)) {
                    val (a, b) = offRun(d)
                    val n = ChronoUnit.DAYS.between(a, b) + 1
                    if (n >= 3) {
                        val names = (holidays(a.year) + holidays(b.year)).filter { !it.date.isBefore(a) && !it.date.isAfter(b) }.map { it.name.replace(" 연휴", "") }.distinct()
                        val now = if (!a.isAfter(today)) " 지금 연휴 중이야!" else ""
                        return "다음 연휴는 **${md(a)}~${md(b)} ${n}일**이야 (${names.joinToString(", ")}, ${dday(a, today)}).$now"
                    }
                    d = b.plusDays(1)
                } else d = d.plusDays(1)
            }
            return null
        }
        // 이번 달 / N월 / 올해 / 내년 공휴일 목록
        val monthM = Regex("(\\d{1,2})월").find(t)?.groupValues?.get(1)?.toIntOrNull()
        val yearM = Regex("(\\d{4})년").find(t)?.groupValues?.get(1)?.toIntOrNull()
        if (has("목록|다 알려|전부|모두|정리|보여|뭐 ?있|며칠 ?있|몇 ?(개|일|번)|언제 ?언제", t) || monthM != null || has("이번\\s*달|다음\\s*달|올해|내년", t) && !has("다음\\s*(공휴일|빨간|쉬는)", t)) {
            val y = yearM ?: if (has("내년", t)) today.year + 1 else today.year
            val mon = monthM ?: if (has("이번\\s*달", t)) today.monthValue else if (has("다음\\s*달", t)) today.plusMonths(1).monthValue else null
            val yy = if (yearM == null && !has("올해|작년", t) && ((has("다음\\s*달", t) && today.monthValue == 12) || (monthM != null && monthM < today.monthValue))) today.year + 1 else y
            val list = holidays(yy).filter { (mon == null || it.date.monthValue == mon) && !(has("남은|앞으로", t) && it.date.isBefore(today)) }
            if (list.isEmpty()) return "${yy}년 ${if (mon != null) "${mon}월에는" else "에는"} 공휴일이 없어. (주말만 쉬어)"
            val head = "${yy}년${if (mon != null) " ${mon}월" else ""} 공휴일 ${list.size}일이야."
            return head + "\n\n| 날짜 | 이름 |\n| --- | --- |\n" + list.joinToString("\n") { "| ${md(it.date)} | ${it.name} |" } +
                "\n\n(정부가 따로 정하는 임시공휴일은 빠져 있을 수 있어)"
        }
        // 다음 공휴일
        if (!has("언제|다음|며칠|남았|가까운|무슨\\s*날|있어|있나|알려|뭐야|뭐지", t)) return null
        val all = (holidays(today.year) + holidays(today.year + 1)).filter { !it.date.isBefore(today) }
        val h = all.firstOrNull() ?: return null
        if (h.date == today) return "오늘이 **${h.name}**${iya(h.name)}!${runText(h.date)}"
        return "다음 공휴일은 **${ymd(h.date)} ${h.name}**${iya(h.name)} (${dday(h.date, today)}).${runText(h.date)}"
    }

    // ═════════ 세계 시간 ═════════

    private val CITIES = linkedMapOf(
        "뉴욕|워싱턴|보스턴|마이애미|애틀랜타|필라델피아|미국 동부|미동부" to "America/New_York",
        "로스앤젤레스|엘에이|LA|샌프란시스코|시애틀|라스베이거스|라스베가스|미국 서부|미서부|실리콘밸리" to "America/Los_Angeles",
        "시카고|댈러스|휴스턴|미국 중부" to "America/Chicago", "덴버" to "America/Denver", "하와이|호놀룰루" to "Pacific/Honolulu",
        "밴쿠버" to "America/Vancouver", "토론토|몬트리올|캐나다" to "America/Toronto", "멕시코" to "America/Mexico_City",
        "상파울루|브라질" to "America/Sao_Paulo", "런던|영국" to "Europe/London", "파리|프랑스" to "Europe/Paris",
        "베를린|독일|프랑크푸르트|뮌헨" to "Europe/Berlin", "로마|이탈리아|밀라노" to "Europe/Rome", "마드리드|바르셀로나|스페인" to "Europe/Madrid",
        "암스테르담|네덜란드" to "Europe/Amsterdam", "취리히|스위스" to "Europe/Zurich", "프라하|체코" to "Europe/Prague", "빈|오스트리아" to "Europe/Vienna",
        "모스크바|러시아" to "Europe/Moscow", "이스탄불|튀르키예|터키" to "Europe/Istanbul", "두바이|아랍에미리트" to "Asia/Dubai",
        "뉴델리|인도|뭄바이" to "Asia/Kolkata", "방콕|태국|푸껫|치앙마이" to "Asia/Bangkok", "하노이|호치민|다낭|베트남|나트랑|푸꾸옥" to "Asia/Ho_Chi_Minh",
        "싱가포르" to "Asia/Singapore", "쿠알라룸푸르|말레이시아|코타키나발루" to "Asia/Kuala_Lumpur", "자카르타|인도네시아" to "Asia/Jakarta", "발리" to "Asia/Makassar",
        "마닐라|필리핀|세부|보라카이" to "Asia/Manila", "베이징|상하이|중국|칭다오|광저우|선전" to "Asia/Shanghai", "홍콩|마카오" to "Asia/Hong_Kong",
        "타이베이|대만" to "Asia/Taipei", "도쿄|오사카|교토|일본|후쿠오카|삿포로|오키나와|나고야" to "Asia/Tokyo",
        "시드니|멜버른|호주" to "Australia/Sydney", "브리즈번" to "Australia/Brisbane", "퍼스" to "Australia/Perth",
        "오클랜드|뉴질랜드" to "Pacific/Auckland", "괌" to "Pacific/Guam", "사이판" to "Pacific/Saipan", "카이로|이집트" to "Africa/Cairo",
        "몽골|울란바토르" to "Asia/Ulaanbaatar", "블라디보스토크" to "Asia/Vladivostok", "서울|한국" to "Asia/Seoul",
    )

    private fun gap(z: ZoneId, now: ZonedDateTime): String {
        val seoul = now.withZoneSameInstant(ZoneId.of("Asia/Seoul")).offset.totalSeconds
        val there = now.withZoneSameInstant(z).offset.totalSeconds
        val diff = (seoul - there) / 60
        if (diff == 0) return "한국이랑 같은 시간이야"
        val h = Math.abs(diff) / 60; val m = Math.abs(diff) % 60
        val hm = (if (h > 0) "${h}시간" else "") + (if (m > 0) " ${m}분" else "")
        return "한국보다 ${hm.trim()} ${if (diff > 0) "느려" else "빨라"}"
    }

    private data class CityHit(val name: String, val zone: ZoneId, val pos: Int)

    private fun citiesIn(t: String): List<CityHit> {
        val out = mutableListOf<CityHit>()
        for ((p, z) in CITIES) Regex(p).findAll(t).forEach { m -> if (out.none { it.zone.id == z }) out.add(CityHit(m.value, ZoneId.of(z), m.range.first)) }
        return out.sortedBy { it.pos }
    }

    fun worldTimeReply(t0: String, now: ZonedDateTime = ZonedDateTime.now(ZoneId.of("Asia/Seoul"))): String? {
        val t = norm(t0)
        if (!has("몇\\s*시|몇시|시차|시각|현지\\s*시간|지금\\s*시간|시간\\s*(좀\\s*)?(알려|몇|확인)|시간\\s*(이야|은|는)?$", t)) return null
        if (has("날씨|걸려|가는|비행|기차|버스|운전|소요|타고|몇\\s*시간\\s*(걸|이면|정도)|영업|오픈|문\\s*(열|닫)|열어|닫아|공연|경기|방송|출발|도착|일정|여행|짜\\s*줘|짜야|계획|코스|공부|수업|근무", t)) return null
        val hits = citiesIn(t)
        val foreign = hits.firstOrNull { it.zone.id != "Asia/Seoul" } ?: return null
        val korea = hits.firstOrNull { it.zone.id == "Asia/Seoul" }
        // '뉴욕 오전 9시면 한국은 몇 시' / '한국 오후 3시면 런던은'
        Regex("(오전|오후|아침|저녁|밤|새벽)?\\s*(\\d{1,2})\\s*시\\s*(?:(\\d{1,2})\\s*분|(반))?\\s*(?:이면|면|일\\s*때|일때)").find(t)?.let { m ->
            var h = m.groupValues[2].toInt(); val mi = m.groupValues[3].toIntOrNull() ?: if (m.groupValues[4].isNotEmpty()) 30 else 0
            val ap = m.groupValues[1]
            if (ap in setOf("오후", "저녁", "밤") && h < 12) h += 12
            if (ap in setOf("오전", "새벽", "아침") && h == 12) h = 0
            if (h > 23 || mi > 59) return null
            val p = m.range.first
            val srcIsKorea = korea != null && korea.pos < p && (foreign.pos > p || korea.pos > foreign.pos)
            val src = if (srcIsKorea) ZoneId.of("Asia/Seoul") else foreign.zone
            val dst = if (srcIsKorea) foreign.zone else ZoneId.of("Asia/Seoul")
            val srcName = if (srcIsKorea) "한국" else foreign.name
            val dstName = if (srcIsKorea) foreign.name else "한국"
            val day = now.withZoneSameInstant(src).toLocalDate()
            val at = ZonedDateTime.of(day, LocalTime.of(h, mi), src).withZoneSameInstant(dst)
            val dd = ChronoUnit.DAYS.between(day, at.toLocalDate())
            val dayW = when (dd) { 0L -> "같은 날"; 1L -> "다음 날"; -1L -> "전날"; else -> "${dd}일 차이" }
            return "$srcName ${clock(LocalTime.of(h, mi))}${eun("시")} $dstName **$dayW ${clock(at.toLocalTime())}**야. (${foreign.name}${eun(foreign.name)} ${gap(foreign.zone, now)})"
        }
        val there = now.withZoneSameInstant(foreign.zone)
        val dd = ChronoUnit.DAYS.between(now.toLocalDate(), there.toLocalDate())
        val dayW = when { dd > 0 -> " (한국보다 날짜가 하루 빨라)"; dd < 0 -> " (한국보다 날짜가 하루 늦어)"; else -> "" }
        return "${foreign.name}${eun(foreign.name)} 지금 **${there.monthValue}월 ${there.dayOfMonth}일 ${wd(there.toLocalDate())} ${clock(there.toLocalTime())}**야.$dayW\n${gap(foreign.zone, now)}." +
            (if (foreign.zone.rules.isDaylightSavings(there.toInstant())) " (지금 서머타임 중)" else "")
    }

    // ═════════ 시간 계산 ═════════

    private val KNUM = mapOf("한" to 1, "두" to 2, "세" to 3, "네" to 4, "다섯" to 5, "여섯" to 6, "일곱" to 7, "여덟" to 8, "아홉" to 9, "열" to 10, "열한" to 11, "열두" to 12)
    private fun kn(s: String): Int? = s.toIntOrNull() ?: KNUM[s]

    /** '3시간 45분', '1시간 반', '90분' → 분 */
    private fun durMin(s: String): Long? {
        var total = 0.0; var any = false
        Regex("(\\d+(?:\\.\\d+)?|한|두|세|네|다섯|여섯|일곱|여덟|아홉|열|열한|열두)\\s*(일|시간|분|초)(\\s*반)?").findAll(s).forEach { m ->
            val v = m.groupValues[1].toDoubleOrNull() ?: kn(m.groupValues[1])?.toDouble() ?: return@forEach
            total += when (m.groupValues[2]) { "일" -> v * 1440; "시간" -> v * 60 + (if (m.groupValues[3].isNotEmpty()) 30 else 0); "분" -> v; else -> v / 60 }
            any = true
        }
        return if (any) total.roundToLong() else null
    }

    private fun hm(min: Long): String {
        val d = min / 1440; val h = min % 1440 / 60; val m = min % 60
        return listOfNotNull(if (d > 0) "${d}일" else null, if (h > 0) "${h}시간" else null, if (m > 0) "${m}분" else null).joinToString(" ").ifEmpty { "0분" }
    }

    /** '9시 반', '오후 6시', '18:30' → 분(0~1439)와 오전/오후를 말했는지 */
    private fun clockOf(s: String): Pair<Int, Boolean>? {
        Regex("(\\d{1,2})\\s*:\\s*(\\d{2})").find(s)?.let { m -> val h = m.groupValues[1].toInt(); val mi = m.groupValues[2].toInt(); if (h < 24 && mi < 60) return (h * 60 + mi) to (h >= 13 || h == 0) }
        val m = Regex("(오전|오후|아침|낮|저녁|밤|새벽)?\\s*(\\d{1,2}|한|두|세|네|다섯|여섯|일곱|여덟|아홉|열한|열두|열)\\s*시\\s*(?:(\\d{1,2})\\s*분|(반))?").find(s) ?: return null
        var h = kn(m.groupValues[2]) ?: return null
        val mi = m.groupValues[3].toIntOrNull() ?: if (m.groupValues[4].isNotEmpty()) 30 else 0
        val ap = m.groupValues[1]
        if (ap in setOf("오후", "저녁", "밤") && h < 12) h += 12
        if (ap == "낮" && h < 6) h += 12
        if (ap in setOf("오전", "새벽", "아침") && h == 12) h = 0
        if (h > 24 || mi > 59) return null
        return (h % 24 * 60 + mi) to (ap.isNotEmpty() || h >= 13)
    }

    fun timeReply(t0: String, now: LocalDateTime = LocalDateTime.now()): String? {
        val t = norm(t0)
        // N시간 M분 뒤/후/전 몇 시
        Regex("((?:(?:\\d+(?:\\.\\d+)?|한|두|세|네|다섯|여섯|일곱|여덟|아홉|열|열한|열두)\\s*(?:시간|분)(?:\\s*반)?\\s*)+)\\s*(뒤|후|전|있다가|지나면)").find(t)?.let { m ->
            if (!has("몇\\s*시|몇시|언제|시각", t)) return@let
            val d = durMin(m.groupValues[1]) ?: return@let
            val back = m.groupValues[2] == "전"
            val at = if (back) now.minusMinutes(d) else now.plusMinutes(d)
            val day = when (ChronoUnit.DAYS.between(now.toLocalDate(), at.toLocalDate())) { 0L -> ""; 1L -> "내일 "; -1L -> "어제 "; else -> "${at.monthValue}월 ${at.dayOfMonth}일 " }
            return "지금(${clock(now.toLocalTime())})부터 ${hm(d)} ${if (back) "전" else "뒤"}는 **$day${clock(at.toLocalTime())}**야."
        }
        // A시부터 B시까지 몇 시간
        Regex("(.+?)(?:부터|에서)\\s*(.+?)(?:까지)\\s*(?:몇\\s*시간|얼마나|몇\\s*분|시간\\s*(?:이|은)?\\s*(?:얼마|몇))").find(t)?.let { m ->
            val a = clockOf(m.groupValues[1]) ?: return@let
            val b = clockOf(m.groupValues[2]) ?: return@let
            var diff = b.first - a.first
            if (diff <= 0) diff += if (!b.second && diff + 720 > 0) 720 else 1440
            val pay = Regex("시급\\s*($AMT)").find(t)?.let { won(it.groupValues[1]) }
            return "${clock(LocalTime.of(a.first / 60, a.first % 60))}부터 ${clock(LocalTime.of((a.first + diff) / 60 % 24, (a.first + diff) % 60))}까지 **${hm(diff.toLong())}**이야." +
                (if (pay != null) "\n시급 ${n(pay)}원이면 ${n((pay * diff / 60.0).roundToLong())}원이야." else "")
        }
        // 90분은 몇 시간 / 2.5시간은 몇 분 / 10000초는
        Regex("^(\\d+(?:\\.\\d+)?)\\s*(초|분|시간|일)\\s*(?:은|는|이면|면)?\\s*(?:몇|며칠)?\\s*(초|분|시간|일)").find(t.replace(Regex("\\s*(이야|야|돼|이지|일까|정도|쯤)$"), ""))?.let { m ->
            if (m.groupValues[2] == m.groupValues[3]) return@let
            val v = m.groupValues[1].toDouble()
            val sec = mapOf("초" to 1.0, "분" to 60.0, "시간" to 3600.0, "일" to 86400.0)
            val r = v * sec[m.groupValues[2]]!! / sec[m.groupValues[3]]!!
            val tot = (v * sec[m.groupValues[2]]!!).roundToLong()
            val pretty = if (tot >= 60 && m.groupValues[2] in setOf("초", "분")) " (${hm(tot / 60)}${if (tot % 60 > 0) " ${tot % 60}초" else ""})" else ""
            return "${n(v)}${m.groupValues[2]}${eun(m.groupValues[2])} **${n(Math.round(r * 100) / 100.0)}${m.groupValues[3]}**${iya(m.groupValues[3])}.$pretty"
        }
        return null
    }

    // ═════════ 나이·띠·별자리 ═════════

    private val STEM = arrayOf("갑", "을", "병", "정", "무", "기", "경", "신", "임", "계")
    private val BRANCH = arrayOf("자", "축", "인", "묘", "진", "사", "오", "미", "신", "유", "술", "해")
    private val ANIMAL = arrayOf("쥐", "소", "호랑이", "토끼", "용", "뱀", "말", "양", "원숭이", "닭", "개", "돼지")
    private val COLOR = arrayOf("푸른", "푸른", "붉은", "붉은", "황금", "황금", "흰", "흰", "검은", "검은")

    fun ganji(y: Int): String = STEM[Math.floorMod(y - 4, 10)] + BRANCH[Math.floorMod(y - 4, 12)] + "년"
    fun animal(y: Int): String = ANIMAL[Math.floorMod(y - 4, 12)]

    private fun birthYear(s: String, today: LocalDate): Int? {
        Regex("(\\d{4})\\s*년생").find(s)?.let { return it.groupValues[1].toInt() }
        Regex("(?<!\\d)(\\d{2})\\s*년생").find(s)?.let { val yy = it.groupValues[1].toInt(); return if (yy <= today.year % 100) 2000 + yy else 1900 + yy }
        return null
    }

    private val SIGNS = listOf(
        Triple(1, 20, "물병자리"), Triple(2, 19, "물고기자리"), Triple(3, 21, "양자리"), Triple(4, 20, "황소자리"), Triple(5, 21, "쌍둥이자리"),
        Triple(6, 22, "게자리"), Triple(7, 23, "사자자리"), Triple(8, 23, "처녀자리"), Triple(9, 23, "천칭자리"), Triple(10, 23, "전갈자리"),
        Triple(11, 23, "사수자리"), Triple(12, 22, "염소자리"),
    )
    fun sign(m: Int, d: Int): String {
        var s = "염소자리"
        for ((mm, dd, nm) in SIGNS) if (m > mm || (m == mm && d >= dd)) s = nm
        if (m == 1 && d < 20) s = "염소자리"
        return s
    }

    fun ageReply(t0: String, today: LocalDate = LocalDate.now()): String? {
        val t = norm(t0)
        // 별자리
        if (has("별자리", t)) {
            val m = Regex("(\\d{1,2})\\s*월\\s*(\\d{1,2})\\s*일").find(t) ?: return null
            val mo = m.groupValues[1].toInt(); val d = m.groupValues[2].toInt()
            if (mo !in 1..12 || d !in 1..31) return null
            val s = sign(mo, d)
            return "${mo}월 ${d}일${eun("일")} **$s**${iya(s)}."
        }
        // 띠·간지
        if (has("무슨\\s*띠|몇\\s*띠|띠야|띠는|띠가|띠\\s*(알려|뭐)|간지|무슨\\s*해(야|지|\\b)|갑자|년생.*띠", t)) {
            val by = birthYear(t, today)
            val y = by ?: Regex("(\\d{4})\\s*년").find(t)?.groupValues?.get(1)?.toInt() ?: if (has("내년", t)) today.year + 1 else if (has("작년", t)) today.year - 1 else today.year
            val who = if (by != null) "${by}년생${eun("생")}" else "${y}년${eun("년")}"
            return "$who **${animal(y)}띠**${iya("띠")}. (${ganji(y)}, ${COLOR[Math.floorMod(y - 4, 10)]} ${animal(y)}의 해)" +
                (if (by != null) "\n띠는 보통 설날(음력 1월 1일)을 기준으로 바뀌어서, 1~2월 초에 태어났으면 앞 해 띠일 수도 있어." else "")
        }
        // N살이면 몇 년생
        Regex("(?:만\\s*)?(\\d{1,3})\\s*살\\s*(?:이면|은|는)?\\s*몇\\s*년생").find(t)?.let { m ->
            val a = m.groupValues[1].toInt()
            return "올해(${today.year}년) 만 ${a}살이면 생일이 지났으면 **${today.year - a}년생**, 아직 안 지났으면 **${today.year - a - 1}년생**이야."
        }
        if (!has("살|나이", t)) return null
        // 생일까지 정확히: '2005년 8월 30일생 몇 살'
        Regex("(\\d{4})\\s*년\\s*(\\d{1,2})\\s*월\\s*(\\d{1,2})\\s*일").find(t)?.let { m ->
            val b = try { LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) } catch (_: Throwable) { return null }
            if (b.isAfter(today)) return null
            val man = ChronoUnit.YEARS.between(b, today)
            var next = b.withYear(today.year); if (next.isBefore(today)) next = next.plusYears(1)
            val left = ChronoUnit.DAYS.between(today, next)
            return "${ymd(b)}에 태어났으면 오늘 **만 ${man}살**이야." +
                (if (left == 0L) " 오늘이 생일이야!" else " 다음 생일까지 ${left}일 남았어.") +
                "\n(살아온 날: ${n(ChronoUnit.DAYS.between(b, today) + 1)}일째)"
        }
        val y = birthYear(t, today) ?: return null
        if (y > today.year) return null
        val a = today.year - y
        return "${y}년생은 올해(${today.year}년) 생일이 지났으면 **만 ${a}살**, 아직 안 지났으면 **만 ${a - 1}살**이야.\n(옛날식 세는 나이로는 ${a + 1}살, 연 나이는 ${a}살)"
    }

    // ═════════ 무작위 ═════════

    private val rnd = SecureRandom()

    private val MENUS = listOf("김치찌개", "된장찌개", "제육볶음", "돈가스", "짜장면", "짬뽕", "국밥", "비빔밥", "라면", "햄버거", "초밥", "쌀국수",
        "떡볶이", "치킨", "피자", "칼국수", "냉면", "부대찌개", "순두부찌개", "김밥", "마라탕", "카레", "덮밥", "샌드위치", "파스타", "닭갈비", "삼겹살", "우동")

    private fun splitItems(s: String): List<String> {
        val cleaned = s.replace(Regex("(이랑|랑|하고|아니면|이나|또는|or|vs|VS|/|,|·|그리고)"), ",")
        var items = cleaned.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        if (items.size < 2) items = s.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return items.map { it.replace(Regex("(중에서|중에|중)$"), "").trim() }.filter { it.isNotEmpty() }.distinct()
    }

    fun randomReply(t0: String): String? {
        val t = norm(t0)
        if (has("동전", t) && has("던져|던지|굴려|앞면|뒷면|돌려", t)) return "동전을 던졌어… **${if (rnd.nextBoolean()) "앞면" else "뒷면"}**!"
        if (has("주사위", t) && has("굴려|던져|던지|돌려|굴리", t)) {
            val k = (Regex("(\\d+)\\s*개").find(t)?.groupValues?.get(1)?.toIntOrNull() ?: kn(Regex("(한|두|세|네|다섯)\\s*개").find(t)?.groupValues?.get(1) ?: "") ?: 1).coerceIn(1, 10)
            val v = List(k) { rnd.nextInt(6) + 1 }
            return "" + v.joinToString(", ") { "**$it**" } + (if (k > 1) " (합 ${v.sum()})" else "")
        }
        if (has("로또", t) && has("번호|뽑|추천|골라|찍어|만들", t)) {
            val k = (Regex("(\\d+)\\s*(?:개|줄|게임|장)").find(t)?.groupValues?.get(1)?.toIntOrNull() ?: 1).coerceIn(1, 5)
            val lines = List(k) { (1..45).shuffled(rnd).take(6).sorted().joinToString(" ") { "%2d".format(it).trim() } }
            return "로또 번호야 (재미로만!)\n" + lines.mapIndexed { i, l -> "${i + 1}. **$l**" }.joinToString("\n")
        }
        if (has("비밀번호|패스워드|password", t) && has("만들어|생성|추천|뽑아|랜덤|정해|지어", t)) {
            val len = (Regex("(\\d+)\\s*(?:자리|자|글자)").find(t)?.groupValues?.get(1)?.toIntOrNull() ?: 16).coerceIn(8, 64)
            val easy = has("쉬운|외우기|기억", t)
            val sets = if (easy) listOf("abcdefghjkmnpqrstuvwxyz", "23456789") else listOf("ABCDEFGHJKLMNPQRSTUVWXYZ", "abcdefghijkmnopqrstuvwxyz", "23456789", "!@#\$%^&*-_=+")
            val all = sets.joinToString("")
            val chars = sets.map { it[rnd.nextInt(it.length)] }.toMutableList()
            while (chars.size < len) chars.add(all[rnd.nextInt(all.length)])
            chars.shuffle(rnd)
            return "새 비밀번호 (${len}자리): `${chars.joinToString("")}`\n나오는 이 비밀번호를 어디에도 저장하지 않아. 쓸 거면 금고에 직접 넣어 둬."
        }
        // 숫자 범위
        Regex("(\\d+)\\s*(?:부터|에서|~|-)\\s*(\\d+)\\s*(?:까지|사이)?\\s*(?:중에|중|사이에|에서)?\\s*(?:(\\d+)\\s*개)?\\s*(?:아무|랜덤|무작위|하나|숫자|뽑|골라|정해)").find(t)?.let { m ->
            val a = m.groupValues[1].toLong(); val b = m.groupValues[2].toLong()
            if (b <= a || b - a > 1_000_000_000) return null
            val k = (m.groupValues[3].toIntOrNull() ?: 1).coerceIn(1, minOf(20L, b - a + 1).toInt())
            val picks = generateSequence { a + (rnd.nextDouble() * (b - a + 1)).toLong() }.distinct().take(k).toList()
            return "${n(a)}부터 ${n(b)}까지 중에서: " + picks.joinToString(", ") { "**${n(it)}**" }
        }
        // 팀 나누기
        if (has("(\\d+|두|세|네|다섯)\\s*(개\\s*)?(팀|조|편)|팀\\s*(을\\s*)?(나눠|나누|짜)|조\\s*(를\\s*)?(나눠|짜)|편\\s*(을\\s*)?(나눠|갈라|먹)", t) && has("나눠|나누|짜\\s*줘|짜줘|갈라|먹어", t)) {
            val k = Regex("(\\d+)\\s*(?:팀|조|편|개\\s*팀)").find(t)?.groupValues?.get(1)?.toIntOrNull()
                ?: kn(Regex("(두|세|네|다섯)\\s*(?:팀|조|편)").find(t)?.groupValues?.get(1) ?: "") ?: 2
            val body = t.replace(Regex("[:：]"), " ").replace(Regex("(\\d+|두|세|네|다섯)\\s*(?:개\\s*)?(?:팀|조|편)\\s*(?:으로|로)?"), " ")
                .replace(Regex("팀|조|편|나눠\\s*줘|나눠|나누기|나누어|짜\\s*줘|갈라\\s*줘|랜덤(으로)?|무작위(로)?|좀|해\\s*줘|사람|명"), " ")
            val names = splitItems(body).filter { it.length in 1..12 && !has("^(을|를|이|가|은|는|로|으로|에|중)$", it) }
            if (names.size < 2 || k < 2 || k > names.size) return if (names.size < 2) "나눌 사람 이름을 같이 말해 줘. 예: '민찬 병규 도윤 동훈 2팀으로 나눠줘'" else null
            val sh = names.shuffled(rnd)
            val teams = List(k) { i -> sh.filterIndexed { j, _ -> j % k == i } }
            return "${k}팀으로 나눴어!\n" + teams.mapIndexed { i, tm -> "- ${i + 1}팀: **${tm.joinToString(", ")}**" }.joinToString("\n")
        }
        // 순서 정하기
        if (has("순서|차례|순번", t) && has("정해|뽑아|섞어|랜덤|무작위", t)) {
            val body = t.replace(Regex("[:：]"), " ").replace(Regex("순서|차례|순번|정해\\s*줘|정해|뽑아\\s*줘|섞어\\s*줘|랜덤(으로)?|무작위(로)?|좀|발표|를|을"), " ")
            val names = splitItems(body).filter { it.length in 1..12 }
            if (names.size < 2) return "순서를 정할 이름을 같이 말해 줘. 예: '민찬 병규 도윤 발표 순서 정해줘'"
            return "순서는 이렇게!\n" + names.shuffled(rnd).mapIndexed { i, s -> "${i + 1}. **$s**" }.joinToString("\n")
        }
        // 메뉴 고르기
        if (has("(아침|점심|저녁|야식|메뉴).*(골라|정해|뽑아|랜덤)|뭐\\s*먹(을지|을까).*(골라|정해|뽑아)|메뉴\\s*추천\\s*(랜덤|아무거나)", t) && !has("중에|중에서|중\\s|아니면|랑|vs", t)) {
            val pick = MENUS.shuffled(rnd).take(3)
            return "오늘은 **${pick[0]}** 어때? (다른 후보: ${pick[1]}, ${pick[2]})"
        }
        // A B C 중에 골라
        Regex("(.+?)\\s*(?:중에서|중에|중|둘\\s*중|셋\\s*중)\\s*(?:하나\\s*(?:만)?\\s*)?(?:골라|뽑아|정해|선택해|찍어|랜덤)").find(t)?.let { m ->
            val items = splitItems(m.groupValues[1].replace(Regex("^(그냥|아무거나|랜덤으로|너가|네가)\\s*"), ""))
                .filter { !Regex("^(이|그|저|셋|둘|넷|다섯|이거|저거|그거|것|거|중|이것|저것|그것|이\\s*중|여기|이\\s*셋|이\\s*둘)$").matches(it) }
            if (items.size < 2 || items.size > 20) return@let
            return "**${items[rnd.nextInt(items.size)]}**! (후보: ${items.joinToString(", ")})"
        }
        return null
    }

    // ═════════ 돈: 더치페이, 증감률, 비율 ═════════

    fun moneyReply(t0: String): String? {
        val t = norm(t0)
        // 더치페이: '8만 7천원 3명이 나누면', '12만원 4명 n빵', '더치페이 87000원 3명'
        if (has("나누면|나눠|나누기|n빵|엔빵|N빵|더치|각자|1/n|1인당|한\\s*사람당|인당", t) && has("명|사람|인", t)) {
            val pm = Regex("(\\d+|두|세|네|다섯|여섯|일곱|여덟|아홉|열)\\s*(?:명|사람|인)").find(t) ?: return null
            val people = kn(pm.groupValues[1]) ?: return null
            val rest = t.removeRange(pm.range)
            val am = Regex(AMT).findAll(rest).map { it.value.trim() }.filter { won(it) != null && won(it)!! >= 100 }.firstOrNull() ?: return null
            val total = won(am) ?: return null
            if (people < 2 || people > 100) return null
            val exact = total.toDouble() / people
            val up100 = (ceil(exact / 100) * 100).toLong()
            val up10 = (ceil(exact / 10) * 10).toLong()
            val sb = StringBuilder("${n(total)}원을 ${people}명이 나누면 1인당 **${n(exact)}원**이야.")
            if (total % people != 0L) {
                sb.append("\n- 10원 단위로 올리면 1인당 ${n(up10)}원 (모으면 ${n(up10 * people - total)}원 남음)")
                sb.append("\n- 100원 단위로 올리면 1인당 ${n(up100)}원 (모으면 ${n(up100 * people - total)}원 남음)")
            } else if (exact % 100 != 0.0) sb.append("\n- 100원 단위로 올리면 1인당 ${n(up100)}원 (모으면 ${n(up100 * people - total)}원 남음)")
            return sb.toString()
        }
        // 증감률: 'A에서 B로 오르면 몇 %', 'A가 B 되면 몇 퍼센트 올라'
        Regex("($AMT)\\s*(?:에서|이|가)\\s*($AMT)\\s*(?:로|으로)?\\s*(?:되면|오르면|올라가면|내리면|떨어지면|줄면|늘면|바뀌면|됐으면|됐어|올랐|내렸|떨어졌)").find(t)?.let { m ->
            if (!has("%|퍼|몇|얼마|비율", t)) return@let
            val a = won(m.groupValues[1]) ?: return@let; val b = won(m.groupValues[2]) ?: return@let
            if (a == 0L) return@let
            val r = (b - a).toDouble() / a * 100
            val rr = Math.round(r * 100) / 100.0
            return "${n(a)}에서 ${n(b)}${if (batchim(n(b))) "으로" else "로"} 바뀌면 **${if (r >= 0) "${n(rr)}% 올라" else "${n(-rr)}% 내려"}**. (차이 ${n(Math.abs(b - a))})"
        }
        // 비율: 'A는 B의 몇 %', 'B 중에 A는 몇 %'
        Regex("($AMT)\\s*(?:은|는|이|가)\\s*($AMT)\\s*(?:의|에서)\\s*몇\\s*(?:%|퍼|프로|퍼센트)").find(t)?.let { m ->
            val a = won(m.groupValues[1]) ?: return@let; val b = won(m.groupValues[2]) ?: return@let
            if (b == 0L) return@let
            return "${n(a)}${eun(n(a))} ${n(b)}의 **${n(Math.round(a.toDouble() / b * 10000) / 100.0)}%**야."
        }
        Regex("($AMT)\\s*(?:중에|중|에서)\\s*($AMT)\\s*(?:은|는|이|가|이면|면)?\\s*몇\\s*(?:%|퍼|프로|퍼센트)").find(t)?.let { m ->
            val b = won(m.groupValues[1]) ?: return@let; val a = won(m.groupValues[2]) ?: return@let
            if (b == 0L) return@let
            return "${n(b)} 중 ${n(a)}${eun(n(a))} **${n(Math.round(a.toDouble() / b * 10000) / 100.0)}%**야."
        }
        return null
    }

    // ═════════ 수학 조금 (합, 팩토리얼) · 신발 사이즈 ═════════

    fun mathReply(t0: String): String? {
        val t = norm(t0)
        if (has("코드|파이썬|프로그램|함수|짜\\s*줘", t)) return null
        Regex("(\\d+)\\s*(?:부터|에서)\\s*(\\d+)\\s*까지\\s*(?:다\\s*|모두\\s*|전부\\s*)?(?:더하면|더한\\s*(?:값|거|것)|합|합계|더해)").find(t)?.let { m ->
            val a = m.groupValues[1].toLong(); val b = m.groupValues[2].toLong()
            if (b < a || b - a > 100_000_000) return null
            val sum = (a + b) * (b - a + 1) / 2
            return "${n(a)}부터 ${n(b)}까지 더하면 **${n(sum)}**이야. ((처음 + 끝) × 개수 ÷ 2 = (${n(a)} + ${n(b)}) × ${n(b - a + 1)} ÷ 2)"
        }
        Regex("(\\d{1,2})\\s*(?:팩토리얼|!)").find(t)?.let { m ->
            if (!has("팩토리얼|\\d\\s*!\\s*(은|는|이|가|값|$)", t)) return@let
            val k = m.groupValues[1].toInt(); if (k > 25) return null
            var v = java.math.BigInteger.ONE
            for (i in 2..k) v = v.multiply(java.math.BigInteger.valueOf(i.toLong()))
            return "$k! = **${java.text.DecimalFormat("#,##0").format(v)}**"
        }
        // 신발: '270 미국 사이즈', '신발 9 사이즈는 몇 mm'
        if (has("신발|운동화|사이즈", t) && has("미국|us|유에스|mm|밀리|한국", t)) {
            Regex("(2[2-9]\\d|3[0-1]\\d)\\s*(?:mm|밀리)?").find(t)?.let { m ->
                val mm = m.groupValues[1].toInt()
                val men = (mm - 180) / 10.0; val women = men + 1.5
                return "${mm}mm는 미국 사이즈로 남성 **${n(men)}**, 여성 **${n(women)}** 정도야. (브랜드마다 조금 달라)"
            }
            Regex("(?:us|미국)?\\s*(\\d{1,2}(?:\\.5)?)\\s*(?:사이즈|호)?").findAll(t).mapNotNull { it.groupValues[1].toDoubleOrNull() }.firstOrNull { it in 4.0..15.0 }?.let { us ->
                val women = has("여성|여자|우먼|w", t)
                val mm = Math.round(((if (women) us - 1.5 else us) * 10 + 180))
                return "미국 ${if (women) "여성" else "남성"} ${n(us)} 사이즈는 **${mm}mm** 정도야. (브랜드마다 조금 달라)"
            }
        }
        return null
    }

    // ═════════ 지금 몇 시 · 오늘 날짜 · 잠 계산 ═════════

    fun nowReply(t0: String, now: LocalDateTime = LocalDateTime.now()): String? {
        val t = norm(t0)
        if (has("뉴욕|런던|도쿄|파리|미국|일본|중국|영국|시차|현지", t)) return null
        if (Regex("^(지금|현재|혹시|짐|지굼|지금은|아니\\s*지금)?\\s*(몇\\s*시|몇시|시간)\\s*(야|이야|지|돼|됐어|냐|냐고|냐구|니|임|예요|에요|인데|알려\\s*줘?|인지\\s*알려\\s*줘?)?$").matches(t.replace(Regex("^(아\\s*|야\\s*|나오야\\s*)"), "")))
            return "지금은 **${clock(now.toLocalTime())}**이야. (${now.monthValue}월 ${now.dayOfMonth}일 ${wd(now.toLocalDate())})"
        if (Regex("^(오늘|지금)\\s*(은|이)?\\s*(며칠|몇\\s*일|날짜|무슨\\s*요일|몇\\s*월\\s*며칠|무슨\\s*날)\\s*(이야|야|이지|지|인지|알려\\s*줘?|예요|에요)?$").matches(t) ||
            Regex("^(오늘\\s*)?(날짜|요일)\\s*(알려\\s*줘?|뭐야|좀)$").matches(t)) {
            val d = now.toLocalDate()
            val l = solarToLunar(d)
            val h = holidays(d.year).firstOrNull { it.date == d }
            return "오늘은 **${ymd(d)}**이야." + (if (l != null) " (음력 ${if (l.leap) "윤" else ""}${l.m}월 ${l.d}일)" else "") + (if (h != null) " 오늘은 ${h.name}!" else "")
        }
        // 잠 계산: '7시에 일어나려면 몇 시에 자야 해', '지금 자면 몇 시에 일어나'
        if (has("일어나|기상", t) && has("자야|잠들|누워야|자면", t)) {
            val m = Regex("(오전|아침|새벽)?\\s*(\\d{1,2})\\s*시\\s*(?:(\\d{1,2})\\s*분|(반))?\\s*(?:에)?\\s*(?:일어나|기상)").find(t)
            if (m != null && has("몇\\s*시|언제", t)) {
                var h = m.groupValues[2].toInt(); val mi = m.groupValues[3].toIntOrNull() ?: if (m.groupValues[4].isNotEmpty()) 30 else 0
                if (h == 12 && m.groupValues[1].isNotEmpty()) h = 0
                val wake = LocalTime.of(h % 24, mi)
                val opts = listOf(6, 5, 4).map { c -> wake.minusMinutes(c * 90L + 15) }
                return "${clock(wake)}에 개운하게 일어나려면 이 시간에 누워 봐 (잠드는 데 15분, 잠 한 바퀴 90분 기준):\n" +
                    opts.mapIndexed { i, x -> "- **${clock(x)}** (${listOf(6, 5, 4)[i]}바퀴, ${listOf(9, 7.5, 6)[i]}시간)" }.joinToString("\n")
            }
            if (has("지금\\s*자면|지금\\s*누우면", t)) {
                val base = now.toLocalTime().plusMinutes(15)
                return "지금 자면 이 시간에 일어나면 개운해 (90분 잠 바퀴 기준):\n" + listOf(4, 5, 6).joinToString("\n") { c -> "- **${clock(base.plusMinutes(c * 90L))}** (${c}바퀴)" }
            }
        }
        return null
    }

    // ═════════ 공학 계산: 삼각함수·로그, 표준 대기, 배터리 ═════════

    private fun sig(v: Double): String = if (Math.abs(v) < 1e-12) "0" else java.math.BigDecimal(v).round(java.math.MathContext(8)).stripTrailingZeros().toPlainString()

    fun sciReply(t0: String): String? {
        val t = norm(t0).lowercase()
        val m = Regex("^(sin|cos|tan|asin|acos|atan|arcsin|arccos|arctan|log|ln|사인|코사인|탄젠트|로그)\\s*\\(?\\s*(-?\\d+(?:\\.\\d+)?)\\s*(도|°|deg|rad|라디안)?\\s*\\)?\\s*(은|는|값|=|이|가)?\\s*(얼마|몇|계산|뭐)?.*$").find(t) ?: return null
        val f = when (m.groupValues[1]) { "사인" -> "sin"; "코사인" -> "cos"; "탄젠트" -> "tan"; "로그" -> "log"; "arcsin" -> "asin"; "arccos" -> "acos"; "arctan" -> "atan"; else -> m.groupValues[1] }
        val x = m.groupValues[2].toDouble()
        val rad = m.groupValues[3] in setOf("rad", "라디안")
        val a = if (rad) x else Math.toRadians(x)
        val (v, unit) = when (f) {
            "sin" -> Math.sin(a) to ""; "cos" -> Math.cos(a) to ""
            "tan" -> { if (!rad && Math.abs((x % 180 + 180) % 180 - 90) < 1e-9) return "tan ${n(x)}°는 정의되지 않아 (무한대로 커져)."; Math.tan(a) to "" }
            "asin" -> { if (x !in -1.0..1.0) return "asin은 -1~1 사이 값만 돼."; Math.toDegrees(Math.asin(x)) to "°" }
            "acos" -> { if (x !in -1.0..1.0) return "acos는 -1~1 사이 값만 돼."; Math.toDegrees(Math.acos(x)) to "°" }
            "atan" -> Math.toDegrees(Math.atan(x)) to "°"
            "log" -> { if (x <= 0) return "로그는 0보다 큰 수만 돼."; Math.log10(x) to "" }
            else -> { if (x <= 0) return "ln은 0보다 큰 수만 돼."; Math.log(x) to "" }
        }
        val shown = if (f in setOf("sin", "cos", "tan")) "$f ${n(x)}${if (rad) " rad" else "°"}" else if (f in setOf("asin", "acos", "atan")) "$f ${n(x)}" else "$f ${n(x)}"
        return "$shown = **${sig(v)}$unit**" + (if (f in setOf("sin", "cos", "tan") && !rad) " (각도는 도(°)로 계산했어. 라디안이면 'sin 1 rad')" else if (f == "log") " (밑이 10인 상용로그)" else "")
    }

    /** 국제 표준 대기(ISA): 고도 → 기온·기압·밀도 (11km까지는 기온 감률 6.5°C/km) */
    fun isaReply(t0: String): String? {
        val t = norm(t0)
        if (!has("표준\\s*대기|isa\\b|국제\\s*표준\\s*대기", t)) return null
        val m = Regex("(\\d+(?:[.,]\\d+)*)\\s*(ft|피트|feet|m|미터|km|킬로)").find(t) ?: return "고도를 같이 말해 줘. 예: '표준대기 고도 3000m', 'ISA 10000ft'"
        val v = m.groupValues[1].replace(",", "").toDouble()
        val hm = when (m.groupValues[2]) { "ft", "피트", "feet" -> v * 0.3048; "km", "킬로" -> v * 1000; else -> v }
        if (hm < -500 || hm > 20000) return "표준 대기는 -500m~20km까지만 계산해 줄게."
        val (temp, press) = if (hm <= 11000) {
            val tk = 288.15 - 0.0065 * hm
            tk to 101325 * Math.pow(tk / 288.15, 5.25588)
        } else {
            val p11 = 101325 * Math.pow(216.65 / 288.15, 5.25588)
            216.65 to p11 * Math.exp(-9.80665 * (hm - 11000) / (287.053 * 216.65))
        }
        val rho = press / (287.053 * temp)
        return "고도 ${n(v)}${m.groupValues[2]}" + (if (m.groupValues[2] in setOf("m", "미터")) "" else "(약 ${n(Math.round(hm).toDouble())}m)") + " 표준 대기야.\n" +
            "- 기온: **${"%.1f".format(temp - 273.15)}°C**\n- 기압: **${"%.1f".format(press / 100)}hPa** (${"%.2f".format(press / 3386.389)}inHg)\n" +
            "- 공기 밀도: **${"%.4f".format(rho)}kg/m³** (해면의 ${"%.0f".format(rho / 1.225 * 100)}%)\n" +
            "(해면 15°C·1013.25hPa에서 시작해 11km까지 1km마다 6.5°C 내려가는 국제 표준 대기(ISA) 기준)"
    }

    /** '20시간 일하고 23만원 받았어 시급 얼마야' */
    fun wageReply(t0: String): String? {
        val t = norm(t0)
        if (!has("시급|시간당|한\\s*시간에", t) || !has("얼마|몇|계산", t)) return null
        val h = Regex("(\\d+(?:\\.\\d+)?)\\s*시간(\\s*반)?").find(t) ?: return null
        val hours = h.groupValues[1].toDouble() + if (h.groupValues[2].isNotEmpty()) 0.5 else 0.0
        val am = Regex(AMT).findAll(t.removeRange(h.range)).map { it.value.trim() }.firstOrNull { has("원|만|천", it) && (won(it) ?: 0) >= 1000 }?.let { won(it) } ?: return null
        if (hours <= 0) return null
        val w = am / hours
        val min = 10320.0
        return "${n(am)}원 ÷ ${n(hours)}시간 = 시급 **${n(Math.round(w).toDouble())}원**이야.\n" +
            (if (w >= min) "2026년 최저시급 10,320원보다 ${n(Math.round(w - min).toDouble())}원 높아." else "2026년 최저시급 10,320원보다 ${n(Math.round(min - w).toDouble())}원 낮아. 주휴수당이나 세금이 빠졌는지 확인해 봐.") +
            "\n저장하려면 '시급 ${Math.round(w)}원'이라고 말해 줘."
    }

    /** 배터리: mAh·V → Wh, 비행기 반입 기준, 드론 비행 시간 */
    fun batteryReply(t0: String): String? {
        val t = norm(t0)
        val mah = Regex("(\\d[\\d,.]*\\s*만?)\\s*(mah|미리암페어|밀리암페어)", RegexOption.IGNORE_CASE).find(t)?.groupValues?.get(1)?.let { won(it.replace(" ", ""))?.toDouble() }
        if (mah == null && has("보조\\s*배터리|배터리|미리암페어|mah", t) && has("반입|기내|비행기|들고\\s*타|수하물|위탁", t) && !Regex("\\d+(\\.\\d+)?\\s*wh", RegexOption.IGNORE_CASE).containsMatchIn(t))
            return "보조배터리는 용량(Wh)으로 정해져. 보통 보조배터리(3.7V) 기준으로:\n- 약 27,000mAh(100Wh) 이하: **기내에 들고 탈 수 있어**\n- 27,000~43,000mAh(100~160Wh): 항공사 승인 필요 (보통 2개까지)\n- 그보다 크면: 들고 탈 수 없어\n어떤 경우든 위탁 수하물(부치는 짐)에는 넣으면 안 돼. 용량을 숫자로 말해 주면(예: 20000mAh) 바로 계산해 줄게."
        val whGiven = Regex("(\\d+(?:\\.\\d+)?)\\s*wh", RegexOption.IGNORE_CASE).find(t)?.groupValues?.get(1)?.toDoubleOrNull()
        if (mah == null && whGiven == null) return null
        val volt = Regex("(\\d+(?:\\.\\d+)?)\\s*v(?![a-z])", RegexOption.IGNORE_CASE).find(t)?.groupValues?.get(1)?.toDoubleOrNull()
            ?: Regex("(\\d)\\s*s(?![a-z])", RegexOption.IGNORE_CASE).find(t)?.groupValues?.get(1)?.toIntOrNull()?.let { it * 3.7 }
        val amp = Regex("(\\d+(?:\\.\\d+)?)\\s*a(?![a-z])", RegexOption.IGNORE_CASE).find(t.replace(Regex("(?i)mah"), ""))?.groupValues?.get(1)?.toDoubleOrNull()
        val sb = StringBuilder()
        val v = volt ?: 3.7
        val wh = whGiven ?: (mah!! * v / 1000)
        if (whGiven == null) sb.append("${n(mah!!)}mAh × ${n(v)}V = **${"%.1f".format(wh)}Wh**" + (if (volt == null) " (전압을 안 말해서 보조배터리 보통 전압 3.7V로 셈)" else "") + "\n")
        if (has("비행기|기내|반입|항공|공항|들고\\s*타|수하물|위탁", t) || (volt == null && amp == null)) {
            sb.append(when {
                wh <= 100 -> "- 비행기: **기내에 들고 탈 수 있어** (100Wh 이하). 위탁 수하물(부치는 짐)에는 넣으면 안 돼."
                wh <= 160 -> "- 비행기: 100~160Wh라 **항공사 승인을 받아야** 기내에 들고 탈 수 있어 (보통 1인 2개까지). 위탁은 안 돼."
                else -> "- 비행기: 160Wh가 넘어서 **들고 탈 수 없어**."
            } + "\n")
        }
        if (amp != null && amp > 0) {
            val ah = (mah ?: (wh * 1000 / v)) / 1000
            val min = ah / amp * 60 * 0.8
            sb.append("- ${n(amp)}A로 쓰면 약 **${"%.1f".format(min)}분** (배터리를 80%까지만 쓴다고 보고 계산)\n")
        }
        return sb.toString().trim().ifEmpty { null }
    }

    // ═════════ 평균·통계, 비율로 나누기, 할인 전 가격, 부가세 ═════════

    fun statsReply(t0: String): String? {
        val t = norm(t0)
        if (!has("평균|합계|총합|최댓값|최솟값|최대값|최소값|중간값|중앙값|표준\\s*편차|분산", t) || has("학점|평점|gpa|키|몸무게|기온|날씨|월급|연봉", t)) return null
        val nums = Regex("(?<![\\d.])-?\\d+(?:\\.\\d+)?").findAll(t.replace(",", " ")).map { it.value.toDouble() }.toList()
        if (nums.size < 2 || nums.size > 200) return null
        val avg = nums.average()
        val sorted = nums.sorted()
        val med = if (sorted.size % 2 == 1) sorted[sorted.size / 2] else (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) / 2
        val sd = Math.sqrt(nums.sumOf { (it - avg) * (it - avg) } / nums.size)
        return "숫자 ${nums.size}개: 평균 **${n(Math.round(avg * 100) / 100.0)}** · 합계 ${n(nums.sum())} · 최대 ${n(sorted.last())} · 최소 ${n(sorted.first())} · 중간값 ${n(med)} · 표준편차 ${n(Math.round(sd * 100) / 100.0)}"
    }

    fun moneyMoreReply(t0: String): String? {
        val t = norm(t0).replace(Regex("(\\d)\\s*(퍼센트|퍼|프로)"), "$1%")
        // 'A를 3:2로 나누면'
        Regex("($AMT)\\s*(?:을|를)?\\s*(\\d+(?:\\s*:\\s*\\d+)+)\\s*(?:로|으로)?\\s*(?:나누|나눠|분배)").find(t)?.let { m ->
            val total = won(m.groupValues[1]) ?: return@let
            val parts = m.groupValues[2].split(":").map { it.trim().toLong() }
            val sum = parts.sum(); if (sum <= 0) return@let
            val shares = parts.map { total * it / sum.toDouble() }
            return "${n(total)}${if (has("원", m.groupValues[1])) "원" else ""}을 ${m.groupValues[2].replace(" ", "")}로 나누면: " + shares.mapIndexed { i, v -> "${i + 1}번 **${n(Math.round(v).toDouble())}**" }.joinToString(" · ")
        }
        // 할인 전 가격: '30% 할인해서 21000원이면 원래 얼마'
        Regex("(\\d+(?:\\.\\d+)?)\\s*%\\s*(?:할인|세일|싸게)[^\\d]{0,10}?($AMT)").find(t)?.let { m ->
            if (!has("원래|정가|원가|할인\\s*전|본래", t)) return@let
            val p = m.groupValues[1].toDouble(); val price = won(m.groupValues[2]) ?: return@let
            if (p <= 0 || p >= 100) return@let
            val orig = price / (1 - p / 100)
            return "${n(p)}% 할인해서 ${n(price)}원이면 원래 가격은 **${n(Math.round(orig).toDouble())}원**이야. (할인된 금액 ${n(Math.round(orig - price).toDouble())}원)"
        }
        // 부가세: '11000원 부가세', '공급가 10000원 부가세 포함하면'
        if (has("부가세|부가\\s*가치세|vat", t)) {
            val v = Regex(AMT).findAll(t).map { it.value.trim() }.firstOrNull { (won(it) ?: 0) >= 10 }?.let { won(it) } ?: return null
            return if (has("별도|더하면|포함하면|붙이면|공급가", t)) "공급가 ${n(v)}원에 부가세 10% ${n(Math.round(v * 0.1).toDouble())}원을 더하면 **${n(Math.round(v * 1.1).toDouble())}원**이야."
            else "${n(v)}원이 부가세 포함 금액이면 공급가 **${n(Math.round(v / 1.1).toDouble())}원** + 부가세 **${n((v - Math.round(v / 1.1)).toDouble())}원**이야."
        }
        return null
    }

    // ═════════ 두 날짜 사이 · 시간 더하기 ═════════

    fun betweenReply(t0: String, today: LocalDate = LocalDate.now()): String? {
        val t = norm(t0)
        val ds = Regex("(?:(\\d{4})\\s*년\\s*)?(\\d{1,2})\\s*월\\s*(\\d{1,2})\\s*일").findAll(t).toList()
        if (ds.size == 2 && has("부터|에서|~|-", t) && has("까지|며칠|몇\\s*일|몇\\s*주|기간|박", t)) {
            fun dt(m: MatchResult, base: Int) = try { LocalDate.of(m.groupValues[1].toIntOrNull() ?: base, m.groupValues[2].toInt(), m.groupValues[3].toInt()) } catch (_: Throwable) { null }
            var a = dt(ds[0], today.year) ?: return null
            if (ds[0].groupValues[1].isEmpty() && a.isBefore(today.minusDays(60))) a = a.plusYears(1)
            var b = dt(ds[1], ds[1].groupValues[1].toIntOrNull() ?: a.year) ?: return null
            if (b.isBefore(a) && ds[1].groupValues[1].isEmpty()) b = b.plusYears(1)
            if (b.isBefore(a)) return null
            val days = ChronoUnit.DAYS.between(a, b)
            return "${if (a.year != today.year) "${a.year}년 " else ""}${md(a)}부터 ${md(b)}까지 **${days}일** 차이야 (양쪽 날을 모두 세면 ${days + 1}일" +
                (if (days in 1..30) ", ${days}박 ${days + 1}일" else "") + ")." + (if (days >= 14) " 약 ${n(Math.round(days / 7.0 * 10) / 10.0)}주." else "")
        }
        // '2시간 30분 + 1시간 45분', '1시간 20분 더하기 50분'
        if (has("\\+|더하기|합치면|더하면", t) && Regex("\\d+\\s*(시간|분)").containsMatchIn(t) && !has("원|%|뒤|후|전", t)) {
            val parts = t.split(Regex("\\+|더하기|하고|랑")).mapNotNull { durMin(it) }
            if (parts.size >= 2) return "${parts.joinToString(" + ") { hm(it) }} = **${hm(parts.sum())}**"
        }
        return null
    }

    // ═════════ 단가 비교 ('500ml 2000원 1L 3500원 뭐가 싸') ═════════

    fun unitPriceReply(t0: String): String? {
        val t = norm(t0)
        if (!has("싸|쌀|저렴|이득|가성비|어느\\s*(게|거|쪽)|뭐가|머가|비교|단가", t)) return null
        val re = Regex("(\\d+(?:\\.\\d+)?)\\s*(ml|mL|미리리터|밀리리터|미리|밀리|l|L|리터|g|그램|kg|키로|개|매|롤|장|구|입)[^\\d,]{0,8}?(\\d[\\d,]*\\s*(?:만|천)?\\s*원)")
        val items = re.findAll(t).mapNotNull { m ->
            val q = m.groupValues[1].toDouble(); val u = m.groupValues[2].lowercase(); val price = won(m.groupValues[3]) ?: return@mapNotNull null
            val (base, dim) = when (u) { "ml", "미리", "밀리", "미리리터", "밀리리터" -> q to "ml"; "l", "리터" -> q * 1000 to "ml"; "g", "그램" -> q to "g"; "kg", "키로" -> q * 1000 to "g"; else -> q to "개" }
            if (base <= 0 || price <= 0) null else Triple(m.value.trim(), dim, price / base)
        }.toList()
        if (items.size < 2 || items.map { it.second }.distinct().size != 1) return null
        val dim = items[0].second
        val per = if (dim == "개") 1.0 else 100.0
        val best = items.minByOrNull { it.third }!!
        return "**${best.first}**${if (batchim(best.first.replace(Regex("[^가-힣0-9]"), ""))) "이" else "가"} 제일 싸.\n" +
            items.joinToString("\n") { "- ${it.first}: ${if (dim == "개") "1" + (Regex("(개|매|롤|장|구|입)").find(it.first)?.value ?: "개") else "100$dim"}당 ${n(Math.round(it.third * per * 10) / 10.0)}원" }
    }

    // ═════════ 기념일 날짜 ('3월 1일부터 100일', '사귄 지 300일 되는 날') ═════════

    fun anniversaryReply(t0: String, today: LocalDate = LocalDate.now()): String? {
        val t = norm(t0)
        val m = Regex("(?:(\\d{4})\\s*년\\s*)?(\\d{1,2})\\s*월\\s*(\\d{1,2})\\s*일\\s*(?:부터|에서|로부터|기준으로)\\s*(\\d+)\\s*일\\s*(째|되는|뒤|후|이면|은|는)?").find(t) ?: return null
        if (!has("언제|며칠|무슨\\s*요일|날짜|되는\\s*날|째", t)) return null
        val y = m.groupValues[1].toIntOrNull() ?: today.year.let { yy -> if (LocalDate.of(yy, m.groupValues[2].toInt().coerceIn(1, 12), 1).isAfter(today)) yy - 1 else yy }
        val start = try { LocalDate.of(y, m.groupValues[2].toInt(), m.groupValues[3].toInt()) } catch (_: Throwable) { return null }
        val k = m.groupValues[4].toLong()
        if (k <= 0 || k > 100000) return null
        val after = m.groupValues[5] in setOf("뒤", "후")
        val d = if (after) start.plusDays(k) else start.plusDays(k - 1)
        val left = ChronoUnit.DAYS.between(today, d)
        return "${ymd(start)}${if (after) "부터 ${k}일 뒤" else "을 1일로 세면 ${k}일째"}는 **${ymd(d)}**이야. (" +
            (if (left > 0) "D-$left" else if (left == 0L) "바로 오늘!" else "${-left}일 지났어") + ")" +
            (if (!after) "\n(기념일은 보통 처음 날을 1일로 세. 처음 날 다음 날부터 세면 하루 늦은 ${md(d.plusDays(1))}이야)" else "")
    }

    // ═════════ 진법 · 몇 주차 ═════════

    fun baseReply(t0: String): String? {
        val t = norm(t0)
        if (!has("진수|진법|binary|hex|0x|0b", t)) return null
        val target = Regex("(2|8|10|16)\\s*진수\\s*(?:로|으로)").find(t)?.groupValues?.get(1)?.toInt()
            ?: if (has("이진수로|이진법으로", t)) 2 else if (has("십육진수로|16진법으로", t)) 16 else if (has("십진수로|10진법으로", t)) 10 else null
        val src = Regex("0x([0-9a-fA-F]+)").find(t)?.let { it.groupValues[1] to 16 }
            ?: Regex("0b([01]+)").find(t)?.let { it.groupValues[1] to 2 }
            ?: Regex("(?:(2|8|16)\\s*진수|이진수|십육진수)\\s*([0-9a-fA-F]+)").find(t)?.let { m -> m.groupValues[2] to (m.groupValues[1].toIntOrNull() ?: if (has("이진수", m.value)) 2 else 16) }
            ?: Regex("([0-9a-fA-F]+)\\s*(?:을|를|은|는)?\\s*(2|8|16)\\s*진수(?:에서|를|을)\\s*").find(t)?.let { m -> m.groupValues[1] to m.groupValues[2].toInt() }
            ?: Regex("(\\d+)").find(t)?.let { it.groupValues[1] to 10 }
            ?: return null
        val v = try { java.lang.Long.parseLong(src.first, src.second) } catch (_: Throwable) { return null }
        if (v < 0) return null
        val to = target ?: if (src.second == 10) 2 else 10
        if (to == src.second) return null
        val out = java.lang.Long.toString(v, to).uppercase()
        val name = mapOf(2 to "2진수", 8 to "8진수", 10 to "10진수", 16 to "16진수")
        val all = "2진수 ${java.lang.Long.toBinaryString(v)} · 8진수 ${java.lang.Long.toOctalString(v)} · 10진수 $v · 16진수 ${java.lang.Long.toHexString(v).uppercase()}"
        return "${name[src.second]} ${src.first.uppercase()}${eun(src.first)} ${name[to]}로 **$out**${iya(out)}.\n($all)"
    }

    fun weekReply(t0: String, today: LocalDate = LocalDate.now()): String? {
        val t = norm(t0)
        if (has("몇\\s*주\\s*차|몇\\s*번째\\s*주|몇\\s*주째", t) && !has("임신|아기|개월", t)) {
            val wk = today.get(java.time.temporal.IsoFields.WEEK_OF_WEEK_BASED_YEAR)
            val wm = (today.dayOfMonth + today.withDayOfMonth(1).dayOfWeek.value - 2) / 7 + 1
            return "오늘(${ymd(today)})은 올해 **${wk}주차**야. (${today.monthValue}월 ${wm}번째 주)"
        }
        if (has("올해\\s*(며칠|몇\\s*일)\\s*(지났|째|남았)|올해\\s*몇\\s*%|올해\\s*얼마나\\s*(지났|남았)", t)) {
            val doy = today.dayOfYear; val len = today.lengthOfYear()
            return "오늘은 올해 **${doy}일째**야. 올해는 ${len - doy}일 남았어 (${n(Math.round(doy * 1000.0 / len) / 10.0)}% 지남)."
        }
        return null
    }

    // ═════════ 이자 (예금·적금) ═════════

    fun interestReply(t0: String): String? {
        val t = norm(t0).replace(Regex("(\\d)\\s*(퍼센트|퍼|프로)"), "$1%")
        if (!has("이자|예금|적금|금리|이율", t) || has("대출|코드|파이썬", t)) return null
        val rate = Regex("(\\d+(?:\\.\\d+)?)\\s*%").find(t)?.groupValues?.get(1)?.toDoubleOrNull() ?: return null
        if (rate <= 0 || rate > 50) return null
        val months = Regex("(\\d+)\\s*(?:개월|달)").find(t)?.groupValues?.get(1)?.toIntOrNull()
            ?: Regex("(\\d+)\\s*년").find(t)?.groupValues?.get(1)?.toIntOrNull()?.times(12) ?: 12
        if (months !in 1..600) return null
        val amt = Regex(AMT).findAll(t.replace(Regex("\\d+(?:\\.\\d+)?\\s*%|\\d+\\s*(?:개월|달|년)"), " ")).map { it.value.trim() }
            .firstOrNull { has("원|만|천|억", it) && (won(it) ?: 0) >= 1000 }?.let { won(it) } ?: return null
        val r = rate / 100
        val tax = 0.154
        val sb = StringBuilder()
        if (has("적금", t)) {
            val principal = amt * months
            val interest = if (has("복리", t)) (1..months).sumOf { k -> amt * (Math.pow(1 + r / 12, (months - k + 1).toDouble()) - 1) } else amt * r / 12 * months * (months + 1) / 2.0
            val after = interest * (1 - tax)
            sb.append("매달 ${n(amt)}원씩 ${months}개월, 연 ${n(rate)}% ${if (has("복리", t)) "월복리" else "단리"} 적금이면\n")
            sb.append("- 넣은 돈: ${n(principal)}원\n- 이자(세전): ${n(Math.round(interest))}원\n- 세금 15.4% 빼면: ${n(Math.round(after))}원\n")
            sb.append("- 만기에 받는 돈: **${n(Math.round(principal + after))}원**")
        } else {
            val interest = if (has("복리", t)) amt * (Math.pow(1 + r / 12, months.toDouble()) - 1) else amt * r * months / 12.0
            val after = interest * (1 - tax)
            sb.append("${n(amt)}원을 연 ${n(rate)}%로 ${months}개월 ${if (has("복리", t)) "월복리" else "단리"} 예금하면\n")
            sb.append("- 이자(세전): ${n(Math.round(interest))}원\n- 세금 15.4% 빼면: ${n(Math.round(after))}원\n")
            sb.append("- 만기에 받는 돈: **${n(Math.round(amt + after))}원**")
        }
        sb.append("\n(일반 과세 기준이고, 은행 상품마다 계산법이 조금 달라)")
        return sb.toString()
    }

    // ═════════ 도움말 ═════════

    const val HELP = """나오가 할 수 있는 것들이야. 그대로 따라 말해 봐.

## 폰 조작
- 손전등 켜줘 · 소리 50%로 · 밝기 30%로 · 방해 금지 켜줘 · 진동 모드
- 5분 타이머 · 내일 7시 알람 · 엄마한테 전화해줘 · 카톡 켜줘
- 와이파이 켜줘 · 자동 회전 꺼줘 · 화면 꺼짐 시간 5분 · 폰 상태 알려줘 · 지금 나오는 노래 뭐야

## 알림·일정
- 1시간 뒤에 물 마시라고 알려줘 · 비 오면 아침에 알려줘 · 예약 목록 보여줘 · 오늘 일정 뭐야 · 오늘 브리핑 해줘

## 할 일·메모·디데이
- 할 일 추가: 과제 제출 · 메모해줘: 주차 B2 34번
- 디데이 추가: 일본 여행 2027년 1월 24일 · 기념일 추가: 엄마 생일 음력 3월 5일 · 디데이 보여줘

## 생활 기록
- 가계부: 점심 8000원 썼어 · 이번 달 가계부 보여줘 · 한 달 예산 50만원 · 가계부 엑셀로
- 근무: 출근 · 퇴근 · 시급 10320원 · 9시부터 6시까지 일했어 · 이번 달 근무 기록
- 시간표: 시간표 추가: 월수 9시 정역학 · 다음 수업 뭐야 · 수업 알림 켜줘
- 습관·공부: 물 한 잔 마셨어 · 물 목표 8잔 · 집중 모드 50분 · 집중 끝 · 오늘 하루 정리해줘

## 계산·날짜
- 12만 곱하기 3 · 3만원의 15퍼 · 30평은 몇 제곱미터 · 100달러는 원화로
- 다음 공휴일 언제야 · 설날 언제야 · 오늘 음력 며칠 · 뉴욕 지금 몇 시야
- 3시간 45분 뒤 몇 시야 · 2005년생 몇 살 · 학점 계산 A+ 3학점 B0 2학점
- 8만 7천원 3명이 나누면 · 100만원 연 3% 1년 예금 이자 · 123456789 한글로 · 글자 수 세줘: (글)
- 80 90 100 평균 · 100만원을 3:2로 나누면 · 30% 할인해서 21000원이면 원래 얼마 · 11000원 부가세 · 500ml 2000원 1L 3500원 뭐가 싸
- 3월 1일부터 100일 되는 날 언제야 · 해 몇 시에 져? · 7시에 일어나려면 몇 시에 자야 해

## 항공·드론
- 청주공항 메타 알려줘 · 청주공항 TAF · RKSI METAR · (METAR 글 붙여 넣기) → 한국어로 풀어 줌
- 드론 날려도 돼? → 바람·비·기온·해 지는 시각으로 판단
- 표준대기 고도 3000m · 보조배터리 20000mAh 비행기 반입 돼? · 드론 배터리 5000mAh 4s 20A면 몇 분
- sin 30 · log 100 · 255 2진수로 · 29.92 inHg는 몇 hPa

## 뽑기
- 동전 던져 · 주사위 굴려 · 짜장면 짬뽕 중에 골라줘 · 민찬 병규 도윤 동훈 2팀으로 나눠줘 · 로또 번호

## 루틴
- 루틴 만들어: 잘게 = 방해 금지 켜줘, 밝기 10%로, 내일 7시 알람 → 그다음부터 '잘게' 한마디면 끝

## 그 밖에 (나오 두뇌)
- 요약·번역·글쓰기·코드 짜기(실행 결과도 보여 줌)·사진 설명·웹 검색·브라우저로 사이트 일 하기"""

    fun isHelp(t: String) = has("^(너\\s*|나오\\s*)?(는\\s*)?(뭐|무엇|뭘)\\s*(할\\s*수\\s*있|할\\s*줄\\s*알|해\\s*줄\\s*수\\s*있)|^(도움말|사용법|명령어|기능\\s*(목록|알려|뭐|보여))|할\\s*수\\s*있는\\s*(거|것|기능|일)\\s*(뭐|알려|보여|다)|^나오\\s*(기능|사용법)", t.trim())

    // ═════════ 학점 ═════════

    private val GRADE = mapOf("A+" to 4.5, "A0" to 4.0, "A" to 4.0, "B+" to 3.5, "B0" to 3.0, "B" to 3.0, "C+" to 2.5, "C0" to 2.0, "C" to 2.0,
        "D+" to 1.5, "D0" to 1.0, "D" to 1.0, "F" to 0.0)

    fun gpaReply(t0: String): String? {
        val t = norm(t0).replace("０", "0").replace("＋", "+")
        if (!has("학점|평점|gpa|평균", t)) return null
        val items = mutableListOf<Pair<String, Double>>()
        var pass = 0.0
        val re1 = Regex("(?<![A-Za-z])([A-Da-d][+0]?|[Ff]|[Pp]|NP|np)\\s*(?:는|은|가|이)?\\s*(\\d(?:\\.\\d)?)\\s*학점")
        val re2 = Regex("(\\d(?:\\.\\d)?)\\s*학점\\s*(?:짜리)?\\s*(?:는|은|에서|이|가)?\\s*([A-Da-d][+0]?|[Ff]|[Pp]|NP|np)(?![A-Za-z])")
        val found = re1.findAll(t).map { it.groupValues[1].uppercase() to it.groupValues[2].toDouble() }.toList()
            .ifEmpty { re2.findAll(t).map { it.groupValues[2].uppercase() to it.groupValues[1].toDouble() }.toList() }
        for ((g, c) in found) { if (g == "P" || g == "NP") pass += c else if (g in GRADE) items.add(g to c) }
        if (items.isEmpty()) return null
        val cr = items.sumOf { it.second }
        val pts = items.sumOf { GRADE[it.first]!! * it.second }
        val gpa = Math.round(pts / cr * 100) / 100.0
        return "평점은 **${"%.2f".format(gpa)} / 4.5**야. (성적 들어가는 학점 ${n(cr)}학점" + (if (pass > 0) ", P/NP ${n(pass)}학점은 평점에서 뺌" else "") + ")\n" +
            items.joinToString(" · ") { "${it.first} ${n(it.second)}학점" } + "\n(학교마다 A0를 4.0이 아니라 4.3 같은 다른 점수로 매기기도 해. 4.5 만점 기준으로 계산했어)"
    }

    // ═════════ 글자 수 ═════════

    fun countText(s: String): String {
        val withSpace = s.codePointCount(0, s.length) - s.count { it == '\n' || it == '\r' }
        val noSpace = s.filter { !it.isWhitespace() }.let { it.codePointCount(0, it.length) }
        val words = s.trim().split(Regex("\\s+")).count { it.isNotEmpty() }
        val lines = s.trim().lines().count { it.isNotBlank() }
        val bytes = s.fold(0) { acc, c -> acc + if (c == '\n' || c == '\r') 0 else if (c.code < 128) 1 else 2 }
        val utf8 = s.replace(Regex("[\\r\\n]"), "").toByteArray(Charsets.UTF_8).size
        return "글자 수야.\n- 공백 포함: **${n(withSpace.toLong())}자**\n- 공백 제외: **${n(noSpace.toLong())}자**\n- 단어: ${n(words.toLong())}개 · 줄: ${n(lines.toLong())}줄\n" +
            "- 바이트: ${n(bytes.toLong())}바이트 (한글 2바이트 기준) / ${n(utf8.toLong())}바이트 (UTF-8)\n- 원고지(200자) 약 ${n(Math.ceil(withSpace / 200.0).toLong())}장"
    }

    fun isCount(t: String) = !has("추천|많은|적은|이내로|넘게\\s*써|자\\s*이상|자\\s*이하", t) && has("글자\\s*수|글자수|몇\\s*글자|몇\\s*(글)?자(?!리|동|세|전거|격|기)|자수\\s*(세|알려|확인|체크)|글자\\s*세|띄어쓰기\\s*포함|공백\\s*(포함|제외)", t)

    /** '글자 수 세줘: ...' / '"..." 몇 자야' 에서 셀 글 */
    fun countTarget(t: String): String? {
        Regex("[:：]\\s*([\\s\\S]+)$").find(t)?.let { val s = it.groupValues[1].trim(); if (s.length >= 2) return s }
        Regex("[\"“'‘「]([\\s\\S]{2,})[\"”'’」]").find(t)?.let { return it.groupValues[1] }
        val lines = t.trim().lines()
        if (lines.size >= 2) { val body = lines.filter { !isCount(it) }.joinToString("\n").trim(); if (body.length >= 2) return body }
        return null
    }

    // ═════════ 한 번에 ═════════

    /** 앱이 바로 답할 수 있으면 (대답, 과정 한 줄), 아니면 null */
    fun reply(t: String): Pair<String, String>? {
        if (t.length > 300) return null
        val r = listOf<Pair<() -> String?, String>>(
            { nowReply(t) } to "지금 시각·날짜 → 앱이 바로 답함",
            { holidayReply(t) } to "공휴일·음력 → 앱이 달력 표로 계산",
            { anniversaryReply(t) } to "기념일 날짜 → 앱이 정확히 계산",
            { betweenReply(t) } to "날짜 사이·시간 더하기 → 앱이 정확히 계산",
            { worldTimeReply(t) } to "세계 시간 → 앱이 시간대로 계산",
            { timeReply(t) } to "시간 계산 → 앱이 정확히 계산",
            { ageReply(t) } to "나이·띠·별자리 → 앱이 정확히 계산",
            { gpaReply(t) } to "학점 평균 → 앱이 정확히 계산",
            { wageReply(t) } to "시급 계산 → 앱이 정확히 계산",
            { mathReply(t) } to "합·팩토리얼·신발 사이즈 → 앱이 정확히 계산",
            { interestReply(t) } to "예금·적금 이자 → 앱이 정확히 계산",
            { baseReply(t) } to "진법 바꾸기 → 앱이 정확히 계산",
            { weekReply(t) } to "몇 주차 → 앱이 달력으로 계산",
            { sciReply(t) } to "공학 계산 → 앱이 정확히 계산",
            { isaReply(t) } to "표준 대기 → 앱이 공식으로 계산",
            { batteryReply(t) } to "배터리 용량·반입 기준 → 앱이 계산",
            { moneyReply(t) } to "나누기·비율 → 앱이 정확히 계산",
            { moneyMoreReply(t) } to "비율 나누기·할인 전 가격·부가세 → 앱이 정확히 계산",
            { statsReply(t) } to "평균·통계 → 앱이 정확히 계산",
            { unitPriceReply(t) } to "단가 비교 → 앱이 정확히 계산",
            { koreanReply(t) } to "숫자 읽기 → 앱이 바로 바꿈",
            { randomReply(t) } to "무작위 뽑기 → 앱이 공정하게 뽑음",
        )
        for ((f, step) in r) {
            val a = try { f() } catch (_: Throwable) { null }
            if (a != null) return a to step
        }
        return null
    }
}
