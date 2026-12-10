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

    data class Msg(val fromUser: Boolean, val text: String, val time: Long = System.currentTimeMillis(), val image: String? = null)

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
    val memory: MutableList<String> = loadMemory()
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
                r.messages.forEach { m -> put(JSONObject().put("u", m.fromUser).put("t", m.text).put("time", m.time).apply { if (m.image != null) put("img", m.image) }) }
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
                        Msg(m.getBoolean("u"), m.getString("t"), m.optLong("time", 0L), if (m.has("img")) m.getString("img") else null)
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

    /** 나오가 대화 중에 스스로 바꾸는 기억. 바뀐 내용을 사람이 읽을 글로 돌려준다. */
    fun applyMemoryOps(ops: List<Pair<Char, String>>): List<String> {
        val done = mutableListOf<String>()
        fun similar(a: String, b: String): Boolean {
            val x = a.replace(" ", ""); val y = b.replace(" ", "")
            return x.contains(y) || y.contains(x)
        }
        ops.forEach { (op, body) ->
            when (op) {
                '+' -> if (body.isNotBlank() && memory.none { similar(it, body) }) { memory.add(body); done.add("기억함: $body") }
                '~' -> {
                    val parts = body.split("=>").map { it.trim() }
                    if (parts.size == 2 && parts[1].isNotBlank()) {
                        val i = memory.indexOfFirst { similar(it, parts[0]) }
                        if (i >= 0) { memory[i] = parts[1]; done.add("기억 고침: ${parts[1]}") }
                        else if (memory.none { similar(it, parts[1]) }) { memory.add(parts[1]); done.add("기억함: ${parts[1]}") }
                    }
                }
                '-' -> {
                    val hit = memory.filter { similar(it, body) }
                    if (hit.isNotEmpty()) { memory.removeAll(hit); hit.forEach { done.add("기억 지움: $it") } }
                }
            }
        }
        if (done.isNotEmpty()) saveMemory()
        return done
    }

    fun saveMemory() = writeSafe(memoryFile, JSONArray(memory).toString())

    private fun loadMemory(): MutableList<String> = try {
        val a = JSONArray(memoryFile.readText()); MutableList(a.length()) { a.getString(it) }
    } catch (_: Throwable) { mutableListOf() }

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
