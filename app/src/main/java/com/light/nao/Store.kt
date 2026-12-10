package com.light.nao

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * 나오가 폰 안에 저장하는 모든 것.
 * - 대화방들 (files/rooms/방아이디.json)
 * - 기억 (files/memory.json): 나오가 모든 대화방에서 알고 있는 사용자 정보
 * - 스킬 (files/skills.json): 특정 일을 할 때 따르는 지시문 묶음
 */
class Store(context: Context) {

    data class Msg(val fromUser: Boolean, val text: String, val time: Long = System.currentTimeMillis(), val image: String? = null,
                   val steps: List<String> = emptyList())

    class Room(
        val id: String,
        var title: String,
        val created: Long,
        var updated: Long,
        val skills: MutableSet<String>,
        val messages: MutableList<Msg>,
    )

    data class Skill(val id: String, var name: String, var whenToUse: String, var instructions: String)

    private val base = context.filesDir
    private val roomDir = File(base, "rooms").apply { mkdirs() }
    private val stateFile = File(base, "state.json")
    private val memoryFile = File(base, "memory.json")
    private val skillsFile = File(base, "skills.json")

    val rooms: MutableList<Room> = loadRooms()
    /** 기억: 폴더 경로 → 사실 목록. 예) "나", "취향", "나오에게", "사람/여자친구", "하는 일/나오 앱" */
    val memory: LinkedHashMap<String, MutableList<String>> = loadMemory()
    val skills: MutableList<Skill> = loadSkills()
    var currentId: String = loadCurrent()
        set(v) { field = v; writeSafe(stateFile, JSONObject().put("current", v).toString()) }

    init {
        migrateOldChat()
        if (rooms.isEmpty()) newRoom()
        if (rooms.none { it.id == currentId }) currentId = sortedRooms().first().id
    }

    val current: Room get() = rooms.first { it.id == currentId }

    fun sortedRooms(): List<Room> = rooms.sortedByDescending { it.updated }

    // ───────── 대화방 ─────────

    fun newRoom(): Room {
        val now = System.currentTimeMillis()
        val r = Room(UUID.randomUUID().toString().take(8), "새 대화", now, now, mutableSetOf(), mutableListOf())
        rooms.add(r)
        saveRoom(r)
        currentId = r.id
        return r
    }

    fun addMessage(room: Room, msg: Msg) {
        room.messages.add(msg)
        room.updated = msg.time
        // 첫 질문으로 방 이름을 자동으로 정한다
        if (msg.fromUser && room.title == "새 대화") {
            val t = msg.text.replace('\n', ' ').trim()
            room.title = if (t.length > 20) t.take(20) + "…" else t
        }
        saveRoom(room)
    }

    fun saveRoom(r: Room) {
        val o = JSONObject()
            .put("id", r.id).put("title", r.title)
            .put("created", r.created).put("updated", r.updated)
            .put("skills", JSONArray(r.skills.toList()))
            .put("messages", JSONArray().apply {
                r.messages.forEach { m -> put(JSONObject().put("u", m.fromUser).put("t", m.text).put("time", m.time).apply {
                    if (m.image != null) put("img", m.image)
                    if (m.steps.isNotEmpty()) put("steps", JSONArray(m.steps))
                }) }
            })
        writeSafe(File(roomDir, "${r.id}.json"), o.toString())
    }

    fun deleteRoom(r: Room) {
        rooms.remove(r)
        File(roomDir, "${r.id}.json").delete()
        if (rooms.isEmpty()) newRoom()
        if (currentId == r.id) currentId = sortedRooms().first().id
    }

    private fun loadRooms(): MutableList<Room> {
        val list = mutableListOf<Room>()
        roomDir.listFiles { f -> f.name.endsWith(".json") }?.forEach { f ->
            try {
                val o = JSONObject(f.readText())
                val msgs = o.getJSONArray("messages")
                val sk = o.optJSONArray("skills") ?: JSONArray()
                list.add(Room(
                    o.getString("id"), o.getString("title"),
                    o.getLong("created"), o.getLong("updated"),
                    MutableList(sk.length()) { sk.getString(it) }.toMutableSet(),
                    MutableList(msgs.length()) { i ->
                        val m = msgs.getJSONObject(i)
                        Msg(m.getBoolean("u"), m.getString("t"), m.optLong("time", 0L), if (m.has("img")) m.getString("img") else null,
                            m.optJSONArray("steps")?.let { a -> List(a.length()) { a.getString(it) } } ?: emptyList())
                    },
                ))
            } catch (_: Throwable) {}
        }
        return list
    }

