package com.light.nao

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 대화 기록을 폰 안(앱 전용 폴더)에 저장한다.
 * 앱을 나갔다 와도, 폰이 앱을 정리해도 대화가 남아 있게 하기 위함.
 */
class ChatStore(context: Context) {

    data class Msg(val fromUser: Boolean, val text: String)

    private val file = File(context.filesDir, "chat.json")
    val messages: MutableList<Msg> = load()

    private fun load(): MutableList<Msg> = try {
        if (!file.exists()) mutableListOf() else {
            val arr = JSONArray(file.readText())
            MutableList(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                Msg(o.getBoolean("u"), o.getString("t"))
            }
        }
    } catch (_: Throwable) {
        mutableListOf()
    }

    fun add(msg: Msg) { messages.add(msg); save() }

    fun clear() { messages.clear(); save() }

    private fun save() {
        try {
            val arr = JSONArray()
            messages.forEach { arr.put(JSONObject().put("u", it.fromUser).put("t", it.text)) }
            val tmp = File(file.path + ".tmp")
            tmp.writeText(arr.toString())
            tmp.renameTo(file)
        } catch (_: Throwable) {}
    }

    /** 두뇌에게 다시 들려줄 최근 대화 (너무 길면 두뇌가 감당 못 하니 뒤쪽만). */
    fun recentForBrain(maxMessages: Int = 16, maxChars: Int = 1200): List<Msg> =
        messages.takeLast(maxMessages).map {
            if (it.text.length > maxChars) it.copy(text = it.text.take(maxChars) + "…") else it
        }
}
