package com.light.nao

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.DecimalFormat
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * 앱이 직접 하는 계산 (0.4.0). 작은 두뇌는 숫자 계산을 자주 틀려서 정확한 건 앱이 한다.
 * - 계산식: 123*45, (3+4)^2, 12만*3, 루트 2, 15% 할인
 * - 단위: 5km는 몇 마일, 30평은 몇 제곱미터, 화씨 100도는 섭씨로
 * - 환율: 100달러 원화로 (환율은 open.er-api.com, 키 없음)
 * - 날짜: 크리스마스까지 며칠, 100일 뒤는 언제, 3월 1일은 무슨 요일
 * 규칙은 파이썬으로 먼저 시험한 뒤 옮겼다.
 */
object Calc {

    private val fmt = DecimalFormat("#,##0.##########")

    /** 받침이 있으면 true (한글 끝 글자 / 숫자 0,1,3,6,7,8 / m,n,l 등) */
    fun batchim(w: String): Boolean {
        val c = w.trim().lastOrNull() ?: return false
        if (c in '가'..'힣') return (c - '가') % 28 != 0
        if (c.isDigit()) return c in "013678"
        // 영어 단위는 읽는 말로: km(킬로미터)·cm·mb → 받침 없음, kg(킬로그램)·g(그램)·t(톤) → 받침
        val word = w.trim().takeLastWhile { it.isLetter() }.lowercase()
        if (word.isNotEmpty() && word.all { it in 'a'..'z' }) return word in setOf("kg", "g", "mg", "t")
        return false
    }
    fun eun(w: String) = if (batchim(w)) "은" else "는"
    fun iya(w: String) = if (batchim(w)) "이야" else "야"
    fun n(v: Double): String = if (v.isInfinite() || v.isNaN()) "계산할 수 없음" else fmt.format(v)

    // ═════════ 계산식 ═════════

    /** 끝의 ?!. 와 '퍼·프로·퍼센트'를 정리 (0.4.2: '30평은 몇 제곱미터??', '15퍼'를 못 알아들음) */
    fun norm(t: String): String = t.trim().replace(Regex("[?？!.~]+$"), "").trim()
        .replace(Regex("(\\d)\\s*(퍼센트|퍼|프로)(?![가-힣])"), "$1%")

    /** 계산식을 사람이 보기 좋게: '12만 곱하기 3' → '12만 × 3' */
    fun pretty(t: String): String = norm(t)
        .replace(Regex("(계산해\\s*줘?|계산\\s*좀|계산|얼마야|얼마지|얼마|몇이야|몇이지|이야|이지|야|=|좀|줘|해)\\s*$"), "")
        .replace(Regex("(은|는)\\s*$"), "").trim()
        .replace(Regex("\\s*곱하기\\s*|\\s*[xX*×]\\s*"), " × ").replace(Regex("\\s*나누기\\s*|\\s*[/÷]\\s*"), " ÷ ")
        .replace(Regex("\\s*더하기\\s*|\\s*\\+\\s*"), " + ").replace(Regex("\\s*빼기\\s*"), " − ")
        .replace(Regex("\\s+"), " ").trim()

    /** '계산해줘' 같은 말을 떼고 식만 남긴다. 식이 아니면 null */
    fun expression(t0: String): String? {
        val t = norm(t0)
        var s = t.trim()
            .replace(Regex("(계산해\\s*줘?|계산\\s*좀|계산|얼마야|얼마지|얼마|몇이야|몇이지|은\\?|는\\?|이야|이지|야|=|\\?|좀|줘|해)\\s*$"), "")
            .replace(Regex("(은|는)\\s*$"), "").trim()
        s = s.replace("×", "*").replace("x", "*").replace("X", "*").replace("÷", "/").replace("−", "-").replace("–", "-")
            .replace(Regex("\\s*더하기\\s*"), "+").replace(Regex("\\s*빼기\\s*"), "-").replace(Regex("\\s*곱하기\\s*"), "*")
            .replace(Regex("\\s*나누기\\s*"), "/")
            .replace(Regex("([0-9.]+)\\s*의\\s*([0-9.]+)\\s*(제곱|승)"), "$1^$2").replace(Regex("의\\s*제곱"), "^2").replace("제곱", "^2")
            .replace(Regex("(루트|√)\\s*"), "√").replace(",", "")
            .replace(Regex("(\\d+(?:\\.\\d+)?)\\s*억"), "($1*100000000)")
            .replace(Regex("(\\d+(?:\\.\\d+)?)\\s*만"), "($1*10000)")
            .replace(Regex("(\\d+(?:\\.\\d+)?)\\s*천"), "($1*1000)")
            .replace(Regex("\\s+"), "")
        // 숫자와 연산자만 있어야 하고, 연산자가 하나 이상
        if (!s.matches(Regex("[0-9.+\\-*/^()%√]+"))) return null
        if (!s.contains(Regex("[+\\-*/^%√]")) || s.matches(Regex("-?[0-9.]+"))) return null
        if (!s.contains(Regex("[0-9]"))) return null
        // 날짜(12-25)나 전화번호(010-1234-5678)는 계산식이 아님
        if (s.matches(Regex("\\d{2,4}-\\d{1,4}(-\\d{1,4})?"))) return null
        return s
    }

