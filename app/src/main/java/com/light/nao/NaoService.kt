package com.light.nao

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder

/**
 * 앱을 잠깐 나가도 나오의 두뇌(3.7GB 모델)가 꺼지지 않게 붙잡아 두는 서비스.
 * 알림이 떠 있는 동안 폰이 앱을 함부로 끄지 않는다. 알림의 '끄기'를 누르면 두뇌를 내려놓고 멈춘다.
 */
class NaoService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_QUIET) {
            // 설정에서 '깨어 있기'를 끔: 알림만 내리고 두뇌는 그대로 둔다
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_TASK) {
            showNotification()
            runTask(intent.getStringExtra("kind") ?: "task", intent.getStringExtra("prompt") ?: "", intent.getStringExtra("msg") ?: "", 0)
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_STOP) {
            NaoBrain.unload {}
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        showNotification()
        return START_NOT_STICKY
    }

    private fun showNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "나오 대기", NotificationManager.IMPORTANCE_LOW).apply {
            description = "앱을 나가도 나오가 꺼지지 않게 해 주는 알림"
            setShowBadge(false)
        })
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, NaoService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_logo)
            .setContentTitle("나오가 깨어 있어")
            .setContentText("앱을 나가도 바로 이어서 쓸 수 있게 기다리는 중")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_close), "끄기", stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(ID, n)
    }

    // ───────── 예약 작업·아침 브리핑: 앱이 꺼져 있어도 나오가 일한다 ─────────

    private val bg = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    /** 0.4.3: '비 오면 알려줘' — 두뇌 없이 날씨 숫자만 보고, 비·눈 소식이 있을 때만 알림 */
    private fun rainCheck(prompt: String) {
        Thread {
            val prefs = getSharedPreferences("nao", MODE_PRIVATE)
            val r = try { Weather.findPlace(this, prompt.ifBlank { prefs.getString("briefCity", "") ?: "" })?.let { Weather.fetch(it) } } catch (_: Throwable) { null }
            val today = r?.days?.firstOrNull()
            val wetHour = r?.hours?.take(18)?.firstOrNull { it.rain >= 50 || Weather.isWet(it.code) || Weather.isSnow(it.code) }
            if (r != null && today != null && (today.rain >= 50 || wetHour != null)) {
                val snow = Weather.isSnow(today.code) || (wetHour != null && Weather.isSnow(wetHour.code))
                val whenTxt = wetHour?.let { h -> val hr = h.time.hour; " ${if (hr < 12) "오전" else "오후"} ${if (hr % 12 == 0) 12 else hr % 12}시쯤부터" } ?: ""
                val body = "${r.place.name} 오늘$whenTxt ${if (snow) "눈" else "비"} 소식이 있어 (확률 ${maxOf(today.rain, wetHour?.rain ?: 0)}%). 우산 챙겨!"
                Reminders.notify(this, Reminders.CHANNEL_DONE, 3500 + (System.currentTimeMillis() % 500).toInt(), if (snow) "나오: 오늘 눈 와요" else "나오: 오늘 비 와요", body)
                val p = getSharedPreferences("nao_tasks", MODE_PRIVATE)
                val arr = try { org.json.JSONArray(p.getString("results", "[]")) } catch (_: Throwable) { org.json.JSONArray() }
                arr.put(org.json.JSONObject().put("title", "비 알림").put("prompt", "비 오면 알려 주기").put("text", body).put("time", System.currentTimeMillis()))
                p.edit().putString("results", arr.toString()).apply()
            }
            main.post { if (!getSharedPreferences("nao", MODE_PRIVATE).getBoolean("keepAwake", true)) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() } }
        }.start()
    }

    private fun runTask(kind: String, prompt: String, msg: String, attempt: Int) {
        if (kind == "rain") { rainCheck(prompt); return }
        // 0.4.7: 앱 기록만으로 답할 수 있는 예약(하루·이번 주 정리, 디데이, 공휴일 등)은 두뇌 없이 바로
        if (kind == "task") localAnswer(prompt)?.let { done(kind, msg, prompt, it); return }
        val prefs = getSharedPreferences("nao", MODE_PRIVATE)
        val store = try { Store(this) } catch (_: Throwable) { null }
        val sys = NaoBrain.buildPrompt(store?.memoryText() ?: "", store?.skills ?: emptyList(), prefs.getString("style", "") ?: "")
        if (NaoBrain.busy || NaoBrain.state == NaoBrain.State.LOADING) {
            // 지금 대화 중이면 1분 뒤 다시 (최대 15번)
            if (attempt < 15) main.postDelayed({ runTask(kind, prompt, msg, attempt + 1) }, 60_000)
            else done(kind, msg, prompt, null)
            return
        }
        val go = { bg.execute { work(kind, prompt, msg, sys) } }
        if (NaoBrain.state != NaoBrain.State.READY) {
            val model = java.io.File(getExternalFilesDir(null), MainActivity.MODEL_FILE)
            if (!model.exists()) { done(kind, msg, prompt, null); return }
            NaoBrain.load(this, model.path, sys, emptyList(), "__task__", prefs.getBoolean("cpuOnly", false), prefs.getBoolean("fastMtp", false)) { ok ->
                if (ok) go() else done(kind, msg, prompt, null)
            }
        } else go()
    }

    private fun localAnswer(p: String): String? = try {
        when {
            Life.isWeekSummary(p) -> Life.weekSummary(this)
            Life.isDaySummary(p) -> "오늘 하루 정리야.\n" + Life.daySummary(this).ifEmpty { "오늘은 기록한 게 없어." }
            Router.has("디데이|기념일", p) -> Life.ddayHandle(this, "디데이 보여줘")
            Router.has("가계부|얼마\\s*썼|지출", p) -> Life.summary(this, p, java.time.LocalDate.now(), table = false)
            Router.has("수업|시간표|공강", p) -> Life.timetableHandle(this, p.replace(Regex("매일|매주|평일|아침|저녁|\\d+\\s*시(\\s*\\d+\\s*분)?에?|알려\\s*줘?"), " ").trim().ifEmpty { "오늘 수업 뭐야" })
            else -> Kit.reply(p.replace(Regex("^(매일|매주\\s*[월화수목금토일]요일|평일)\\s*(아침|저녁|밤)?\\s*(\\d+\\s*시(\\s*\\d+\\s*분)?에?)?\\s*"), ""))?.first
        }
    } catch (_: Throwable) { null }

    /** (일하는 스레드에서) 자료를 모으고 나오에게 묻는다 */
    private fun work(kind: String, prompt: String, msg: String, sys: String) {
        val prefs = getSharedPreferences("nao", MODE_PRIVATE)
        val material = StringBuilder()
        val ask: String
        if (kind == "brief") {
            val city = prefs.getString("briefCity", "") ?: ""
            val today = java.time.LocalDate.now()
            val ev = PhoneTools.events(this, today, today.plusDays(1))
            material.append("[오늘 일정]\n").append(if (ev.isEmpty()) "(없음)" else ev.joinToString("\n") { "- $it" }).append("\n\n")
            val endOfDay = today.plusDays(1).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            val rs = Reminders.all(this).filter { it.at in System.currentTimeMillis()..endOfDay }
            material.append("[오늘 알림 예약]\n").append(if (rs.isEmpty()) "(없음)" else rs.joinToString("\n") {
                "- " + Reminders.pretty(java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(it.at), java.time.ZoneId.systemDefault())) + " " + it.msg
            }).append("\n\n")
            // 0.4.0: 날씨는 기상 수치로 (검색 글 대신)
            val w = try { Weather.findPlace(this, city)?.let { Weather.fetch(it) } } catch (_: Throwable) { null }
            material.append("[날씨 (정확한 수치)]\n").append(w?.let { Weather.brief(it) } ?: "(못 받음)").append("\n")
            val todos = Todo.open(this)
            material.append("[남은 할 일]\n").append(if (todos.isEmpty()) "(없음)" else todos.take(8).joinToString("\n") { "- " + it.text }).append("\n")
            ask = "아침 브리핑을 해 줘. 날씨(기온, 비·눈, 미세먼지), 오늘 일정, 오늘 알림, 남은 할 일 순서로 짧게. 숫자는 자료 그대로. 없는 건 없다고 해."
        } else {
            if (Router.needsSearch(prompt) || Router.has(Router.TASK_VERBS, prompt)) {
                val found = try { WebSearch.search(Router.searchQuery(prompt), 5).take(3).also { WebSearch.readPages(it, 1200) {} } } catch (_: Throwable) { emptyList() }
                if (found.isNotEmpty()) material.append("[웹에서 찾은 자료]\n").append(found.joinToString("\n\n") { it.title + "\n" + it.text.ifBlank { it.snippet } }).append("\n")
            }
            ask = prompt + "\n(사용자가 예약해 둔 일이야. 바로 결과만 짧게 알려 줘. 자료 번호나 주소는 쓰지 마.)"
        }
        val text = Router.nowLine() + "\n" + material + "\n[할 일]\n" + ask
        main.post { NaoBrain.oneShot(sys, text) { out -> main.post { done(kind, msg, prompt, out) } } }
    }

    private fun done(kind: String, msg: String, prompt: String, out: String?) {
        val clean = out?.let { TextFilter.clean(it).replace(Regex("\\[[^\\]]{0,80}\\]"), "").trim() }
        val title = if (kind == "brief") "나오 아침 브리핑" else "나오 예약 작업: $msg"
        val body = clean?.ifBlank { null } ?: "지금은 할 수 없었어. 앱을 열어서 다시 부탁해 줘."
        Reminders.notify(this, Reminders.CHANNEL_DONE, 3000 + (System.currentTimeMillis() % 1000).toInt(), title, body)
        // 앱을 열면 '예약 작업' 대화방에 옮겨 둔다
        val p = getSharedPreferences("nao_tasks", MODE_PRIVATE)
        val arr = try { org.json.JSONArray(p.getString("results", "[]")) } catch (_: Throwable) { org.json.JSONArray() }
        arr.put(org.json.JSONObject().put("title", title).put("prompt", if (kind == "brief") "아침 브리핑" else prompt).put("text", body).put("time", System.currentTimeMillis()))
        p.edit().putString("results", arr.toString()).apply()
        if (!getSharedPreferences("nao", MODE_PRIVATE).getBoolean("keepAwake", true)) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
    }

    companion object {
        const val CHANNEL = "nao_awake"
        const val ID = 7
        const val ACTION_STOP = "com.light.nao.STOP"
        const val ACTION_QUIET = "com.light.nao.QUIET"
        const val ACTION_TASK = "com.light.nao.TASK"
    }
}
