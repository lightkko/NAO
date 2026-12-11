package com.light.nao

import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * 항공 기상 METAR (0.4.7): 공항 날씨 전문을 받아서 한국어로 풀어 준다.
 * "청주공항 메타", "RKSI METAR", 또는 METAR 글을 붙여 넣으면 해독.
 * 자료: aviationweather.gov (미국 기상청 항공기상센터, 키 없음)
 */
object Aviation {

    private fun has(p: String, t: String) = Regex(p, RegexOption.IGNORE_CASE).containsMatchIn(t)

    val AIRPORTS = linkedMapOf(
        "인천" to "RKSI", "김포" to "RKSS", "제주" to "RKPC", "김해" to "RKPK", "부산" to "RKPK", "청주" to "RKTU", "대구" to "RKTN",
        "광주" to "RKJJ", "무안" to "RKJB", "양양" to "RKNY", "여수" to "RKJY", "울산" to "RKPU", "포항" to "RKTH", "사천" to "RKPS",
        "원주" to "RKNW", "군산" to "RKJK", "간사이" to "RJBB", "오사카" to "RJBB", "나리타" to "RJAA", "하네다" to "RJTT", "도쿄" to "RJTT",
        "후쿠오카" to "RJFF", "삿포로" to "RJCC", "오키나와" to "ROAH", "타이베이" to "RCTP", "홍콩" to "VHHH", "싱가포르" to "WSSS",
        "방콕" to "VTBS", "다낭" to "VVDN", "괌" to "PGUM", "LA" to "KLAX", "뉴욕" to "KJFK", "런던" to "EGLL", "파리" to "LFPG",
    )

    private val METAR_RE = Regex("\\b([A-Z]{4})\\s+(\\d{2})(\\d{2})(\\d{2})Z\\b[^\\n]*")

    fun isMetar(t: String) = isTaf(t) || METAR_RE.containsMatchIn(t) ||
        (has("metar|메타|항공\\s*기상|공항\\s*(날씨|기상)|활주로\\s*바람|qnh", t) && icaoIn(t) != null)

    fun icaoIn(t: String): String? {
        Regex("\\b([A-Z]{4})\\b").findAll(t).map { it.groupValues[1] }.firstOrNull { it != "TAF" && it != "NOSIG" && it.first() in "RKVPEWLCZYOUFS" }?.let { return it }
        return AIRPORTS.entries.firstOrNull { t.contains(it.key, ignoreCase = true) }?.value
    }

    /** 백그라운드에서 부른다 */
    fun fetch(icao: String): String? = try {
        val c = URL("https://aviationweather.gov/api/data/metar?ids=$icao&format=raw&hours=2").openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 10000
        c.setRequestProperty("User-Agent", "NAO-android")
        c.inputStream.bufferedReader().use { it.readText() }.lines().map { it.trim() }.firstOrNull { it.startsWith(icao) || it.startsWith("METAR $icao") || it.startsWith("SPECI $icao") }
    } catch (_: Throwable) { null }

    private val WX = linkedMapOf(
        "TS" to "뇌우", "SH" to "소나기", "FZ" to "얼어붙는", "BL" to "날리는", "DR" to "낮게 날리는", "MI" to "얕은", "BC" to "흩어진", "PR" to "일부",
        "DZ" to "이슬비", "RA" to "비", "SN" to "눈", "SG" to "싸락눈", "IC" to "얼음 결정", "PL" to "얼음 싸락", "GR" to "우박", "GS" to "작은 우박",
        "BR" to "옅은 안개", "FG" to "안개", "FU" to "연기", "VA" to "화산재", "DU" to "먼지", "SA" to "모래", "HZ" to "연무", "PO" to "먼지 회오리",
        "SQ" to "돌풍", "FC" to "깔때기 구름", "SS" to "모래 폭풍", "DS" to "먼지 폭풍",
    )
    private val CLOUD = mapOf("FEW" to "조금(1~2/8)", "SCT" to "흩어짐(3~4/8)", "BKN" to "많음(5~7/8)", "OVC" to "꽉 참(8/8)", "VV" to "하늘이 안 보임(수직 시정)")