    /** 아주 작은 계산기 (+ - * / ^ % √ 괄호) */
    fun eval(expr: String): Double {
        var i = 0
        fun peek() = if (i < expr.length) expr[i] else '\u0000'
        lateinit var parseExpr: () -> Double
        fun number(): Double {
            val st = i
            while (i < expr.length && (expr[i].isDigit() || expr[i] == '.')) i++
            return expr.substring(st, i).toDouble()
        }
        fun factor(): Double {
            val c = peek()
            var v = when {
                c == '-' -> { i++; -factor() }
                c == '+' -> { i++; factor() }
                c == '√' -> { i++; Math.sqrt(factor()) }
                c == '(' -> { i++; val r = parseExpr(); if (peek() == ')') i++; r }
                c.isDigit() || c == '.' -> number()
                else -> throw IllegalArgumentException("식")
            }
            while (peek() == '%') { i++; v /= 100.0 }
            if (peek() == '^') { i++; v = Math.pow(v, factor()) }
            return v
        }
        fun term(): Double {
            var v = factor()
            while (peek() == '*' || peek() == '/' || peek() == '(' || peek() == '√') {
                when (peek()) {
                    '*' -> { i++; v *= factor() }
                    '/' -> { i++; v /= factor() }
                    else -> v *= factor()   // 2(3+4), 2√9
                }
            }
            return v
        }
        parseExpr = {
            var v = term()
            while (peek() == '+' || peek() == '-') { if (expr[i++] == '+') v += term() else v -= term() }
            v
        }
        val r = parseExpr()
        if (i != expr.length) throw IllegalArgumentException("식")
        return r
    }

    fun calcReply(t0: String): String? {
        val t = norm(t0)
        // 'A의 B%' / 'A에서 B% 할인'
        Regex("([0-9,.]+\\s*(?:억|만|천)?)\\s*(?:원)?\\s*(?:의|에서)\\s*([0-9.]+)\\s*%\\s*(할인|빼면|더하면|올리면|인상)?").find(t)?.let { m ->
            val base = expression(m.groupValues[1] + "+0")?.let { e -> try { eval(e) } catch (_: Throwable) { null } } ?: return@let
            val p = m.groupValues[2].toDouble()
            val part = base * p / 100
            return when (m.groupValues[3]) {
                "할인", "빼면" -> "${n(base)}에서 ${n(p)}% 할인하면 **${n(base - part)}**${iya(n(base - part))}. (할인 금액 ${n(part)})"
                "더하면", "올리면", "인상" -> "${n(base)}에서 ${n(p)}% 올리면 **${n(base + part)}**${iya(n(base + part))}."
                else -> "${n(base)}의 ${n(p)}%는 **${n(part)}**${iya(n(part))}."
            }
        }
        val e = expression(t) ?: return null
        return try {
            val v = eval(e)
            "${pretty(t)} = **${n(v)}**"
        } catch (_: Throwable) { null }
    }

    // ═════════ 단위 ═════════

    private class U(val names: String, val kind: String, val toBase: Double)

