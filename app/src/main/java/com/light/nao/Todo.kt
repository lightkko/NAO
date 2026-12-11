package com.light.nao

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 할 일과 메모 (0.4.0). 폰 안에만 저장한다.
 * 말: "할 일 추가: 우유 사기", "우유 사기 할 일에 넣어줘", "할 일 보여줘", "우유 사기 다 했어", "할 일 다 지워"
 *     "메모해줘: 주차 B2 34번", "메모 보여줘"
 */
object Todo {

    data class Item(val id: Long, var text: String, var done: Boolean, val time: Long)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("nao_todo", Context.MODE_PRIVATE)

    fun list(ctx: Context, kind: String): MutableList<Item> {
        val a = try { JSONArray(prefs(ctx).getString(kind, "[]")) } catch (_: Throwable) { JSONArray() }
        return MutableList(a.length()) { i -> a.getJSONObject(i).let { Item(it.getLong("id"), it.getString("text"), it.optBoolean("done"), it.optLong("time")) } }
    }

    fun save(ctx: Context, kind: String, items: List<Item>) {
        val a = JSONArray()
        items.forEach { a.put(JSONObject().put("id", it.id).put("text", it.text).put("done", it.done).put("time", it.time)) }
        prefs(ctx).edit().putString(kind, a.toString()).apply()
    }

    fun add(ctx: Context, kind: String, text: String): Item {
        val items = list(ctx, kind)
        val it = Item(System.currentTimeMillis(), text.trim(), false, System.currentTimeMillis())
        items.add(it); save(ctx, kind, items)
        return it
    }

    fun open(ctx: Context) = list(ctx, "todo").filter { !it.done }

    // ───────── 말 알아듣기 ─────────

    private fun clean(s: String) = s.trim().trim(':', ',', '.', ' ', '"', '\'', '“', '”')
        .replace(Regex("^(을|를|이|가)\\s+"), "").replace(Regex("\\s*(을|를)$"), "").trim()

    /** '응'이라고 하면 할 일 (지울까? 같은 물음 뒤) */
    var pendingYes: ((Context) -> String)? = null
    /** 마지막으로 보여 준 목록 ("note" / "todo") — '너가 지워줘' 같은 말이 무엇을 가리키는지 */
    var lastShown: String? = null

