package com.light.nao

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.LocationManager
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 정확한 날씨 (0.4.0).
 * 0.2.0에서는 웹 검색 글을 읽어서 답했더니 '습도 8%' 같은 이상한 숫자가 나왔다.
 * 이제는 Open-Meteo(무료, 키 없음, 기상 수치 서비스)에서 숫자를 바로 받는다. AI 두뇌는 여전히 폰 안.
 * 위치: 말에 도시 이름이 있으면 그 도시, 없으면 폰 위치(권한 있을 때), 그것도 없으면 설정한 브리핑 지역.
 */
object Weather {

    class Place(val name: String, val lat: Double, val lon: Double)

    class Day(val date: LocalDate, val code: Int, val max: Double, val min: Double, val rain: Int, val sunrise: String, val sunset: String)
    class Hour(val time: LocalDateTime, val temp: Double, val rain: Int, val code: Int)

    class Report(
        val place: Place,
        val temp: Double, val feels: Double, val humidity: Int, val wind: Double, val code: Int, val precip: Double,
        val days: List<Day>, val hours: List<Hour>,
        val pm10: Double?, val pm25: Double?,
    )

    /** 자주 쓰는 도시 (Open-Meteo 지명 찾기는 한글 이름을 잘 못 찾아서 직접 넣어 둠) */
    private val CITIES = mapOf(
        "서울" to (37.5665 to 126.9780), "부산" to (35.1796 to 129.0756), "대구" to (35.8714 to 128.6014), "인천" to (37.4563 to 126.7052),
        "광주" to (35.1595 to 126.8526), "대전" to (36.3504 to 127.3845), "울산" to (35.5384 to 129.3114), "세종" to (36.4800 to 127.2890),
        "수원" to (37.2636 to 127.0286), "청주" to (36.6424 to 127.4890), "천안" to (36.8151 to 127.1139), "전주" to (35.8242 to 127.1480),
        "포항" to (36.0190 to 129.3435), "창원" to (35.2280 to 128.6811), "제주" to (33.4996 to 126.5312), "서귀포" to (33.2541 to 126.5600),
        "강릉" to (37.7519 to 128.8761), "춘천" to (37.8813 to 127.7298), "원주" to (37.3422 to 127.9202), "속초" to (38.2070 to 128.5918),
        "안동" to (36.5684 to 128.7294), "경주" to (35.8562 to 129.2247), "구미" to (36.1195 to 128.3446), "진주" to (35.1800 to 128.1076),
        "김해" to (35.2285 to 128.8894), "거제" to (34.8806 to 128.6211), "목포" to (34.8118 to 126.3922), "여수" to (34.7604 to 127.6622),
        "순천" to (34.9507 to 127.4872), "군산" to (35.9676 to 126.7366), "익산" to (35.9483 to 126.9576), "충주" to (36.9910 to 127.9259),
        "제천" to (37.1326 to 128.1910), "아산" to (36.7898 to 127.0019), "평택" to (36.9921 to 127.1129), "오산" to (37.1498 to 127.0772),
        "용인" to (37.2411 to 127.1776), "성남" to (37.4200 to 127.1267), "고양" to (37.6584 to 126.8320), "부천" to (37.5034 to 126.7660),
        "안산" to (37.3219 to 126.8309), "화성" to (37.1995 to 126.8310), "남양주" to (37.6360 to 127.2165), "의정부" to (37.7381 to 127.0337),
        "김포" to (37.6153 to 126.7156), "파주" to (37.7600 to 126.7800), "시흥" to (37.3800 to 126.8030), "안양" to (37.3943 to 126.9568),
        "도쿄" to (35.6762 to 139.6503), "오사카" to (34.6937 to 135.5023), "교토" to (35.0116 to 135.7681), "후쿠오카" to (33.5904 to 130.4017),
        "삿포로" to (43.0618 to 141.3545), "오키나와" to (26.2124 to 127.6809), "타이베이" to (25.0330 to 121.5654), "방콕" to (13.7563 to 100.5018),
        "다낭" to (16.0544 to 108.2022), "하노이" to (21.0278 to 105.8342), "싱가포르" to (1.3521 to 103.8198), "홍콩" to (22.3193 to 114.1694),
        "상하이" to (31.2304 to 121.4737), "베이징" to (39.9042 to 116.4074), "뉴욕" to (40.7128 to -74.0060), "런던" to (51.5074 to -0.1278),
        "파리" to (48.8566 to 2.3522), "괌" to (13.4443 to 144.7937), "하와이" to (21.3069 to -157.8583), "시드니" to (-33.8688 to 151.2093),
    )