    private val UNITS = listOf(
        U("km|킬로미터|키로미터|킬로", "len", 1000.0), U("m|미터", "len", 1.0), U("cm|센티미터|센티|센치", "len", 0.01), U("mm|밀리미터|밀리", "len", 0.001),
        U("마일|mile|miles", "len", 1609.344), U("인치|inch|in", "len", 0.0254), U("피트|feet|ft|풋", "len", 0.3048), U("야드|yard|yd", "len", 0.9144),
        U("kg|킬로그램|키로그램|키로", "mass", 1.0), U("g|그램", "mass", 0.001), U("파운드|lb|lbs", "mass", 0.45359237), U("온스|oz", "mass", 0.028349523), U("톤|t", "mass", 1000.0), U("근", "mass", 0.6),
        U("평", "area", 3.305785), U("제곱미터|㎡|m2|m²", "area", 1.0), U("헥타르|ha", "area", 10000.0), U("에이커|acre", "area", 4046.8564),
        U("l|리터|ℓ", "vol", 1.0), U("ml|밀리리터|㎖", "vol", 0.001), U("갤런|gallon|gal", "vol", 3.785411784), U("컵", "vol", 0.24),
        U("km/h|킬로미터 매 시|시속", "speed", 1 / 3.6), U("m/s|초속", "speed", 1.0), U("mph|마일 매 시", "speed", 0.44704), U("노트|knot|kn", "speed", 0.514444),
        U("해리|nmi|nm|노티컬\\s*마일", "len", 1852.0), U("마하|mach", "speed", 340.29),
        U("hpa|헥토파스칼|밀리바|mb", "press", 100.0), U("kpa|킬로파스칼", "press", 1000.0), U("pa|파스칼", "press", 1.0), U("psi|프사이", "press", 6894.757),
        U("bar|바", "press", 100000.0), U("atm|기압", "press", 101325.0), U("inhg|인치수은|수은주인치", "press", 3386.389), U("mmhg|수은주밀리미터", "press", 133.322),
        U("kcal|킬로칼로리", "energy", 4184.0), U("kj|킬로줄", "energy", 1000.0), U("kwh", "energy", 3600000.0),
        U("gb|기가|기가바이트", "data", 1024.0), U("mb|메가|메가바이트", "data", 1.0), U("tb|테라|테라바이트", "data", 1048576.0), U("kb|킬로바이트", "data", 1 / 1024.0),
    )

    private fun unitOf(s: String): U? {
        val w = s.trim().lowercase()
        return UNITS.firstOrNull { u -> u.names.split("|").any { it == w } }
    }

    fun unitReply(t0: String): String? {
        val t = norm(t0)
        // 온도
        Regex("(?:화씨|섭씨)?\\s*(-?[0-9.]+)\\s*(?:도|°)?\\s*(화씨|섭씨|°?F|°?C)?\\s*(?:는|은|를|을|면)?\\s*(?:몇\\s*도|몇)?\\s*(화씨|섭씨|°?F|°?C)\\s*(?:로|으로)?").find(t)?.let { m ->
            if (!Router.has("화씨|섭씨|°F|°C|\\dF\\b|\\dC\\b", t)) return@let
            val v = m.groupValues[1].toDoubleOrNull() ?: return@let
            val toF = Router.has("화씨|F", m.groupValues[3]) && !Router.has("^화씨", t.trim())
            return if (toF || (t.trim().startsWith("섭씨"))) "섭씨 ${n(v)}°C는 화씨 **${n(Math.round((v * 9 / 5 + 32) * 10) / 10.0)}°F**야."
            else "화씨 ${n(v)}°F는 섭씨 **${n(Math.round((v - 32) * 5 / 9 * 10) / 10.0)}°C**야."
        }
        val m = Regex("([0-9.,]+)\\s*([a-zA-Z가-힣²㎡ℓ㎖/]+?)\\s*(?:은|는|이|가|을|를|면)?\\s*(?:몇|몇\\s*)?\\s*([a-zA-Z가-힣²㎡ℓ㎖/]+?)\\s*(?:야|이야|로|으로|로\\s*바꿔|으로\\s*바꿔|변환|정도)?\\s*(?:줘|해\\s*줘|\\?|야)?\\s*$")
            .find(t.replace(Regex("(몇|얼마|정도|쯤)"), " ").replace(Regex("\\s+"), " ").trim()) ?: return null
        val v = m.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
        val a = unitOf(m.groupValues[2]) ?: return null
        val b = unitOf(m.groupValues[3]) ?: return null
        if (a.kind != b.kind || a === b) return null
        val r = v * a.toBase / b.toBase
        val u1 = m.groupValues[2]; val u2 = m.groupValues[3]
        return "${n(v)}$u1${eun(u1)} **${n(Math.round(r * 1000) / 1000.0)}$u2**${iya(u2)}."
    }

    // ═════════ 환율 ═════════

    private val CUR = linkedMapOf(
        "USD" to "달러|불|usd|\\$", "JPY" to "엔|엔화|jpy|¥", "EUR" to "유로|eur|€", "CNY" to "위안|위안화|cny", "GBP" to "파운드|gbp|£",
        "KRW" to "원|원화|krw|₩", "TWD" to "대만 ?달러|twd", "VND" to "동|베트남 ?동|vnd", "THB" to "바트|thb", "HKD" to "홍콩 ?달러|hkd",
        "AUD" to "호주 ?달러|aud", "CAD" to "캐나다 ?달러|cad", "SGD" to "싱가포르 ?달러|sgd", "PHP" to "페소|php",
    )