    fun decode(raw0: String, now: ZonedDateTime = ZonedDateTime.now(ZoneId.of("Asia/Seoul"))): String? {
        val raw = raw0.trim().removePrefix("METAR ").removePrefix("SPECI ").trim()
        val m = METAR_RE.find(raw) ?: return null
        val toks = m.value.split(Regex("\\s+")).drop(2)
        val icao = m.groupValues[1]
        val name = AIRPORTS.entries.firstOrNull { it.value == icao }?.key?.let { "$it($icao)" } ?: icao
        val day = m.groupValues[2].toInt(); val hh = m.groupValues[3].toInt(); val mm = m.groupValues[4].toInt()
        val utcNow = now.withZoneSameInstant(ZoneId.of("UTC"))
        var obs = try { ZonedDateTime.of(utcNow.year, utcNow.monthValue, day, hh, mm, 0, 0, ZoneId.of("UTC")) } catch (_: Throwable) { null }
        if (obs != null && obs.isAfter(utcNow.plusDays(1))) obs = obs.minusMonths(1)
        val kst = obs?.withZoneSameInstant(ZoneId.of("Asia/Seoul"))
        val out = mutableListOf<String>()
        out.add("**$name 항공 기상** (" + (if (kst != null) "한국 시각 ${kst.dayOfMonth}일 ${Kit.clock(kst.toLocalTime())} 관측" else "관측 ${day}일 ${hh}:${"%02d".format(mm)}Z") + ")")
        val (lines, windMs) = tokens(toks)
        out.addAll(lines)
        windMs?.let { w ->
            out.add(when {
                w >= 10 -> "\n드론: 바람이 아주 세서(${"%.0f".format(w)}m/s) 날리면 안 돼."
                w >= 7 -> "\n드론: 바람이 세서(${"%.0f".format(w)}m/s) 작은 드론은 위험해."
                w >= 4 -> "\n드론: 바람이 조금 있어(${"%.0f".format(w)}m/s). 조심해서 날려."
                else -> "\n드론: 바람은 약해(${"%.0f".format(w)}m/s). 공항 근처는 비행 금지 구역이니 꼭 허가부터!"
            })
        }
        out.add("\n원문: `${m.value.trim()}`")
        return out.joinToString("\n")
    }