    private const val DAYWORDS = "오늘|내일|모레|글피|이번 ?주|주말|이번 ?주말|다음 ?주|지금|현재|아침|오전|오후|저녁|밤|새벽"
    private val STOP = setOf("날씨", "기온", "미세먼지", "초미세먼지", "어때", "알려줘", "알려", "줘", "좀", "어떄", "어떻게", "돼", "우산", "필요해",
        "챙겨야", "해", "비", "와", "올까", "눈", "추워", "더워", "입을까", "뭐", "옷", "나가도", "돼?", "괜찮아", "몇", "도야", "도", "기상", "예보")

    /** 말에서 도시 이름 찾기: '청주 날씨', '부산은 내일 비 와?', '도쿄 날씨 어때' */
    fun cityIn(t: String): String? {
        CITIES.keys.sortedByDescending { it.length }.firstOrNull { t.contains(it) }?.let { return it }
        // 알려진 목록에 없으면: '○○ 날씨'의 ○○ (2~10글자, 시간 말 제외)
        val m = Regex("([가-힣A-Za-z]{2,10})(?:시|군|구|도|의|은|는|에|쪽)?\\s*(?:오늘|내일|모레|이번 ?주|주말)?\\s*(?:날씨|기온|미세먼지)").find(t) ?: return null
        val w = m.groupValues[1]
        return if (Regex(DAYWORDS).matches(w) || w in STOP || w.length < 2) null else w
    }

    /** 날씨 질문인가 (예약 작업·조사 말은 제외) */
    fun isWeather(t: String): Boolean {
        if (Router.has("코드|파이썬|만들어|짜 ?줘|번역|역사|원리|왜 생기|뜻|소설|시 ?써|노래", t)) return false
        if (Router.has("날씨|기온|몇 ?도야|미세먼지|일기 ?예보|강수 ?확률|체감 ?온도|습도", t)) return true
        if (Router.has("우산", t) && Router.has("챙|필요|가져|써야|들고|있어야", t)) return true
        // 0.4.7: 해 뜨는·지는 시각
        if (Router.has("일몰|일출|해\\s*(지는|뜨는)\\s*(시간|시각|때)|해\\s*(언제|몇\\s*시에?)\\s*(져|떠|지|뜨)|해가\\s*(언제|몇\\s*시)", t)) return true
        // 0.4.7: 드론 날려도 되는지
        if (Router.has("드론", t) && Router.has("날려|날리|비행|띄워|띄우|날씨|바람|괜찮|돼", t) && !Router.has("추천|가격|사|자격증|시험|법|규정|만들", t)) return true
        // 0.4.7: 옷차림 ('오늘 뭐 입지', '내일 패딩 입어야 돼?')
        if (Router.has("(뭐|무슨\\s*옷|옷|뭘)\\s*(을\\s*|를\\s*)?(입|입을까|입지|입어)|옷차림|겉옷|외투\\s*(입|필요|챙)|패딩\\s*(입|필요|각)|반팔\\s*(입|돼)|코트\\s*(입|필요)", t) &&
            !Router.has("쇼핑|사\\s*줘|추천\\s*브랜드|가격|사이즈", t)) return true
        return Router.has("우산|비 ?(와|와\\?|올|온대|오나|소식)|눈 ?(와|올|오나|소식)|추워|추울|더워|더울|쌀쌀", t) &&
            Router.has("오늘|내일|모레|이번 ?주|주말|지금|밖|오후|아침|저녁|밤|낮", t)
    }