    private fun code(word: String): String? {
        val w = word.trim().lowercase()
        // 긴 이름부터 (대만 달러가 달러보다 먼저)
        return CUR.entries.sortedByDescending { it.value.length }.firstOrNull { (_, p) -> Regex("^($p)$", RegexOption.IGNORE_CASE).matches(w) }?.key
    }

    fun isCurrency(t: String) = Router.has("환율|달러|엔화|[0-9]\\s*엔|유로|위안|파운드|바트|동은|원화로|원으로|\\$|¥|€", t) &&
        !Router.has("코드|파이썬|그래프|주가|코스피", t) && !Router.has("파운드는? ?몇 ?(kg|킬로)|kg|킬로그램", t)

    @Volatile private var cache: Pair<Long, JSONObject>? = null

    private fun rates(): JSONObject? {
        cache?.let { if (System.currentTimeMillis() - it.first < 3 * 3600_000) return it.second }
        return try {
            val c = URL("https://open.er-api.com/v6/latest/USD").openConnection() as HttpURLConnection
            c.connectTimeout = 8000; c.readTimeout = 10000
            val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() }).optJSONObject("rates")
            if (j != null) cache = System.currentTimeMillis() to j
            j
        } catch (_: Throwable) { null }
    }

    /** 네트워크를 쓰므로 백그라운드에서 부른다. 환율 말이 아니면 null */
    fun currencyReply(t: String): String? {
        val s = t.replace(",", "")
        // '100달러 원화로', '만엔은 얼마', '5만원은 몇 달러'
        val m = Regex("([0-9.]+\\s*(?:억|만|천)?|억|만|천)\\s*(대만 ?달러|홍콩 ?달러|호주 ?달러|캐나다 ?달러|싱가포르 ?달러|베트남 ?동|달러|불|엔화|엔|유로|위안화|위안|파운드|원화|원|바트|페소|동|usd|jpy|eur|cny|gbp|krw|\\$|¥|€)", RegexOption.IGNORE_CASE).find(s)
        val r = rates() ?: return if (m != null || Router.has("환율", t)) "환율 정보를 받아 오지 못했어. 인터넷 연결을 확인해 줘." else null
        fun perUsd(c: String) = r.optDouble(c, Double.NaN)
        if (m == null) {
            // '엔화 환율', '달러 환율 얼마야'
            val w = Regex("(대만 ?달러|홍콩 ?달러|호주 ?달러|달러|엔화|엔|유로|위안|파운드|바트|동)").find(t)?.value ?: return null
            val c = code(w) ?: return null
            val krw = perUsd("KRW") / perUsd(c)
            val unit = if (c == "JPY" || c == "VND") 100.0 else 1.0
            val nm = mapOf("USD" to "달러", "JPY" to "엔", "EUR" to "유로", "CNY" to "위안", "GBP" to "파운드", "TWD" to "대만 달러", "VND" to "동",
                "THB" to "바트", "HKD" to "홍콩 달러", "AUD" to "호주 달러", "CAD" to "캐나다 달러", "SGD" to "싱가포르 달러", "PHP" to "페소")[c] ?: w
            val amtWord = (if (unit > 1) "100" else "1") + (if (nm.length <= 2) "" else " ") + nm
            return "지금 $amtWord${eun(nm)} 약 **${n(Math.round(krw * unit * 100) / 100.0)}원**이야.\n(하루에 한두 번 바뀌는 기준 환율이라 은행·카드 환율과는 조금 달라.)"
        }
        var amtS = m.groupValues[1].trim()
        if (amtS in setOf("억", "만", "천")) amtS = "1$amtS"
        val amt = expression("$amtS+0")?.let { try { eval(it) } catch (_: Throwable) { null } } ?: return null
        val from = code(m.groupValues[2]) ?: return null
        val rest = s.substring(m.range.last + 1)
        val toWord = Regex("(대만 ?달러|홍콩 ?달러|호주 ?달러|캐나다 ?달러|싱가포르 ?달러|달러|불|엔화|엔|유로|위안화|위안|파운드|원화|원|바트|페소|동)").find(rest)?.value
        val to = toWord?.let { code(it) } ?: if (from == "KRW") "USD" else "KRW"
        if (from == to) return null
        val v = amt / perUsd(from) * perUsd(to)
        val name = mapOf("KRW" to "원", "USD" to "달러", "JPY" to "엔", "EUR" to "유로", "CNY" to "위안", "GBP" to "파운드", "TWD" to "대만 달러",
            "VND" to "동", "THB" to "바트", "HKD" to "홍콩 달러", "AUD" to "호주 달러", "CAD" to "캐나다 달러", "SGD" to "싱가포르 달러", "PHP" to "페소")
        val shown = if (to == "KRW" || to == "JPY" || to == "VND") n(Math.round(v).toDouble()) else n(Math.round(v * 100) / 100.0)
        return "${n(amt)} ${name[from]}${eun(name[from] ?: "")} 약 **$shown ${name[to]}**${iya(name[to] ?: "")}.\n(기준 환율이라 은행·카드 환율과는 조금 달라.)"
    }

    // ═════════ 날짜 ═════════

    private fun wd(d: LocalDate) = d.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.KOREAN)
    private fun ymd(d: LocalDate) = "${d.year}년 ${d.monthValue}월 ${d.dayOfMonth}일 ${wd(d)}"

    private fun namedDay(t: String, today: LocalDate): Pair<String, LocalDate>? {
        fun next(m: Int, d: Int): LocalDate { var x = LocalDate.of(today.year, m, d); if (x.isBefore(today)) x = x.plusYears(1); return x }
        val named = listOf(
            "크리스마스|성탄절" to (12 to 25), "새해|신정|1월 1일" to (1 to 1), "삼일절" to (3 to 1), "어린이날" to (5 to 5), "현충일" to (6 to 6),
            "광복절" to (8 to 15), "개천절" to (10 to 3), "한글날" to (10 to 9), "발렌타인|밸런타인" to (2 to 14), "화이트데이" to (3 to 14),
            "빼빼로데이" to (11 to 11), "핼러윈|할로윈" to (10 to 31), "근로자의 ?날|노동절" to (5 to 1),
        )
        named.forEach { (p, md) -> if (Router.has(p, t)) return Regex(p).find(t)!!.value to next(md.first, md.second) }
        Regex("(?:(\\d{4})년\\s*)?(\\d{1,2})월\\s*(\\d{1,2})일").find(t)?.let { m ->
            val y = m.groupValues[1].toIntOrNull()
            val d = try { if (y != null) LocalDate.of(y, m.groupValues[2].toInt(), m.groupValues[3].toInt()) else next(m.groupValues[2].toInt(), m.groupValues[3].toInt()) } catch (_: Throwable) { return null }
            return m.value to d
        }
        return null
    }

    fun dateReply(t0: String): String? {
        val t = norm(t0)
        val today = LocalDate.now()
        // N일 뒤/후/전
        Regex("(\\d+)\\s*(일|주|개월|달|년)\\s*(뒤|후|전|지나면)").find(t)?.let { m ->
            if (!Router.has("언제|며칠|몇 ?일|무슨 ?요일|날짜", t)) return@let
            val k = m.groupValues[1].toLong()
            val sign = if (m.groupValues[3] == "전") -1 else 1
            val d = when (m.groupValues[2]) {
                "일" -> today.plusDays(sign * k); "주" -> today.plusWeeks(sign * k)
                "개월", "달" -> today.plusMonths(sign * k); else -> today.plusYears(sign * k)
            }
            return "오늘부터 ${m.groupValues[1]}${m.groupValues[2]} ${m.groupValues[3]}는 **${ymd(d)}**이야."
        }
        // 날짜까지 며칠 / 무슨 요일
        val nd = namedDay(t, today) ?: return null
        val (name, d) = nd
        if (Router.has("무슨 ?요일|몇 ?요일|요일", t)) return "$name${eun(name)} **${ymd(d)}**이야."
        if (Router.has("며칠|몇 ?일|디데이|d-?day|남았", t)) {
            val diff = ChronoUnit.DAYS.between(today, d)
            return when {
                diff == 0L -> "$name, 바로 오늘이야!"
                diff > 0 -> "$name(${ymd(d)})까지 **${diff}일** 남았어. (D-$diff)"
                else -> "$name(${ymd(d)})부터 오늘까지 **${-diff}일** 지났어. (그날을 1일로 치면 ${-diff + 1}일째)"
            }
        }
        if (Router.has("지났|부터 ?며칠|된 ?지", t)) {
            val diff = ChronoUnit.DAYS.between(d, today)
            return "${ymd(d)}부터 오늘까지 **${diff}일** 지났어. (그날을 1일로 치면 ${diff + 1}일째)"
        }
        return null
    }
}