    /** METAR·TAF 공통: 낱말 묶음 → 한국어 줄들과 바람(m/s) */
    private fun tokens(toks: List<String>, stopAtTrend: Boolean = true): Pair<List<String>, Double?> {
        val out = mutableListOf<String>()
        var windMs: Double? = null
        var tail = false
        for (tk in toks) {
            if (tail) break
            when {
                tk == "AUTO" -> out.add("- 자동 관측")
                tk == "COR" -> out.add("- 고친 전문")
                Regex("^(\\d{3}|VRB)(\\d{2,3})(?:G(\\d{2,3}))?(KT|MPS)$").matches(tk) -> {
                    val w = Regex("^(\\d{3}|VRB)(\\d{2,3})(?:G(\\d{2,3}))?(KT|MPS)$").find(tk)!!
                    val sp = w.groupValues[2].toInt(); val kt = w.groupValues[4] == "KT"
                    val ms = if (kt) sp * 0.5144 else sp.toDouble(); windMs = ms
                    val g = w.groupValues[3].toIntOrNull()
                    val dir = if (w.groupValues[1] == "VRB") "방향이 자꾸 바뀌는" else "${w.groupValues[1]}°(${compass(w.groupValues[1].toInt())})에서 부는"
                    out.add(if (sp == 0) "- 바람: 없음(고요)" else "- 바람: $dir ${sp}${if (kt) "노트" else "m/s"} (약 ${"%.1f".format(ms)}m/s)" + (if (g != null) ", 돌풍 ${g}${if (kt) "노트" else "m/s"}" else ""))
                }
                Regex("^\\d{3}V\\d{3}$").matches(tk) -> out.add("- 바람 방향이 ${tk.substring(0, 3)}°~${tk.substring(4)}° 사이로 바뀜")
                tk == "CAVOK" -> out.add("- 시정 10km 이상, 낮은 구름 없음, 특별한 날씨 없음 (CAVOK)")
                tk == "9999" -> out.add("- 시정: 10km 이상")
                Regex("^\\d{4}$").matches(tk) -> out.add("- 시정: ${"%,d".format(tk.toInt())}m" + if (tk.toInt() < 1500) " (나쁨)" else "")
                Regex("^(\\d+)?(\\d/\\d)?SM$").matches(tk) || Regex("^\\d+SM$").matches(tk) -> out.add("- 시정: $tk (마일)")
                Regex("^R\\d{2}[LCR]?/").containsMatchIn(tk) -> out.add("- 활주로 ${tk.substring(1, tk.indexOf('/'))} 가시거리: ${tk.substringAfter('/')}")
                Regex("^(\\+|-|VC)?([A-Z]{2}){1,3}$").matches(tk) && WX.keys.any { tk.contains(it) } && !CLOUD.keys.any { tk.startsWith(it) } && tk != "NSC" && tk != "NCD" -> {
                    val inten = when { tk.startsWith("+") -> "강한 "; tk.startsWith("-") -> "약한 "; tk.startsWith("VC") -> "근처에 "; else -> "" }
                    val body = tk.trimStart('+', '-').removePrefix("VC")
                    val words = body.chunked(2).mapNotNull { WX[it] }
                    out.add("- 날씨: $inten${words.joinToString(" ")} ($tk)")
                }
                Regex("^(FEW|SCT|BKN|OVC|VV)(\\d{3})(CB|TCU)?$").matches(tk) -> {
                    val c = Regex("^(FEW|SCT|BKN|OVC|VV)(\\d{3})(CB|TCU)?$").find(tk)!!
                    val ft = c.groupValues[2].toInt() * 100
                    out.add("- 구름: ${CLOUD[c.groupValues[1]]} · 높이 ${"%,d".format(ft)}ft(약 ${"%,d".format((ft * 0.3048).toInt())}m)" + when (c.groupValues[3]) { "CB" -> " · 적란운(뇌우 구름)"; "TCU" -> " · 탑처럼 솟은 적운"; else -> "" })
                }
                tk == "NSC" || tk == "NCD" || tk == "SKC" || tk == "CLR" -> out.add("- 구름: 거의 없음")
                Regex("^(M?\\d{2})/(M?\\d{2})?$").matches(tk) -> {
                    val (a, b) = tk.split("/")
                    fun tv(s: String) = if (s.startsWith("M")) -s.drop(1).toInt() else s.toInt()
                    val temp = tv(a); val dew = b.takeIf { it.isNotEmpty() }?.let { tv(it) }
                    out.add("- 기온 ${temp}°C" + (if (dew != null) ", 이슬점 ${dew}°C" + (if (temp - dew <= 2) " (기온과 가까워서 안개 끼기 쉬움)" else "") else ""))
                }
                Regex("^Q\\d{4}$").matches(tk) -> out.add("- 기압(QNH): ${tk.drop(1).toInt()}hPa (약 ${"%.2f".format(tk.drop(1).toInt() / 33.8639)}inHg)")
                Regex("^A\\d{4}$").matches(tk) -> out.add("- 기압(고도계): ${tk.substring(1, 3)}.${tk.substring(3)}inHg (약 ${Math.round(tk.drop(1).toInt() / 100.0 * 33.8639)}hPa)")
                tk == "NOSIG" -> { out.add("- 앞으로 2시간 큰 변화 없음 (NOSIG)"); tail = true }
                (tk == "BECMG" || tk == "TEMPO") && stopAtTrend -> { out.add("- 앞으로 바뀔 예정 있음 ($tk 뒤 내용 참고)"); tail = true }
                tk == "RMK" -> tail = true
            }
        }
        return out to windMs
    }

    private fun compass(d: Int): String {
        val names = listOf("북", "북북동", "북동", "동북동", "동", "동남동", "남동", "남남동", "남", "남남서", "남서", "서남서", "서", "서북서", "북서", "북북서")
        return names[((d % 360) / 22.5 + 0.5).toInt() % 16] + "쪽"
    }

    // ───── TAF (공항 예보) ─────

    fun isTaf(t: String) = Regex("\\bTAF\\s+[A-Z]{4}\\b").containsMatchIn(t) || (has("taf|타프|공항\\s*예보|항공\\s*예보|터미널\\s*예보", t) && icaoIn(t.replace(Regex("(?i)taf"), "")) != null)

    fun fetchTaf(icao: String): String? = try {
        val c = URL("https://aviationweather.gov/api/data/taf?ids=$icao&format=raw").openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 10000
        c.setRequestProperty("User-Agent", "NAO-android")
        c.inputStream.bufferedReader().use { it.readText() }.trim().ifEmpty { null }
    } catch (_: Throwable) { null }

