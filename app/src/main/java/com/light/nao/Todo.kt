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

    /** 앱이 바로 처리하면 대답, 아니면 null */
    fun handle(ctx: Context, t: String): String? {
        val s = t.trim().trimEnd('.', '!', '~', '?')
        // 할 일 추가
        Regex("^(?:할\\s*일|투두|todo)\\s*(?:에|로)?\\s*(?:추가|넣어|등록)?\\s*(?:해\\s*줘|줘)?\\s*[:：]\\s*(.+)$", RegexOption.IGNORE_CASE).find(s)?.let { m ->
            return addReply(ctx, "todo", m.groupValues[1])
        }
        Regex("^(.+?)\\s*(?:을|를)?\\s*할\\s*일(?:에|로|\\s*목록에)?\\s*(?:추가|넣어|등록|저장)\\s*(?:해\\s*)?(?:줘|줄래)?$").find(s)?.let { m ->
            return addReply(ctx, "todo", m.groupValues[1])
        }
        Regex("^할\\s*일\\s*(?:추가|등록)\\s+(.+)$").find(s)?.let { m -> return addReply(ctx, "todo", m.groupValues[1]) }
        // 할 일 보기
        if (Router.has("^(오늘\\s*)?할\\s*일\\s*(목록)?\\s*(뭐|뭐야|뭐 ?있어|보여|알려|확인|있어|남았|남은)", s) || Router.has("^(남은|내)\\s*할\\s*일", s) && !Router.has("추가|넣어", s))
            return showReply(ctx)
        // 끝냄
        Regex("^(.+?)\\s*(?:은|는|을|를)?\\s*(?:다\\s*)?(?:했어|했음|끝냈어|끝났어|완료|완료했어|체크해\\s*줘|지워\\s*줘)$").find(s)?.let { m ->
            val key = clean(m.groupValues[1]).replace(Regex("^할\\s*일\\s*"), "")
            if (key.isEmpty() || key.length > 40) return null
            val items = list(ctx, "todo")
            val hit = items.filter { !it.done }.firstOrNull { it.text.contains(key) || key.contains(it.text) } ?: return null
            if (Router.has("지워", s)) items.remove(hit) else hit.done = true
            save(ctx, "todo", items)
            val left = items.count { !it.done }
            return "'${hit.text}' ${if (Router.has("지워", s)) "지웠어" else "끝! 잘했어"}. 남은 할 일 ${left}개."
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
            if (notes.isEmpty()) return "아직 메모가 없어. '메모해줘: 주차 B2 34번'처럼 말해 줘."
            return "메모 ${notes.size}개야.\n\n" + notes.reversed().take(15).joinToString("\n") { "- " + it.text + "  (" + short(it.time) + ")" } +
                "\n\n왼쪽 목록 → 메모에서 보고 지울 수 있어."
        }
        return null
    }

    private fun addReply(ctx: Context, kind: String, raw: String): String? {
        val text = clean(raw)
        if (text.isEmpty()) return null
        // 쉼표로 여러 개: "우유, 계란, 빵"
        val parts = if (kind == "todo") text.split(Regex("\\s*[,、]\\s*|\\s+그리고\\s+")).filter { it.isNotBlank() } else listOf(text)
        parts.forEach { add(ctx, kind, it) }
        return if (kind == "todo") {
            val left = open(ctx).size
            (if (parts.size == 1) "할 일에 '${parts[0]}' 넣었어." else "할 일 ${parts.size}개 넣었어: " + parts.joinToString(", ")) + " 지금 남은 할 일 ${left}개."
        } else "메모했어: $text"
    }

    private fun showReply(ctx: Context): String {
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