    /** 앱이 바로 처리하면 대답, 아니면 null */
    fun handle(ctx: Context, t: String): String? {
        val s = t.trim().trimEnd('.', '!', '~', '?')
        val yes = pendingYes
        pendingYes = null
        if (yes != null && Router.has("^(응|ㅇㅇ|ㅇ|어|웅|그래|좋아|네|예|지워|해 ?줘|ok|오케이|콜|ㄱㄱ|고고)$", s)) return yes(ctx)
        // 할 일 추가
        Regex("^(?:할\\s*일|투두|todo)\\s*(?:에|로)?\\s*(?:추가|넣어|등록)?\\s*(?:해\\s*줘|줘)?\\s*[:：]\\s*(.+)$", RegexOption.IGNORE_CASE).find(s)?.let { m ->
            return addReply(ctx, "todo", m.groupValues[1])
        }
        Regex("^(.+?)\\s*(?:을|를)?\\s*할\\s*일(?:에|로|\\s*목록에)?\\s*(?:추가|넣어|등록|저장)\\s*(?:해\\s*)?(?:줘|줄래)?$").find(s)?.let { m ->
            return addReply(ctx, "todo", m.groupValues[1])
        }
        Regex("^할\\s*일\\s*(?:추가|등록)\\s+(.+)$").find(s)?.let { m -> return addReply(ctx, "todo", m.groupValues[1]) }
        Regex("^(.+?)\\s+할\\s*일\\s*(?:추가|등록)$").find(s)?.let { m -> return addReply(ctx, "todo", m.groupValues[1]) }
        // 할 일 보기
        if (Router.has("^(오늘\\s*)?할\\s*일\\s*(목록)?\\s*(뭐|뭐야|뭐 ?있어|보여|알려|확인|있어|남았|남은)", s) || Router.has("^(남은|내)\\s*할\\s*일", s) && !Router.has("추가|넣어", s))
            return showReply(ctx)
        // 메모 지우기 (0.4.2: '너가 지워줘' → 두뇌가 '지웠어'라고만 하고 안 지움)
        Regex("^(?:메모|노트)?\\s*(\\d+)\\s*번\\s*(?:메모)?\\s*(?:지워|삭제)").find(s)?.let { mm ->
            val notes = list(ctx, "note").sortedByDescending { it.time }
            val n = mm.groupValues[1].toInt()
            val hit = notes.getOrNull(n - 1) ?: return "메모 ${n}번은 없어. 메모는 ${notes.size}개야."
            save(ctx, "note", list(ctx, "note").filter { it.id != hit.id })
            return "메모 '${hit.text}' 지웠어."
        }
        if (lastShown == "todo" && Router.has("^(너가|니가|네가|그냥|그거|이거|그것)?\\s*(다\\s*)?(지워|삭제|없애)", s)) {
            val open = list(ctx, "todo").filter { !it.done }
            if (open.isEmpty()) return "지울 할 일이 없어."
            if (Router.has("다\\s*(지워|삭제|없애)", s)) { pendingYes = { c -> save(c, "todo", emptyList()); "할 일을 모두 지웠어." }; return "할 일 ${open.size}개를 모두 지울까? (응 / 아니)" }
            if (open.size == 1) { save(ctx, "todo", list(ctx, "todo").filter { it.id != open[0].id }); return "할 일 '${open[0].text}' 지웠어." }
            return "어떤 할 일을 지울까? '○○ 지워'처럼 이름으로 말해 줘.\n\n" + open.joinToString("\n") { "- " + it.text }
        }
        if (Router.has("^(그\\s*)?(메모|노트)\\s*(다|전부|모두)?\\s*(지워|삭제|없애)|^(그거|그것|이거)\\s*(지워|삭제)", s) ||
            (lastShown == "note" && Router.has("^(너가|니가|네가|그냥)?\\s*(다\\s*)?(지워|삭제|없애)", s))) {
            val notes = list(ctx, "note").sortedByDescending { it.time }
            if (notes.isEmpty()) return "지울 메모가 없어."
            if (Router.has("다|전부|모두", s)) { pendingYes = { c -> save(c, "note", emptyList()); "메모를 모두 지웠어." }; return "메모 ${notes.size}개를 모두 지울까? (응 / 아니)" }
            if (notes.size == 1) { save(ctx, "note", emptyList()); return "메모 '${notes[0].text}' 지웠어." }
            return "어떤 메모를 지울까? 번호로 말해 줘 (예: 1번 지워).\n\n" + notes.take(10).mapIndexed { i, it -> "${i + 1}. ${it.text}" }.joinToString("\n")
        }
        // 끝냄
        Regex("^(.+?)\\s*(?:은|는|을|를|도)?\\s*(?:다\\s*)?(?:했어|했음|했다|했지|함|끝냈어|끝냈음|끝냄|끝났어|끝남|끝|완료|완료했어|완료함|해치웠어|체크해\\s*줘|체크|지워\\s*줘|지워)$").find(s)?.let { m ->
            val key = clean(m.groupValues[1]).replace(Regex("^할\\s*일\\s*(에서\\s*)?"), "")
            if (key.isEmpty() || key.length > 40) return null
            val items = list(ctx, "todo")
            val open = items.filter { !it.done }
            val hit = open.firstOrNull { it.text == key } ?: open.firstOrNull { it.text.contains(key) || key.contains(it.text) } ?: return null
            val del = Router.has("지워", s)
            // '우유 계란'처럼 띄어 쓴 한 줄에서 '우유'만 끝낸 경우: 그 낱말만 떼서 끝냄 처리
            val words = hit.text.split(Regex("\\s+"))
            if (!del && words.size > 1 && key in words) {
                hit.text = words.filter { it != key }.joinToString(" ")
                items.add(Item(System.currentTimeMillis(), key, true, System.currentTimeMillis()))
                save(ctx, "todo", items)
                return "'$key' 끝! 잘했어. 남은 할 일: ${items.filter { !it.done }.joinToString(", ") { it.text }}"
            }
            if (del) items.remove(hit) else hit.done = true
            save(ctx, "todo", items)
            val left = items.filter { !it.done }
            return "'${hit.text}' ${if (del) "지웠어" else "끝! 잘했어"}. " +
                (if (left.isEmpty()) "남은 할 일은 없어!" else "남은 할 일 ${left.size}개: " + left.take(5).joinToString(", ") { it.text })
        }
        if (Router.has("^(할\\s*일|투두)\\s*(다|전부|모두)\\s*(지워|삭제)", s)) {
            save(ctx, "todo", emptyList()); return "할 일을 모두 지웠어."
        }
        if (Router.has("^(끝낸|완료한)\\s*할\\s*일\\s*(지워|정리)", s)) {
            save(ctx, "todo", list(ctx, "todo").filter { !it.done }); return "끝낸 할 일을 정리했어."
        }
        // 메모
        Regex("^(?:메모|노트)\\s*(?:해\\s*줘|해\\s*둬|해|좀)?\\s*[:：]\\s*(.+)$").find(s)?.let { m -> return addReply(ctx, "note", m.groupValues[1]) }
        Regex("^(.+?)\\s*(?:이?라고)?\\s*(?:메모|적어)\\s*(?:해\\s*)?(?:줘|둬|놔\\s*줘|놔)$").find(s)?.let { m ->
            val body = clean(m.groupValues[1])
            if (body.length < 2) return null
            return addReply(ctx, "note", body)
        }
        if (Router.has("^(내\\s*)?(메모|노트)\\s*(목록)?\\s*(뭐|보여|알려|확인|있어)", s)) {
            val notes = list(ctx, "note")
            lastShown = "note"
            if (notes.isEmpty()) return "아직 메모가 없어. '메모해줘: 주차 B2 34번'처럼 말해 줘."
            return "메모 ${notes.size}개야.\n\n" + notes.sortedByDescending { it.time }.take(15).mapIndexed { i, it -> "${i + 1}. " + it.text + "  (" + short(it.time) + ")" }.joinToString("\n") +
                "\n\n지우려면 '1번 지워'처럼 말해 줘."
        }
        return null
    }