    private fun ddhh(s: String, now: ZonedDateTime): String {
        // '1106' → 11일 06Z → 한국 시각
        if (s.length < 4) return s
        val d = s.substring(0, 2).toIntOrNull() ?: return s; val h = s.substring(2, 4).toIntOrNull() ?: return s
        val utc = now.withZoneSameInstant(ZoneId.of("UTC"))
        return try {
            var z = ZonedDateTime.of(utc.year, utc.monthValue, d, 0, 0, 0, 0, ZoneId.of("UTC")).plusHours(h.toLong())
            if (z.isBefore(utc.minusDays(10))) z = z.plusMonths(1)
            val k = z.withZoneSameInstant(ZoneId.of("Asia/Seoul"))
            "${k.dayOfMonth}일 ${Kit.clock(k.toLocalTime())}"
        } catch (_: Throwable) { s }
    }

    fun decodeTaf(raw0: String, now: ZonedDateTime = ZonedDateTime.now(ZoneId.of("Asia/Seoul"))): String? {
        val raw = raw0.replace(Regex("\\s+"), " ").trim()
        val m = Regex("(?:TAF\\s+)?(?:AMD\\s+|COR\\s+)?([A-Z]{4})\\s+(\\d{6})Z\\s+(\\d{4})/(\\d{4})\\s+(.*)").find(raw) ?: return null
        val icao = m.groupValues[1]
        val name = AIRPORTS.entries.firstOrNull { it.value == icao }?.key?.let { "$it($icao)" } ?: icao
        val out = mutableListOf("**$name 공항 예보(TAF)** · ${ddhh(m.groupValues[3], now)}부터 ${ddhh(m.groupValues[4], now)}까지 (한국 시각)")
        // FM / BECMG / TEMPO / PROB 로 나누기
        val toks = m.groupValues[5].split(" ").filter { it.isNotBlank() && it != "=" }
        val groups = mutableListOf<Pair<String, MutableList<String>>>("기본" to mutableListOf())
        var i = 0
        while (i < toks.size) {
            val tk = toks[i].trimEnd('=')
            when {
                Regex("^FM\\d{6}$").matches(tk) -> groups.add("${ddhh(tk.substring(2, 6), now)}부터 이렇게 바뀜 (FM)" to mutableListOf())
                tk == "BECMG" || tk == "TEMPO" || Regex("^PROB\\d{2}$").matches(tk) -> {
                    var label = tk
                    var j = i + 1
                    if (tk.startsWith("PROB") && j < toks.size && toks[j] == "TEMPO") { label = "$tk TEMPO"; j++ }
                    val per = toks.getOrNull(j)?.let { Regex("^(\\d{4})/(\\d{4})$").find(it) }
                    if (per != null) j++
                    val when_ = if (per != null) "${ddhh(per.groupValues[1], now)}~${ddhh(per.groupValues[2], now)}" else ""
                    val word = when {
                        label.startsWith("PROB") -> "${label.substring(4, 6)}% 확률로" + (if (label.endsWith("TEMPO")) " 잠깐" else "")
                        label == "BECMG" -> "사이에 점점 이렇게 바뀜"
                        else -> "사이에 잠깐씩 이럴 수 있음"
                    }
                    groups.add("$when_ $word ($label)".trim() to mutableListOf())
                    i = j; continue
                }
                tk == "RMK" -> break
                else -> groups.last().second.add(tk)
            }
            i++
        }
        for ((label, g) in groups) {
            if (g.isEmpty()) continue
            val (lines, _) = tokens(g, stopAtTrend = false)
            out.add("\n**$label**")
            out.addAll(lines.ifEmpty { listOf("- " + g.joinToString(" ")) })
        }
        out.add("\n원문: `${raw.take(400)}`")
        return out.joinToString("\n")
    }

    /** 네트워크를 쓸 수 있으니 백그라운드에서 */
    fun reply(t: String): String? {
        if (isTaf(t)) {
            Regex("(?:TAF\\s+)?[A-Z]{4}\\s+\\d{6}Z\\s+\\d{4}/\\d{4}.*", RegexOption.DOT_MATCHES_ALL).find(t)?.let { return decodeTaf(it.value) }
            val icao = icaoIn(t.replace(Regex("(?i)\\btaf\\b"), "")) ?: return null
            val raw = fetchTaf(icao) ?: return "$icao 공항 예보(TAF)를 받아 오지 못했어. 잠시 뒤에 다시 물어봐 줘."
            return decodeTaf(raw)
        }
        METAR_RE.find(t)?.let { return decode(it.value) }
        val icao = icaoIn(t) ?: return null
        val raw = fetch(icao) ?: return "$icao 항공 기상(METAR)을 받아 오지 못했어. 인터넷 연결을 확인하거나 잠시 뒤에 다시 물어봐 줘."
        return decode(raw)
    }
}