    private fun loadCurrent(): String = try {
        JSONObject(stateFile.readText()).getString("current")
    } catch (_: Throwable) { "" }

    /** 0.1.3까지 쓰던 한 개짜리 대화 기록(chat.json)을 첫 대화방으로 옮긴다. */
    private fun migrateOldChat() {
        val old = File(base, "chat.json")
        if (!old.exists()) return
        try {
            val arr = JSONArray(old.readText())
            if (arr.length() > 0) {
                val now = System.currentTimeMillis()
                val r = Room(UUID.randomUUID().toString().take(8), "예전 대화", now, now, mutableSetOf(),
                    MutableList(arr.length()) { i ->
                        val m = arr.getJSONObject(i); Msg(m.getBoolean("u"), m.getString("t"), now)
                    })
                rooms.add(r); saveRoom(r); currentId = r.id
            }
        } catch (_: Throwable) {}
        old.delete()
    }

    // ───────── 기억 ─────────

    val folders = listOf("나", "취향", "나오에게", "사람", "하는 일", "기타")

    fun memoryCount() = memory.values.sumOf { it.size }

    /** 폴더 이름을 정리한다 (작은 모델이 조금 다르게 써도 맞는 폴더로) */
    fun normPath(raw: String): String {
        val p = raw.trim().trim('/').replace(Regex("\\s*/\\s*"), "/")
        if (p.isEmpty()) return "나"
        val top = p.substringBefore('/').trim()
        val rest = if (p.contains('/')) p.substringAfter('/').trim() else ""
        val t = when (top) {
            "나", "사용자", "프로필", "내 정보", "나에 대해" -> "나"
            "취향", "좋아하는 것", "관심사", "습관" -> "취향"
            "나오에게", "부탁", "선호", "설정" -> "나오에게"
            "사람", "사람들", "친구", "가족" -> "사람"
            "하는 일", "일", "프로젝트", "할 일", "공부" -> "하는 일"
            else -> "기타"
        }
        return if ((t == "사람" || t == "하는 일") && rest.isNotEmpty()) "$t/$rest"
        else if (t == "사람" || t == "하는 일") "$t/기타" else t
    }

    fun addFact(path: String, fact: String): Boolean {
        val f = fact.trim(); if (f.isEmpty()) return false
        if (memory.values.flatten().any { similar(it, f) }) return false
        memory.getOrPut(normPath(path)) { mutableListOf() }.add(f)
        saveMemory(); return true
    }

    private fun similar(a: String, b: String): Boolean {
        val x = a.replace(" ", ""); val y = b.replace(" ", "")
        return x.isNotEmpty() && y.isNotEmpty() && (x.contains(y) || y.contains(x))
    }

    /** 나오가 대화 중에 스스로 바꾸는 기억. (종류, 폴더, 내용) 목록을 받아 적용하고, 바뀐 내용을 글로 돌려준다. */
    fun applyMemoryOps(ops: List<Triple<Char, String, String>>): List<String> {
        val done = mutableListOf<String>()
        ops.forEach { (op, path, body) ->
            val folder = normPath(path)
            when (op) {
                '+' -> if (addFact(folder, body)) done.add("기억함 ($folder): $body")
                '~' -> {
                    val parts = body.split("=>").map { it.trim() }
                    if (parts.size == 2 && parts[1].isNotBlank()) {
                        val hit = memory.entries.firstNotNullOfOrNull { (k, list) ->
                            list.indexOfFirst { similar(it, parts[0]) }.takeIf { it >= 0 }?.let { k to it }
                        }
                        if (hit != null) { memory[hit.first]!![hit.second] = parts[1]; saveMemory(); done.add("기억 고침 (${hit.first}): ${parts[1]}") }
                        else if (addFact(folder, parts[1])) done.add("기억함 ($folder): ${parts[1]}")
                    }
                }
                '-' -> memory.forEach { (k, list) ->
                    val hit = list.filter { similar(it, body) }
                    if (hit.isNotEmpty()) { list.removeAll(hit); hit.forEach { done.add("기억 지움 ($k): $it") } }
                }
            }
        }
        if (done.isNotEmpty()) saveMemory()
        return done
    }