    /** 오늘 0, 내일 1, 모레 2, 주말/이번 주 → -1(일주일) */
    fun dayOffset(t: String): Int = when {
        Router.has("이번 ?주|일주일|주간|주말|다음 ?주", t) -> -1
        Router.has("글피", t) -> 3
        Router.has("모레", t) -> 2
        Router.has("내일", t) -> 1
        else -> 0
    }

    // ───────── 위치 ─────────

    fun findPlace(ctx: Context, t: String): Place? {
        val city = cityIn(t)
        if (city != null) {
            CITIES[city]?.let { return Place(city, it.first, it.second) }
            geocode(ctx, city)?.let { return it }
        }
        here(ctx)?.let { return it }
        val fallback = ctx.getSharedPreferences("nao", Context.MODE_PRIVATE).getString("briefCity", "서울") ?: "서울"
        CITIES[fallback]?.let { return Place(fallback, it.first, it.second) }
        return geocode(ctx, fallback) ?: Place("서울", 37.5665, 126.9780)
    }

    @Suppress("DEPRECATION")
    fun geocode(ctx: Context, name: String): Place? = try {
        val a = Geocoder(ctx, java.util.Locale.KOREA).getFromLocationName(name, 1)?.firstOrNull()
        if (a != null) Place(name, a.latitude, a.longitude) else null
    } catch (_: Throwable) { null }

    /** 폰 위치 (마지막으로 알던 위치). 권한이 없으면 null */
    @SuppressLint("MissingPermission")
    fun here(ctx: Context): Place? {
        val ok = ctx.checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ctx.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!ok) return null
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val loc = listOf("fused", LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            .mapNotNull { p -> try { lm.getLastKnownLocation(p) } catch (_: Throwable) { null } }
            .maxByOrNull { it.time } ?: return null
        return Place(areaName(ctx, loc.latitude, loc.longitude) ?: "지금 있는 곳", loc.latitude, loc.longitude)
    }

    /** 위도·경도 → '청주시 흥덕구' 같은 이름 */
    @Suppress("DEPRECATION")
    fun areaName(ctx: Context, lat: Double, lon: Double): String? = try {
        val a = Geocoder(ctx, java.util.Locale.KOREA).getFromLocation(lat, lon, 1)?.firstOrNull()
        listOfNotNull(a?.locality ?: a?.adminArea, a?.subLocality ?: a?.thoroughfare).distinct().joinToString(" ").ifBlank { null }
    } catch (_: Throwable) { null }

    /** 주소 전체 (내 위치 알려줘) */
    @Suppress("DEPRECATION")
    fun address(ctx: Context, lat: Double, lon: Double): String? = try {
        Geocoder(ctx, java.util.Locale.KOREA).getFromLocation(lat, lon, 1)?.firstOrNull()?.getAddressLine(0)?.replace("대한민국 ", "")
    } catch (_: Throwable) { null }

    // ───────── 받아 오기 ─────────