    private fun addReply(ctx: Context, kind: String, raw: String): String? {
        val text = clean(raw)
        if (text.isEmpty()) return null
        // 쉼표로 여러 개: "우유, 계란, 빵"
        var parts = if (kind == "todo") text.split(Regex("\\s*[,、]\\s*|\\s+그리고\\s+|\\s+랑\\s+|\\s+하고\\s+")).filter { it.isNotBlank() } else listOf(text)
        // 쉼표 없이 '우유 계란 빵'처럼 짧은 이름만 늘어놓았으면 나눈다 ('과제 제출', '우유 사기'는 그대로)
        if (kind == "todo" && parts.size == 1) {
            val w = text.split(Regex("\\s+"))
            val action = Regex("(기|하기|사기|가기|보기|하고|해야|제출|정리|청소|준비|예약|확인|연락|공부|운동|구매|결제|신청|복습|예습|발표|빨래|설거지|산책|찾기|보내기|받기|만들기|고치기)$")
            val shortNames = w.all { it.length in 1..4 && it.matches(Regex("[가-힣A-Za-z0-9]+")) && !action.containsMatchIn(it) }
            // 두 낱말이면 둘 다 두 글자 이하일 때만 ('우유 계란'은 나누고 '아이폰 충전기'는 그대로)
            if (shortNames && (w.size in 3..6 || (w.size == 2 && w.all { it.length <= 2 }))) parts = w
        }
        parts.forEach { add(ctx, kind, it) }
        return if (kind == "todo") {
            val left = open(ctx).size
            (if (parts.size == 1) "할 일에 '${parts[0]}' 넣었어." else "할 일 ${parts.size}개 넣었어: " + parts.joinToString(", ")) + " 지금 남은 할 일 ${left}개." +
                (if (parts.size == 1 && parts[0].contains(' ')) "\n(따로 넣고 싶으면 '우유, 계란'처럼 쉼표로 나눠 줘)" else "")
        } else "메모했어: $text"
    }

    private fun showReply(ctx: Context): String {
        lastShown = "todo"
        val items = list(ctx, "todo")
        val open = items.filter { !it.done }
        if (items.isEmpty()) return "할 일이 비어 있어. '할 일 추가: 우유 사기'처럼 말해 줘."
        val sb = StringBuilder(if (open.isEmpty()) "남은 할 일이 없어. 다 끝냈네!" else "남은 할 일 ${open.size}개야.\n")
        open.forEach { sb.append("\n- ").append(it.text) }
        val done = items.filter { it.done }
        if (done.isNotEmpty()) sb.append("\n\n끝낸 것: ").append(done.takeLast(5).joinToString(", ") { it.text })
        sb.append("\n\n끝내면 '○○ 다 했어'라고 말해 줘.")
        return sb.toString()
    }

    fun short(t: Long): String {
        val d = java.time.Instant.ofEpochMilli(t).atZone(java.time.ZoneId.systemDefault())
        return "${d.monthValue}/${d.dayOfMonth}"
    }
}