    /** 설정서에 넣을 기억 글 (폴더별) */
    fun memoryText(): String = memory.entries.filter { it.value.isNotEmpty() }
        .sortedBy { e -> folders.indexOf(e.key.substringBefore('/')).let { if (it < 0) 99 else it } }
        .joinToString("\n") { (k, list) -> "$k:\n" + list.joinToString("\n") { "- $it" } }

    fun saveMemory() {
        memory.entries.removeAll { it.value.isEmpty() }
        val o = JSONObject()
        memory.forEach { (k, v) -> o.put(k, JSONArray(v)) }
        writeSafe(memoryFile, o.toString())
    }

    private fun loadMemory(): LinkedHashMap<String, MutableList<String>> {
        val map = LinkedHashMap<String, MutableList<String>>()
        try {
            val raw = memoryFile.readText().trim()
            if (raw.startsWith("[")) {
                // 0.1.9까지의 한 줄 목록 → '나' 폴더로 옮김
                val a = JSONArray(raw); if (a.length() > 0) map["나"] = MutableList(a.length()) { a.getString(it) }
            } else {
                val o = JSONObject(raw)
                o.keys().forEach { k -> val a = o.getJSONArray(k); map[k] = MutableList(a.length()) { a.getString(it) } }
            }
        } catch (_: Throwable) {}
        return map
    }

    // ───────── 스킬 ─────────

    fun saveSkills() = writeSafe(skillsFile, JSONArray().apply {
        skills.forEach { put(JSONObject().put("id", it.id).put("name", it.name).put("when", it.whenToUse).put("ins", it.instructions)) }
    }.toString())

    fun newSkillId(): String = UUID.randomUUID().toString().take(8)

    private fun loadSkills(): MutableList<Skill> {
        if (!skillsFile.exists()) {
            // 처음 한 번만 넣어 두는 예시 스킬 (지워도 됨)
            val list = mutableListOf(
                Skill("ex-sum", "요약", "글이나 대화를 짧게 정리할 때",
                    "핵심만 3~5줄 목록으로 정리해. 누가 한 말인지 절대 바꾸지 마."),
                Skill("ex-py", "파이썬선생", "파이썬을 배울 때",
                    "아주 쉬운 말로 한 단계씩 설명해. 코드를 보여줄 때는 실행하면 화면에 나오는 결과도 같이 보여줘."),
            )
            writeSafe(skillsFile, JSONArray().apply {
                list.forEach { put(JSONObject().put("id", it.id).put("name", it.name).put("when", it.whenToUse).put("ins", it.instructions)) }
            }.toString())
            return list
        }
        return try {
            val a = JSONArray(skillsFile.readText())
            MutableList(a.length()) { i ->
                val o = a.getJSONObject(i)
                Skill(o.getString("id"), o.getString("name"), o.optString("when"), o.getString("ins"))
            }
        } catch (_: Throwable) { mutableListOf() }
    }

    // ───────── 내보내기 ─────────

    fun exportRoom(r: Room): String {
        val sb = StringBuilder()
        sb.append("# 나오 대화: ").append(r.title).append("\n\n")
        sb.append("내보낸 때: ").append(fmt(System.currentTimeMillis())).append("\n\n---\n\n")
        r.messages.forEach { m ->
            sb.append(if (m.fromUser) "**나**" else "**나오**")
            if (m.time > 0) sb.append(" (").append(fmt(m.time)).append(")")
            if (m.image != null) sb.append(" [사진 첨부]")
            sb.append("\n\n").append(m.text).append("\n\n")
        }
        return sb.toString()
    }

    fun exportAll(): String = sortedRooms().joinToString("\n\n========\n\n") { exportRoom(it) }

    companion object {
        fun fmt(t: Long): String =
            java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.KOREA).format(java.util.Date(t))
    }

    private fun writeSafe(f: File, text: String) {
        try {
            val tmp = File(f.path + ".tmp"); tmp.writeText(text); tmp.renameTo(f)
        } catch (_: Throwable) {}
    }
}