    private fun get(url: String): String? = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 10000
        c.setRequestProperty("User-Agent", "NAO-Android")
        c.inputStream.bufferedReader().use { it.readText() }.also { c.disconnect() }
    } catch (_: Throwable) { null }

    fun fetch(p: Place): Report? {
        val u = "https://api.open-meteo.com/v1/forecast?latitude=${p.lat}&longitude=${p.lon}" +
            "&current=temperature_2m,relative_humidity_2m,apparent_temperature,weather_code,wind_speed_10m,precipitation" +
            "&hourly=temperature_2m,precipitation_probability,weather_code" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,sunrise,sunset" +
            "&timezone=auto&forecast_days=7&wind_speed_unit=ms"
        val j = get(u)?.let { try { JSONObject(it) } catch (_: Throwable) { null } } ?: return null
        val cur = j.optJSONObject("current") ?: return null
        val d = j.optJSONObject("daily")
        val days = mutableListOf<Day>()
        if (d != null) {
            val tt = d.optJSONArray("time")
            for (i in 0 until (tt?.length() ?: 0)) {
                days.add(Day(
                    LocalDate.parse(tt!!.getString(i)),
                    d.optJSONArray("weather_code")?.optInt(i) ?: 0,
                    d.optJSONArray("temperature_2m_max")?.optDouble(i) ?: Double.NaN,
                    d.optJSONArray("temperature_2m_min")?.optDouble(i) ?: Double.NaN,
                    d.optJSONArray("precipitation_probability_max")?.optInt(i) ?: 0,
                    d.optJSONArray("sunrise")?.optString(i)?.substringAfter('T') ?: "",
                    d.optJSONArray("sunset")?.optString(i)?.substringAfter('T') ?: "",
                ))
            }
        }
        val h = j.optJSONObject("hourly")
        val hours = mutableListOf<Hour>()
        if (h != null) {
            val tt = h.optJSONArray("time")
            val now = LocalDateTime.now().minusHours(1)
            for (i in 0 until (tt?.length() ?: 0)) {
                val time = try { LocalDateTime.parse(tt!!.getString(i)) } catch (_: Throwable) { continue }
                if (time.isBefore(now)) continue
                hours.add(Hour(time, h.optJSONArray("temperature_2m")?.optDouble(i) ?: Double.NaN,
                    h.optJSONArray("precipitation_probability")?.optInt(i) ?: 0, h.optJSONArray("weather_code")?.optInt(i) ?: 0))
                if (hours.size >= 24) break
            }
        }
        // 미세먼지 (따로 받는 곳)
        val aq = get("https://air-quality-api.open-meteo.com/v1/air-quality?latitude=${p.lat}&longitude=${p.lon}&current=pm10,pm2_5&timezone=auto")
            ?.let { try { JSONObject(it).optJSONObject("current") } catch (_: Throwable) { null } }
        return Report(
            p, cur.optDouble("temperature_2m"), cur.optDouble("apparent_temperature"), cur.optInt("relative_humidity_2m"),
            cur.optDouble("wind_speed_10m"), cur.optInt("weather_code"), cur.optDouble("precipitation", 0.0),
            days, hours,
            aq?.optDouble("pm10")?.takeIf { !it.isNaN() }, aq?.optDouble("pm2_5")?.takeIf { !it.isNaN() },
        )
    }

    // ───────── 말로 바꾸기 ─────────

    fun sky(code: Int): String = when (code) {
        0 -> "맑음"
        1 -> "대체로 맑음"
        2 -> "구름 조금"
        3 -> "흐림"
        45, 48 -> "안개"
        51, 53, 55 -> "이슬비"
        56, 57 -> "얼어붙는 이슬비"
        61 -> "약한 비"
        63 -> "비"
        65 -> "강한 비"
        66, 67 -> "얼어붙는 비"
        71 -> "약한 눈"
        73 -> "눈"
        75 -> "많은 눈"
        77 -> "싸락눈"
        80 -> "약한 소나기"
        81 -> "소나기"
        82 -> "강한 소나기"
        85, 86 -> "눈보라"
        95 -> "뇌우"
        96, 99 -> "우박 동반 뇌우"
        else -> "알 수 없음"
    }

    fun isWet(code: Int) = code in 51..67 || code in 80..82 || code >= 95
    fun isSnow(code: Int) = code in 71..77 || code in 85..86

    fun pm10Grade(v: Double) = when { v <= 30 -> "좋음"; v <= 80 -> "보통"; v <= 150 -> "나쁨"; else -> "매우 나쁨" }
    fun pm25Grade(v: Double) = when { v <= 15 -> "좋음"; v <= 35 -> "보통"; v <= 75 -> "나쁨"; else -> "매우 나쁨" }

    private fun d(v: Double) = if (v.isNaN()) "?" else Math.round(v).toString()

    private fun dayName(i: Int, date: LocalDate): String = when (i) {
        0 -> "오늘"; 1 -> "내일"; 2 -> "모레"
        else -> date.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.KOREAN)
    }

    /** '미세먼지 어때'에는 미세먼지만 (0.4.3) */
    fun dustSentence(r: Report): String {
        if (r.pm10 == null && r.pm25 == null) return "${r.place.name} 미세먼지 정보를 지금은 못 받았어."
        val g10 = r.pm10?.let { pm10Grade(it) }; val g25 = r.pm25?.let { pm25Grade(it) }
        val worst = listOfNotNull(g10, g25).maxByOrNull { listOf("좋음", "보통", "나쁨", "매우 나쁨").indexOf(it) } ?: "보통"
        val tip = when (worst) {
            "좋음" -> "공기 깨끗해. 환기하기 좋은 날이야."
            "보통" -> "무난해. 민감하면 오래 밖에 있을 때만 조심해."
            "나쁨" -> "밖에 오래 있으면 마스크 쓰는 게 좋아. 환기는 짧게."
            else -> "꼭 마스크 쓰고, 밖에서 운동은 쉬는 게 좋아."
        }
        return "${r.place.name} 지금 " + listOfNotNull(r.pm10?.let { "미세먼지 **$g10**(${Math.round(it)}㎍/㎥)" }, r.pm25?.let { "초미세먼지 **$g25**(${Math.round(it)}㎍/㎥)" }).joinToString(", ") +
            "야.\n$tip"
    }

    /** 앱이 바로 하는 짧은 대답 */
    fun sentence(r: Report, offset: Int): String {
        val sb = StringBuilder()
        if (offset == 0) {
            sb.append("${r.place.name} 지금 ${d(r.temp)}°, ${sky(r.code)}이야. 체감 ${d(r.feels)}°, 습도 ${r.humidity}%, 바람 ${"%.1f".format(r.wind)}m/s.")
            r.days.firstOrNull()?.let { sb.append("\n오늘은 최저 ${d(it.min)}° / 최고 ${d(it.max)}°, 비·눈 올 확률 ${it.rain}%.") }
            val pm = listOfNotNull(r.pm10?.let { "미세먼지 ${pm10Grade(it)}(${Math.round(it)})" }, r.pm25?.let { "초미세먼지 ${pm25Grade(it)}(${Math.round(it)})" })
            if (pm.isNotEmpty()) sb.append("\n").append(pm.joinToString(", ")).append(".")
            // 앞으로 12시간 안에 비·눈
            r.hours.take(12).firstOrNull { it.rain >= 50 || isWet(it.code) || isSnow(it.code) }?.let { h ->
                val hr = h.time.hour
                sb.append("\n${if (hr < 12) "오전" else "오후"} ${if (hr % 12 == 0) 12 else hr % 12}시쯤 ${if (isSnow(h.code)) "눈" else "비"} 소식이 있어 (확률 ${h.rain}%). 우산 챙겨.")
            }
        } else if (offset > 0) {
            val day = r.days.getOrNull(offset) ?: return "그날 예보는 아직 없어."
            sb.append("${r.place.name} ${dayName(offset, day.date)}(${day.date.monthValue}/${day.date.dayOfMonth})은 ${sky(day.code)}, 최저 ${d(day.min)}° / 최고 ${d(day.max)}°, 비·눈 올 확률 ${day.rain}%.")
            if (day.rain >= 50 || isWet(day.code) || isSnow(day.code)) sb.append(" 우산 챙기는 게 좋겠어.")
        } else {
            sb.append("${r.place.name} 일주일 날씨야.\n\n| 날 | 하늘 | 최저/최고 | 비 확률 |\n| --- | --- | --- | --- |\n")
            r.days.forEachIndexed { i, day ->
                sb.append("| ${dayName(i, day.date)} ${day.date.monthValue}/${day.date.dayOfMonth} | ${sky(day.code)} | ${d(day.min)}° / ${d(day.max)}° | ${day.rain}% |\n")
            }
        }
        return sb.toString().trim()
    }

    /** 두뇌에게 줄 자료 (우산 챙길까?, 뭐 입을까? 같은 질문용) */
    fun brief(r: Report): String = buildString {
        append("장소: ${r.place.name}\n")
        append("지금: ${d(r.temp)}도, ${sky(r.code)}, 체감 ${d(r.feels)}도, 습도 ${r.humidity}%, 바람 ${"%.1f".format(r.wind)}m/s\n")
        r.pm10?.let { append("미세먼지: ${pm10Grade(it)} (${Math.round(it)}㎍/㎥)\n") }
        r.pm25?.let { append("초미세먼지: ${pm25Grade(it)} (${Math.round(it)}㎍/㎥)\n") }
        append("앞으로 시간별: ")
        append(r.hours.take(12).filterIndexed { i, _ -> i % 3 == 0 }.joinToString(", ") { "${it.time.hour}시 ${d(it.temp)}도 ${sky(it.code)} 비확률${it.rain}%" })
        append("\n날짜별:\n")
        r.days.forEachIndexed { i, day -> append("- ${dayName(i, day.date)}(${day.date}): ${sky(day.code)}, ${d(day.min)}~${d(day.max)}도, 비확률 ${day.rain}%\n") }
    }

    /** 단순히 날씨를 묻는 말이면 앱이 바로 답한다. 우산·옷·외출처럼 판단이 필요하면 두뇌에게 */
    fun isDrone(t: String) = Router.has("드론", t)
    fun isSun(t: String) = Router.has("일몰|일출|해\\s*(지는|뜨는)|해\\s*(언제|몇\\s*시)|해가", t)

    fun sunText(r: Report, off0: Int): String {
        val off = off0.coerceIn(0, maxOf(0, r.days.size - 1))
        val dy = r.days.getOrNull(off) ?: return sentence(r, off)
        return try {
            val up = java.time.LocalDateTime.parse(dy.sunrise); val down = java.time.LocalDateTime.parse(dy.sunset)
            val len = java.time.Duration.between(up, down).toMinutes()
            val day = when (off) { 0 -> "오늘"; 1 -> "내일"; else -> "${dy.date.monthValue}월 ${dy.date.dayOfMonth}일" }
            "$day ${r.place.name} 해 뜨는 시각 **${hourMin(up)}**, 해 지는 시각 **${hourMin(down)}**이야. (낮 길이 ${len / 60}시간 ${len % 60}분)"
        } catch (_: Throwable) { sentence(r, off) }
    }

    /** 드론 날리기 좋은지 (바람·비·기온·해 지는 시각) — 무인항공기 공부하는 사용자용 */
    fun droneAdvice(r: Report): String = buildString {
        val w = r.wind
        val wet = r.precip > 0 || isWet(r.code) || isSnow(r.code)
        val verdict = when {
            wet -> "비나 눈이 와서 **날리면 안 돼**."
            w >= 8 -> "바람이 ${"%.1f".format(w)}m/s로 세서 **날리지 않는 게 좋아**."
            w >= 5 -> "바람이 ${"%.1f".format(w)}m/s라 **조심해서** 낮게 날려. 작은 드론은 밀릴 수 있어."
            else -> "바람이 ${"%.1f".format(w)}m/s로 약해서 **날리기 좋아**."
        }
        append("${r.place.name} 지금 ${tempShort(r.temp)}, ${sky(r.code)}. $verdict")
        if (r.temp <= 0) append("\n- 영하라 배터리가 빨리 닳아. 배터리를 따뜻하게 갖고 있다가 끼우고, 평소보다 일찍 내려.")
        else if (r.temp >= 33) append("\n- 너무 더워서 배터리·모터가 뜨거워질 수 있어. 짧게 날려.")
        if (r.humidity >= 90 && !wet) append("\n- 습도가 ${r.humidity}%라 렌즈에 김이 서릴 수 있어.")
        r.days.firstOrNull()?.sunset?.let { ss ->
            try {
                val sunset = java.time.LocalDateTime.parse(ss)
                val now = java.time.LocalDateTime.now()
                val sunrise = try { java.time.LocalDateTime.parse(r.days.first().sunrise) } catch (_: Throwable) { null }
                if (sunrise != null && now.isBefore(sunrise)) append("\n- 아직 해가 안 떴어 (해 뜨는 시각 ${hourMin(sunrise)}). 밤 비행은 따로 승인이 필요해.")
                else if (now.isAfter(sunset)) append("\n- 해가 졌어 (${hourMin(sunset)}). 해 진 뒤 비행은 따로 승인이 필요해.")
                else append("\n- 해 지는 시각 ${hourMin(sunset)}까지 날릴 수 있어.")
            } catch (_: Throwable) {}
        }
        append("\n- 비행 금지·제한 구역(공항 근처, 서울 도심 등)은 'Ready to Fly' 앱이나 드론 원스톱에서 꼭 확인해.")
    }

    private fun hourMin(t: java.time.LocalDateTime) = (if (t.hour < 12) "오전 " else "오후 ") + (if (t.hour % 12 == 0) 12 else t.hour % 12) + ":" + "%02d".format(t.minute)

    fun isOutfit(t: String) = Router.has("입|옷|외투|패딩|겉옷|코트|반팔", t) && !Router.has("우산", t)

    /** 기온별 옷차림 (최저·최고의 가운데 값 기준) */
    fun outfit(r: Report, off0: Int): String {
        val off = off0.coerceIn(0, maxOf(0, r.days.size - 1))
        val dy = r.days.getOrNull(off) ?: return sentence(r, off)
        val a = (dy.max + dy.min) / 2
        val wear = when {
            a >= 28 -> "민소매나 반팔, 반바지"
            a >= 23 -> "반팔이나 얇은 셔츠, 면바지"
            a >= 20 -> "얇은 가디건이나 긴팔 티"
            a >= 17 -> "얇은 니트나 맨투맨, 가디건"
            a >= 12 -> "자켓이나 가디건, 야상"
            a >= 9 -> "트렌치코트나 야상, 니트"
            a >= 5 -> "코트나 가죽 자켓, 히트텍"
            else -> "패딩이나 두꺼운 코트, 목도리"
        }
        val day = when (off) { 0 -> "오늘"; 1 -> "내일"; 2 -> "모레"; else -> "${dy.date.monthValue}월 ${dy.date.dayOfMonth}일" }
        return buildString {
            append("$day ${r.place.name}${if (r.place.name.lastOrNull()?.let { it in '가'..'힣' && (it - '가') % 28 != 0 } == true) "은" else "는"} 최저 ${tempShort(dy.min)} / 최고 ${tempShort(dy.max)}라서 **$wear** 정도가 좋아.")
            if (dy.max - dy.min >= 10) append(" 일교차가 ${d(dy.max - dy.min)}도나 돼서 겉옷은 꼭 챙겨.")
            if (dy.rain >= 50) append(" 비 올 확률 ${dy.rain}%라 우산도 챙겨.")
            if (off == 0 && r.feels < r.temp - 3) append(" 바람 때문에 지금은 ${tempShort(r.feels)}처럼 느껴져.")
        }
    }

    fun simple(t: String) = !Router.has("우산|입을|옷|외투|패딩|나가도|운동|세차|빨래|산책|캠핑|등산|여행|괜찮|해도 ?돼|할까|어떨까|추천", t)

    fun hourShort(h: Hour): String = "${h.time.hour}시"
    fun tempShort(v: Double): String = d(v) + "°"
}
