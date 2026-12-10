package com.light.nao

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.Charset

/**
 * 나오의 웹 검색. 돈 내는 API 없이, 공개된 검색 페이지를 직접 읽는다.
 * 1) 덕덕고(DuckDuckGo) 검색 결과 페이지 → 2) 안 되면 위키백과 검색
 * 그다음 위쪽 결과 몇 개의 본문 글을 가져와 나오에게 자료로 준다.
 */
object WebSearch {

    data class Source(val title: String, val url: String, val snippet: String, var text: String = "")

    private const val UA =
        "Mozilla/5.0 (Linux; Android 16; SM-F976N) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"

    /** 검색해서 결과 목록을 돌려준다. 실패하면 빈 목록. */
    fun search(query: String, max: Int = 5): List<Source> {
        val ddg = try { duckDuckGo(query, max) } catch (_: Throwable) { emptyList() }
        if (ddg.isNotEmpty()) return ddg
        return try { wikipedia(query, max) } catch (_: Throwable) { emptyList() }
    }

    /** 결과 페이지들의 본문을 읽어 채운다 (각각 최대 maxChars 글자). */
    fun readPages(sources: List<Source>, maxChars: Int = 1500, onEach: (Int) -> Unit = {}) {
        sources.forEachIndexed { i, s ->
            s.text = try { pageText(s.url).take(maxChars) } catch (_: Throwable) { "" }
            if (s.text.isBlank()) s.text = s.snippet
            onEach(i + 1)
        }
    }

    // ───────── 덕덕고 ─────────

    private fun duckDuckGo(query: String, max: Int): List<Source> {
        val body = "q=" + URLEncoder.encode(query, "UTF-8") + "&kl=kr-kr"
        val html = request("https://html.duckduckgo.com/html/", post = body)
        val out = mutableListOf<Source>()
        val linkRe = Regex("""<a[^>]+class="result__a"[^>]+href="([^"]+)"[^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
        val snipRe = Regex("""<a[^>]+class="result__snippet"[^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
        val links = linkRe.findAll(html).toList()
        val snips = snipRe.findAll(html).toList()
        links.forEachIndexed { i, m ->
            var href = m.groupValues[1].replace("&amp;", "&")
            // 덕덕고는 //duckduckgo.com/l/?uddg=진짜주소 형태로 감싸서 준다
            Regex("""uddg=([^&]+)""").find(href)?.let { href = URLDecoder.decode(it.groupValues[1], "UTF-8") }
            if (href.startsWith("//")) href = "https:$href"
            if (!href.startsWith("http") || href.contains("duckduckgo.com/y.js")) return@forEachIndexed
            val title = clean(m.groupValues[2])
            val snip = snips.getOrNull(i)?.let { clean(it.groupValues[1]) } ?: ""
            if (title.isNotBlank()) out.add(Source(title, href, snip))
        }
        return out.distinctBy { it.url }.take(max)
    }

    // ───────── 위키백과 (덕덕고가 막힐 때) ─────────

    private fun wikipedia(query: String, max: Int): List<Source> {
        val url = "https://ko.wikipedia.org/w/api.php?action=query&list=search&format=json&srlimit=$max&srsearch=" +
            URLEncoder.encode(query, "UTF-8")
        val arr = JSONObject(request(url)).getJSONObject("query").getJSONArray("search")
        return List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            val title = o.getString("title")
            Source(title, "https://ko.wikipedia.org/wiki/" + URLEncoder.encode(title.replace(' ', '_'), "UTF-8"),
                clean(o.optString("snippet")))
        }
    }

    // ───────── 페이지 본문 읽기 ─────────

    private fun pageText(url: String): String {
        val html = request(url, limit = 600_000)
        var s = html
        // 필요 없는 부분 지우기
        s = s.replace(Regex("(?is)<(script|style|noscript|svg|header|footer|nav|form|aside)[^>]*>.*?</\\1>"), " ")
        s = s.replace(Regex("(?s)<!--.*?-->"), " ")
        // 본문(article, main)이 있으면 그 부분만
        Regex("(?is)<(article|main)[^>]*>(.*?)</\\1>").find(s)?.let { if (it.groupValues[2].length > 500) s = it.groupValues[2] }
        s = s.replace(Regex("(?i)<br\\s*/?>|</p>|</h[1-6]>|</li>|</div>"), "\n")
        return clean(s).lines().map { it.trim() }.filter { it.length > 1 }.joinToString("\n")
            .replace(Regex("\n{3,}"), "\n\n")
    }

    private fun clean(h: String): String = h
        .replace(Regex("<[^>]+>"), " ")
        .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#x27;", "'").replace("&#39;", "'")
        .replace(Regex("&#(\\d+);")) { m -> m.groupValues[1].toIntOrNull()?.let { String(Character.toChars(it)) } ?: "" }
        .replace(Regex("[ \\t\\x0B\\f\\r]+"), " ")
        .trim()

    private fun request(url: String, post: String? = null, limit: Int = 1_500_000): String {
        var u = URL(url)
        var redirects = 0
        while (true) {
            val c = (u.openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000; readTimeout = 10000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Accept-Language", "ko-KR,ko;q=0.9,en;q=0.6")
                if (post != null) {
                    requestMethod = "POST"; doOutput = true
                    setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    outputStream.use { it.write(post.toByteArray()) }
                }
            }
            val code = c.responseCode
            if (code in 300..399 && redirects < 5) {
                val loc = c.getHeaderField("Location") ?: break
                u = URL(u, loc); redirects++; c.disconnect(); continue
            }
            if (code >= 400) { c.disconnect(); throw RuntimeException("HTTP $code") }
            val type = c.contentType ?: ""
            if (type.isNotEmpty() && !type.contains("text") && !type.contains("json") && !type.contains("xml")) {
                c.disconnect(); throw RuntimeException("글이 아닌 페이지")
            }
            val bytes = c.inputStream.use { input ->
                val buf = ByteArrayOutputStream(); val b = ByteArray(16 * 1024); var total = 0
                while (true) { val n = input.read(b); if (n < 0 || total > limit) break; buf.write(b, 0, n); total += n }
                buf.toByteArray()
            }
            c.disconnect()
            // 글자 방식(utf-8, euc-kr 등) 알아내기
            val cs = Regex("charset=([\\w-]+)", RegexOption.IGNORE_CASE).find(type)?.groupValues?.get(1)
                ?: Regex("charset=[\"']?([\\w-]+)", RegexOption.IGNORE_CASE).find(String(bytes, 0, minOf(bytes.size, 3000), Charsets.ISO_8859_1))?.groupValues?.get(1)
                ?: "UTF-8"
            return try { String(bytes, Charset.forName(cs)) } catch (_: Throwable) { String(bytes, Charsets.UTF_8) }
        }
        throw RuntimeException("주소를 따라갈 수 없음")
    }
}
