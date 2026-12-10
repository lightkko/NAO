package com.light.nao

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import java.io.File

class MainActivity : Activity() {

    companion object {
        const val MODEL_FILE = "gemma-4-E4B-it.litertlm"
        const val MODEL_URL =
            "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/main/gemma-4-E4B-it.litertlm"
        const val MODEL_MIN_BYTES = 3_000_000_000L   // 받은 파일이 이보다 작으면 실패로 본다
        const val NEED_FREE_BYTES = 4_500_000_000L   // 받기 전에 필요한 여유 공간
        const val REQ_SAVE_ROOM = 11
        const val REQ_SAVE_ALL = 12

        val BLUE = Color.parseColor("#1E90FF")
        val LIGHT_BLUE = Color.parseColor("#E8F3FF")
        val BG = Color.parseColor("#FFFFFF")
        val AI_BUBBLE = Color.parseColor("#F1F3F5")
        val TEXT = Color.parseColor("#16181D")
        val SUB = Color.parseColor("#8A8F98")
        val RED = Color.parseColor("#E5484D")
    }

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var frame: FrameLayout
    private lateinit var root: LinearLayout
    private lateinit var roomTitle: TextView
    private lateinit var status: TextView
    private lateinit var newChatBtn: TextView
    private lateinit var moreBtn: TextView
    private lateinit var body: FrameLayout
    private lateinit var chatScroll: ScrollView
    private lateinit var chatList: LinearLayout
    private lateinit var inputBar: LinearLayout
    private lateinit var input: EditText
    private lateinit var sendBtn: Button
    private var panel: View? = null
    private var backCallback: OnBackInvokedCallback? = null

    private val prefs by lazy { getSharedPreferences("nao", Context.MODE_PRIVATE) }
    private val store by lazy { Store(applicationContext) }
    private val modelFile by lazy { File(getExternalFilesDir(null), MODEL_FILE) }

    /** 두뇌가 깨어나기 전에 보낸 말 (깨어나면 바로 보낸다) */
    private var pendingText: String? = null
    private var pendingAnswer: LinearLayout? = null

    // ───────────────────────── 화면 만들기 ─────────────────────────

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        setContentView(frame)
        decideStart()
    }

    private fun dp(v: Int) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
    ).toInt()

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
    }

    private fun iconButton(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label
        setTextColor(TEXT)
        textSize = 22f
        gravity = Gravity.CENTER
        setPadding(dp(10), dp(4), dp(10), dp(4))
        setOnClickListener { onClick() }
    }

    private fun buildUi() {
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT

        frame = FrameLayout(this).apply { setBackgroundColor(BG) }
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        frame.addView(root, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        // 위쪽 막대: ☰ 대화 목록 | 나오 + 방 이름 + 상태 | ⋯ 메뉴 | 새 대화
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(10), dp(12), dp(10))
        }
        top.addView(iconButton("☰") { openPanel() })
        val titleBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(4), 0, 0, 0) }
        val titleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
        titleRow.addView(TextView(this).apply {
            text = "나오"; setTextColor(BLUE); textSize = 22f; typeface = Typeface.DEFAULT_BOLD
        })
        roomTitle = TextView(this).apply {
            setTextColor(TEXT); textSize = 14f; maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(8), 0, 0, dp(3))
        }
        titleRow.addView(roomTitle, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        titleBox.addView(titleRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        status = TextView(this).apply { setTextColor(SUB); textSize = 12f }
        titleBox.addView(status)
        top.addView(titleBox, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        moreBtn = iconButton("⋯") { roomMenu() }.apply { visibility = View.GONE }
        top.addView(moreBtn)
        newChatBtn = TextView(this).apply {
            text = "새 대화"
            setTextColor(BLUE)
            textSize = 14f
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = GradientDrawable().apply {
                setStroke(dp(1), BLUE); cornerRadius = dp(18).toFloat()
            }
            visibility = View.GONE
            setOnClickListener { onNewRoom() }
        }
        top.addView(newChatBtn)
        root.addView(top, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // 가운데: 대화 목록 또는 안내 화면
        body = FrameLayout(this)
        chatList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(4), dp(14), dp(12))
            // 말풍선이 입력칸의 초점을 뺏지 않게 한다
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
        chatScroll = ScrollView(this).apply {
            isFillViewport = true
            isFocusable = false
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            addView(chatList, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        body.addView(chatScroll, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        root.addView(body, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        // 아래쪽: 입력칸 + 보내기
        inputBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(10))
            visibility = View.GONE
        }
        input = EditText(this).apply {
            hint = "나오에게 말하기"
            setHintTextColor(SUB)
            setTextColor(TEXT)
            textSize = 16f
            background = rounded(AI_BUBBLE, 22)
            setPadding(dp(16), dp(11), dp(16), dp(11))
            maxLines = 5
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_SEND
            isFocusable = true
            isFocusableInTouchMode = true
            // 한 번만 눌러도 바로 키보드가 뜨게 한다
            setOnClickListener { openKeyboard() }
            setOnFocusChangeListener { _, has -> if (has) openKeyboard() }
        }
        inputBar.addView(input, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        sendBtn = Button(this).apply {
            text = "보내기"
            setTextColor(Color.WHITE)
            textSize = 15f
            isAllCaps = false
            background = rounded(BLUE, 22)
            minWidth = 0; minimumWidth = 0
            setPadding(dp(18), 0, dp(18), 0)
            stateListAnimator = null
            setOnClickListener { onSendOrStop() }
        }
        inputBar.addView(sendBtn, LinearLayout.LayoutParams(WRAP_CONTENT, dp(46)).apply {
            leftMargin = dp(8)
        })
        root.addView(inputBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // 상태바, 내비게이션바, 키보드 높이만큼 여백을 준다
        frame.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            val ime = insets.getInsets(WindowInsets.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            if (ime.bottom > 0) scrollToBottom()
            WindowInsets.CONSUMED
        }
    }

    // ───────────────────────── 시작 순서 ─────────────────────────

    private fun decideStart() {
        when {
            NaoBrain.state == NaoBrain.State.READY -> showChat()
            modelReady() -> { showChat(); startBrain() }
            prefs.getLong("downloadId", -1L) != -1L -> watchDownload()
            else -> showDownloadIntro()
        }
    }

    private fun modelReady() =
        prefs.getBoolean("modelOk", false) && modelFile.exists() && modelFile.length() > MODEL_MIN_BYTES

    private fun centerPanel(vararg views: View) {
        body.removeAllViews()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(32), 0, dp(32), dp(40))
        }
        views.forEach { box.addView(it, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) }) }
        body.addView(box, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    private fun label(text: String, size: Float = 15f, color: Int = TEXT, bold: Boolean = false) =
        TextView(this).apply {
            this.text = text; textSize = size; setTextColor(color)
            gravity = Gravity.CENTER
            if (bold) typeface = Typeface.DEFAULT_BOLD
            setLineSpacing(0f, 1.25f)
        }

    private fun blueButton(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        setTextColor(Color.WHITE); textSize = 16f; isAllCaps = false
        background = rounded(BLUE, 24)
        stateListAnimator = null
        setPadding(dp(20), dp(14), dp(20), dp(14))
        setOnClickListener { onClick() }
    }

    // ───────────────────────── 모델 받기 ─────────────────────────

    private fun showDownloadIntro(extra: String = "") {
        status.text = "두뇌가 아직 없어요"
        val free = StatFs(getExternalFilesDir(null)!!.path).availableBytes
        val freeGb = "%.1f".format(free / 1_000_000_000.0)
        centerPanel(
            label("나오의 두뇌 받기", 22f, BLUE, true),
            label("처음 한 번만 Gemma 4 E4B 모델(약 3.7GB)을 받아요.\n와이파이에서 받는 걸 추천해요.\n받은 뒤에는 인터넷 없이도 대화할 수 있어요.", 15f, SUB),
            label("남은 저장공간: ${freeGb}GB", 13f, SUB),
            label(extra, 14f, Color.parseColor("#E5484D")),
            blueButton("두뇌 받기 시작") { startDownload() },
        )
    }

    private fun startDownload() {
        val free = StatFs(getExternalFilesDir(null)!!.path).availableBytes
        if (free < NEED_FREE_BYTES) {
            showDownloadIntro("저장공간이 부족해요. 4.5GB 이상 비워 주세요.")
            return
        }
        if (modelFile.exists()) modelFile.delete()
        val dm = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
        val req = DownloadManager.Request(Uri.parse(MODEL_URL)).apply {
            setTitle("나오 두뇌 받는 중")
            setDescription("Gemma 4 E4B (약 3.7GB)")
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
            setDestinationInExternalFilesDir(this@MainActivity, null, MODEL_FILE)
            setAllowedOverMetered(true)
            setAllowedOverRoaming(false)
        }
        val id = dm.enqueue(req)
        prefs.edit().putLong("downloadId", id).putBoolean("modelOk", false).apply()
        watchDownload()
    }

    private fun watchDownload() {
        status.text = "두뇌 받는 중"
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progressTintList = android.content.res.ColorStateList.valueOf(BLUE)
        }
        val pct = label("준비 중…", 15f, SUB)
        centerPanel(
            label("나오의 두뇌 받는 중", 22f, BLUE, true),
            bar, pct,
            label("앱을 닫아도 계속 받아져요.", 13f, SUB),
        )
        val dm = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
        val id = prefs.getLong("downloadId", -1L)
        val tick = object : Runnable {
            override fun run() {
                if (isFinishing || isDestroyed) return
                val c = dm.query(DownloadManager.Query().setFilterById(id))
                if (c == null || !c.moveToFirst()) {
                    c?.close()
                    prefs.edit().remove("downloadId").apply()
                    showDownloadIntro("받기가 취소됐어요. 다시 시도해 주세요.")
                    return
                }
                val st = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                val done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                val reason = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                c.close()
                when (st) {
                    DownloadManager.STATUS_SUCCESSFUL -> {
                        prefs.edit().remove("downloadId").apply()
                        if (modelFile.exists() && modelFile.length() > MODEL_MIN_BYTES) {
                            prefs.edit().putBoolean("modelOk", true).apply()
                            showChat()
                            startBrain()
                        } else {
                            showDownloadIntro("받은 파일이 이상해요. 다시 받아 주세요.")
                        }
                        return
                    }
                    DownloadManager.STATUS_FAILED -> {
                        prefs.edit().remove("downloadId").apply()
                        showDownloadIntro("받기에 실패했어요 (코드 $reason). 다시 시도해 주세요.")
                        return
                    }
                    else -> {
                        if (total > 0) {
                            bar.progress = (done * 1000 / total).toInt()
                            pct.text = "%.2f / %.2f GB  (%d%%)".format(
                                done / 1e9, total / 1e9, done * 100 / total
                            )
                        } else {
                            pct.text = "%.2f GB 받음".format(done / 1e9)
                        }
                        if (st == DownloadManager.STATUS_PAUSED) pct.append("\n잠시 멈춤 (인터넷 연결 확인)")
                    }
                }
                ui.postDelayed(this, 700)
            }
        }
        ui.post(tick)
    }

    // ───────────────────────── 두뇌 ─────────────────────────

    /** 지금 방에 맞는 설정서 (기본 + 기억 + 이 방에서 켠 스킬) */
    private fun promptFor(room: Store.Room): String =
        NaoBrain.buildPrompt(store.memory, store.skills.filter { it.id in room.skills })

    private fun keyFor(room: Store.Room, prompt: String) = room.id + "|" + prompt.hashCode()

    private fun startBrain() {
        status.text = "두뇌 깨우는 중… (먼저 써 둬도 돼요)"
        val room = store.current
        val prompt = promptFor(room)
        // 기다리는 말이 있으면 그 말은 빼고 들려준다 (깨어난 뒤 따로 보냄)
        val history = if (pendingText != null) room.messages.dropLast(1) else room.messages.toList()
        NaoBrain.load(applicationContext, modelFile.path, prompt, history, keyFor(room, prompt)) { ok ->
            ui.post {
                if (isFinishing || isDestroyed) return@post
                if (ok) {
                    updateStatus()
                    refreshButtons()
                    flushPending()
                } else {
                    status.text = "두뇌를 깨우지 못했어요"
                    centerPanel(
                        label("두뇌를 깨우지 못했어요", 20f, RED, true),
                        label(NaoBrain.lastError, 13f, SUB),
                        blueButton("다시 시도") { showChat(); startBrain() },
                        blueButton("두뇌 다시 받기") {
                            prefs.edit().putBoolean("modelOk", false).apply()
                            inputBar.visibility = View.GONE
                            newChatBtn.visibility = View.GONE
                            moreBtn.visibility = View.GONE
                            showDownloadIntro()
                        },
                    )
                }
            }
        }
    }

    /** 두뇌의 대화가 지금 방·설정과 맞는지 보고, 다르면 다시 연 뒤 then()을 실행한다. */
    private fun ensureBrain(history: List<Store.Msg>, then: () -> Unit) {
        val room = store.current
        val prompt = promptFor(room)
        val k = keyFor(room, prompt)
        if (NaoBrain.key == k) { then(); return }
        status.text = "대화 준비 중…"
        NaoBrain.reset(prompt, history, k) { ui.post { updateStatus(); then() } }
    }

    private fun updateStatus() {
        roomTitle.text = store.current.title
        val skillCount = store.current.skills.count { id -> store.skills.any { it.id == id } }
        val extra = buildString {
            if (store.memory.isNotEmpty()) append(" · 기억 ").append(store.memory.size)
            if (skillCount > 0) append(" · 스킬 ").append(skillCount)
        }
        status.text = when (NaoBrain.state) {
            NaoBrain.State.READY -> "준비됨 · ${NaoBrain.backendName}$extra"
            NaoBrain.State.LOADING -> "두뇌 깨우는 중… (먼저 써 둬도 돼요)"
            else -> status.text
        }
    }

    // ───────────────────────── 대화 화면 ─────────────────────────

    private fun showChat() {
        body.removeAllViews()
        body.addView(chatScroll, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        inputBar.visibility = View.VISIBLE
        newChatBtn.visibility = View.VISIBLE
        moreBtn.visibility = View.VISIBLE
        renderRoom()
        input.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_SEND) { onSendOrStop(); true } else false
        }
        updateStatus()
        refreshButtons()
    }

    /** 지금 방의 대화를 화면에 다시 그린다. */
    private fun renderRoom() {
        chatList.removeAllViews()
        val room = store.current
        if (room.messages.isEmpty()) addTextBubble("안녕, 나는 나오야. 뭐든 말해 줘.", false)
        else room.messages.forEach { m ->
            if (m.fromUser) addTextBubble(m.text, true) else renderAnswer(newAnswerBox(), m.text)
        }
        roomTitle.text = room.title
        scrollToBottom()
    }

    private fun openKeyboard() {
        input.requestFocus()
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
            .showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun hideKeyboard() {
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(input.windowToken, 0)
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    private fun copy(text: String) {
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("나오", text))
        toast("복사했어요")
    }

    private fun bubbleText(text: String, fromUser: Boolean) = TextView(this).apply {
        this.text = text
        textSize = 16f
        setLineSpacing(0f, 1.25f)
        setTextColor(if (fromUser) Color.WHITE else TEXT)
        // 길게 누르면 복사
        setOnLongClickListener { copy(this.text.toString()); true }
    }

    private fun addTextBubble(text: String, fromUser: Boolean): TextView {
        val tv = bubbleText(text, fromUser).apply {
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = rounded(if (fromUser) BLUE else AI_BUBBLE, 18)
            maxWidth = (resources.displayMetrics.widthPixels * 0.8).toInt()
        }
        chatList.addView(tv, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            topMargin = dp(8)
            gravity = if (fromUser) Gravity.END else Gravity.START
        })
        scrollToBottom()
        return tv
    }

    /** 나오의 대답 칸 (글과 코드 상자를 섞어 담는 상자) */
    private fun newAnswerBox(): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = rounded(AI_BUBBLE, 18)
        }
        chatList.addView(box, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            topMargin = dp(8); gravity = Gravity.START
        })
        return box
    }

    /** 대답 글을 ``` 기준으로 나눠서, 코드 부분은 코드 상자 + 복사 버튼으로 보여준다. */
    private fun renderAnswer(box: LinearLayout, raw: String) {
        box.removeAllViews()
        val wide = (resources.displayMetrics.widthPixels * 0.86).toInt()
        val parts = raw.split("```")
        parts.forEachIndexed { i, part ->
            if (i % 2 == 0) {
                val t = part.trim('\n', ' ')
                if (t.isNotEmpty()) box.addView(bubbleText(t, false).apply { maxWidth = wide - dp(28) })
            } else {
                // 첫 줄은 언어 이름 (python 등)
                val nl = part.indexOf('\n')
                val lang = if (nl >= 0) part.substring(0, nl).trim() else ""
                val code = (if (nl >= 0) part.substring(nl + 1) else part).trimEnd()
                box.addView(codeBlock(lang, code), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    topMargin = dp(8); bottomMargin = dp(4)
                })
            }
        }
        if (box.childCount == 0) box.addView(bubbleText("…", false))
        // 코드 상자가 있으면 대답 칸을 넓게
        box.layoutParams = (box.layoutParams as LinearLayout.LayoutParams).apply {
            width = if (parts.size > 1) wide else WRAP_CONTENT
        }
    }

    private fun codeBlock(lang: String, code: String): View {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Color.parseColor("#E3E7EC"), 12)
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(6), 0)
        }
        head.addView(TextView(this).apply {
            text = lang.ifEmpty { "코드" }; textSize = 12f; setTextColor(SUB)
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        head.addView(TextView(this).apply {
            text = "복사"; textSize = 13f; setTextColor(BLUE)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { copy(code) }
        })
        wrap.addView(head)
        val codeView = TextView(this).apply {
            text = code
            typeface = Typeface.MONOSPACE
            textSize = 13f
            setTextColor(TEXT)
            setHorizontallyScrolling(true)
            setPadding(dp(12), dp(4), dp(12), dp(12))
            setOnLongClickListener { copy(code); true }
        }
        wrap.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(codeView)
        })
        return wrap
    }

    private fun scrollToBottom() {
        chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun refreshButtons() {
        sendBtn.text = if (NaoBrain.busy) "멈춤" else "보내기"
        val idle = !NaoBrain.busy && pendingText == null
        newChatBtn.isEnabled = idle
        newChatBtn.alpha = if (idle) 1f else 0.4f
    }

    private fun isIdle(): Boolean {
        if (NaoBrain.busy || pendingText != null) { toast("나오가 대답하는 중이에요. 끝나고 해 주세요."); return false }
        return true
    }

    // ───────────────────────── 보내기 ─────────────────────────

    private val rememberCmd = Regex("^(기억해줘|기억해 줘|기억해)[\\s:,.]+(.+)$", RegexOption.DOT_MATCHES_ALL)
    private val forgetCmd = Regex("^(잊어줘|잊어 줘|잊어|까먹어)[\\s:,.]+(.+)$", RegexOption.DOT_MATCHES_ALL)
    private val skillCmd = Regex("^/(\\S+)\\s*(.*)$", RegexOption.DOT_MATCHES_ALL)

    private fun onSendOrStop() {
        if (NaoBrain.busy) { NaoBrain.stop(); return }
        val text = input.text.toString().trim()
        if (text.isEmpty()) return
        if (pendingText != null) return  // 이미 기다리는 말이 있음
        input.setText("")
        val room = store.current

        // 1) 기억 명령은 두뇌를 거치지 않고 앱이 바로 처리한다 (확실하게 저장되도록)
        rememberCmd.find(text)?.let { m ->
            val fact = m.groupValues[2].trim()
            store.memory.add(fact); store.saveMemory()
            localReply(room, text, "기억했어: $fact\n(☰ → 기억 관리에서 고치거나 지울 수 있어)")
            return
        }
        forgetCmd.find(text)?.let { m ->
            val key = m.groupValues[2].trim()
            val hit = store.memory.filter { it.contains(key) }
            if (hit.isEmpty()) localReply(room, text, "'$key'에 대한 기억은 없어.")
            else {
                store.memory.removeAll(hit); store.saveMemory()
                localReply(room, text, "잊었어:\n" + hit.joinToString("\n") { "- $it" })
            }
            return
        }

        // 2) /스킬이름 으로 시작하면 그 스킬의 지시문을 이번 말에만 붙인다
        var toBrain = text
        skillCmd.find(text)?.let { m ->
            val name = m.groupValues[1]
            val sk = store.skills.firstOrNull { it.name.replace(" ", "") == name }
            if (sk == null) {
                localReply(room, text, "'$name' 스킬이 없어. 있는 스킬: " +
                    store.skills.joinToString(", ") { "/" + it.name.replace(" ", "") }.ifEmpty { "없음" })
                return
            }
            val req = m.groupValues[2].trim().ifEmpty { "이 스킬대로 도와줘." }
            toBrain = "[이번에 쓸 스킬: ${sk.name}]\n${sk.instructions}\n\n[요청]\n$req"
        }

        addTextBubble(text, true)
        store.addMessage(room, Store.Msg(true, text))
        roomTitle.text = room.title
        val box = newAnswerBox()
        if (NaoBrain.state != NaoBrain.State.READY) {
            // 두뇌가 아직 깨는 중이면 기다렸다가 보낸다
            pendingText = toBrain
            pendingAnswer = box
            renderAnswer(box, "두뇌가 깨는 중이라 잠깐만 기다려 줘…")
            if (NaoBrain.state == NaoBrain.State.ERROR || NaoBrain.state == NaoBrain.State.EMPTY) startBrain()
            refreshButtons()
            return
        }
        val history = room.messages.dropLast(1)
        renderAnswer(box, "…")
        ensureBrain(history) { ask(toBrain, box) }
    }

    /** 두뇌 없이 앱이 바로 대답하는 경우 (기억 명령 등) */
    private fun localReply(room: Store.Room, userText: String, reply: String) {
        addTextBubble(userText, true)
        store.addMessage(room, Store.Msg(true, userText))
        renderAnswer(newAnswerBox(), reply)
        store.addMessage(room, Store.Msg(false, reply))
        roomTitle.text = room.title
        updateStatus()
    }

    private fun flushPending() {
        val t = pendingText ?: return
        val box = pendingAnswer ?: return
        pendingText = null; pendingAnswer = null
        val history = store.current.messages.dropLast(1)
        ensureBrain(history) { ask(t, box) }
    }

    private fun ask(text: String, box: LinearLayout) {
        val room = store.current
        renderAnswer(box, "…")
        val raw = StringBuilder()
        var lastDraw = 0L
        NaoBrain.send(
            text,
            onChunk = { piece ->
                raw.append(piece)
                val now = System.currentTimeMillis()
                if (now - lastDraw > 120) {  // 너무 자주 다시 그리지 않게
                    lastDraw = now
                    val shown = TextFilter.clean(raw.toString()).trimStart()
                    ui.post { renderAnswer(box, shown.ifEmpty { "…" }); scrollToBottom() }
                }
            },
            whenDone = {
                val shown = TextFilter.clean(raw.toString()).trim()
                ui.post {
                    if (shown.isEmpty()) renderAnswer(box, "(대답이 멈췄어)")
                    else {
                        renderAnswer(box, shown)
                        store.addMessage(room, Store.Msg(false, shown))
                    }
                    scrollToBottom()
                    refreshButtons()
                }
            },
            whenError = { msg ->
                val shown = TextFilter.clean(raw.toString()).trim()
                ui.post {
                    if (shown.isEmpty()) {
                        renderAnswer(box, "(문제가 생겨서 대화를 다시 정리할게. 한 번 더 말해 줘)\n$msg")
                        // 대화가 너무 길어진 경우 등: 최근 대화만 들고 다시 연다
                        NaoBrain.reset(promptFor(room), NaoBrain.trim(room.messages, 8), keyFor(room, promptFor(room))) {
                            ui.post { refreshButtons() }
                        }
                    } else {
                        renderAnswer(box, shown)
                        store.addMessage(room, Store.Msg(false, shown))
                    }
                    refreshButtons()
                }
            },
        )
        refreshButtons()
    }

    // ───────────────────────── 대화방 ─────────────────────────

    private fun onNewRoom() {
        if (!isIdle()) return
        val cur = store.current
        // 지금 방이 비어 있으면 새로 만들지 않고 그대로 쓴다
        if (cur.messages.isNotEmpty()) store.newRoom()
        hideKeyboard()
        closePanel()
        renderRoom()
        updateStatus()
        input.setText("")
    }

    private fun openRoom(room: Store.Room) {
        if (room.id == store.currentId) { closePanel(); return }
        if (!isIdle()) return
        store.currentId = room.id
        closePanel()
        renderRoom()
        updateStatus()
    }

    private fun roomMenu(room: Store.Room = store.current) {
        val items = arrayOf("이 대화에서 쓸 스킬", "이름 바꾸기", "공유하기", "파일로 저장", "이 대화 지우기")
        AlertDialog.Builder(this)
            .setTitle(room.title)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> pickRoomSkills(room)
                    1 -> renameRoom(room)
                    2 -> shareText(store.exportRoom(room), room.title)
                    3 -> { exportTarget = room; saveFile("나오-${safeName(room.title)}.md", REQ_SAVE_ROOM) }
                    4 -> confirmDelete(room)
                }
            }.show()
    }

    private fun pickRoomSkills(room: Store.Room) {
        if (store.skills.isEmpty()) { toast("스킬이 없어요. ☰ → 스킬 관리에서 만들어 주세요."); return }
        val names = store.skills.map { "${it.name}  ·  ${it.whenToUse}" }.toTypedArray()
        val checked = store.skills.map { it.id in room.skills }.toBooleanArray()
        AlertDialog.Builder(this)
            .setTitle("이 대화에서 항상 쓸 스킬")
            .setMultiChoiceItems(names, checked) { _, i, on -> checked[i] = on }
            .setPositiveButton("저장") { _, _ ->
                room.skills.clear()
                store.skills.forEachIndexed { i, s -> if (checked[i]) room.skills.add(s.id) }
                store.saveRoom(room)
                updateStatus()
                toast("다음 말부터 적용돼요")
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun renameRoom(room: Store.Room) {
        val e = dialogInput(room.title, "대화 이름")
        AlertDialog.Builder(this).setTitle("이름 바꾸기").setView(pad(e))
            .setPositiveButton("저장") { _, _ ->
                val t = e.text.toString().trim()
                if (t.isNotEmpty()) { room.title = t; store.saveRoom(room); updateStatus(); refreshPanel() }
            }
            .setNegativeButton("취소", null).show()
    }

    private fun confirmDelete(room: Store.Room) {
        if (room.id == store.currentId && !isIdle()) return
        AlertDialog.Builder(this).setTitle("이 대화를 지울까요?")
            .setMessage("'${room.title}' 대화가 완전히 지워져요. 되돌릴 수 없어요.")
            .setPositiveButton("지우기") { _, _ ->
                val wasCurrent = room.id == store.currentId
                store.deleteRoom(room)
                if (wasCurrent) { renderRoom(); updateStatus() }
                refreshPanel()
            }
            .setNegativeButton("취소", null).show()
    }

    // ───────────────────────── 내보내기 ─────────────────────────

    private var exportTarget: Store.Room? = null

    private fun safeName(t: String) = t.replace(Regex("[^0-9A-Za-z가-힣 _-]"), "").trim().take(30).ifEmpty { "대화" }

    private fun shareText(text: String, title: String) {
        val i = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "나오 대화: $title")
            putExtra(Intent.EXTRA_TEXT, text)
        }
        startActivity(Intent.createChooser(i, "대화 공유하기"))
    }

    private fun saveFile(name: String, req: Int) {
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/markdown"
            putExtra(Intent.EXTRA_TITLE, name)
        }
        try { startActivityForResult(i, req) } catch (_: Throwable) { toast("파일 저장 화면을 열 수 없어요") }
    }

    @Deprecated("Activity 기본 방식 사용")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        val text = when (requestCode) {
            REQ_SAVE_ROOM -> exportTarget?.let { store.exportRoom(it) }
            REQ_SAVE_ALL -> store.exportAll()
            else -> null
        } ?: return
        try {
            contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
            toast("저장했어요")
        } catch (t: Throwable) { toast("저장 실패: ${t.message}") }
    }

    // ───────────────────────── 기억 관리 ─────────────────────────

    private fun memoryManager() {
        val items = store.memory.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("기억 (${items.size}개)")
            .apply {
                if (items.isEmpty()) setMessage("아직 기억이 없어요.\n채팅에 \"기억해 나는 무인항공기학과야\"처럼 쓰거나, 아래 '추가'를 눌러요.")
                else setItems(items) { _, i -> editMemory(i) }
            }
            .setPositiveButton("추가") { _, _ -> editMemory(-1) }
            .setNegativeButton("닫기", null)
            .show()
    }

    private fun editMemory(index: Int) {
        val e = dialogInput(if (index >= 0) store.memory[index] else "", "예: 나는 무인항공기학과 1학년이야")
        AlertDialog.Builder(this)
            .setTitle(if (index >= 0) "기억 고치기" else "기억 추가")
            .setView(pad(e))
            .setPositiveButton("저장") { _, _ ->
                val t = e.text.toString().trim()
                if (t.isNotEmpty()) {
                    if (index >= 0) store.memory[index] = t else store.memory.add(t)
                    store.saveMemory(); updateStatus()
                }
                memoryManager()
            }
            .apply {
                if (index >= 0) setNeutralButton("지우기") { _, _ ->
                    store.memory.removeAt(index); store.saveMemory(); updateStatus(); memoryManager()
                }
            }
            .setNegativeButton("취소") { _, _ -> memoryManager() }
            .show()
    }

    // ───────────────────────── 스킬 관리 ─────────────────────────

    private fun skillManager() {
        val items = store.skills.map { "/${it.name.replace(" ", "")}  ·  ${it.whenToUse}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("스킬 (${items.size}개)")
            .apply {
                if (items.isEmpty()) setMessage("아직 스킬이 없어요. '추가'를 눌러 만들어요.")
                else setItems(items) { _, i -> editSkill(i) }
            }
            .setPositiveButton("추가") { _, _ -> editSkill(-1) }
            .setNegativeButton("닫기", null)
            .show()
    }

    private fun editSkill(index: Int) {
        val sk = if (index >= 0) store.skills[index] else null
        val name = dialogInput(sk?.name ?: "", "이름 (예: 요약)")
        val whenUse = dialogInput(sk?.whenToUse ?: "", "언제 쓰는지 (예: 긴 글을 정리할 때)")
        val ins = dialogInput(sk?.instructions ?: "", "나오가 따를 지시문", lines = 5)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(TextView(this@MainActivity).apply {
                text = "채팅에서 /이름 으로 한 번만 쓰거나, 대화방 ⋯ 메뉴에서 그 방에 계속 켜 둘 수 있어요."
                textSize = 13f; setTextColor(SUB)
            })
            listOf(name, whenUse, ins).forEach { v ->
                addView(v, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
            }
        }
        AlertDialog.Builder(this)
            .setTitle(if (sk != null) "스킬 고치기" else "스킬 만들기")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("저장") { _, _ ->
                val n = name.text.toString().trim()
                val i = ins.text.toString().trim()
                if (n.isEmpty() || i.isEmpty()) { toast("이름과 지시문은 꼭 써 주세요"); editSkill(index); return@setPositiveButton }
                if (sk != null) { sk.name = n; sk.whenToUse = whenUse.text.toString().trim(); sk.instructions = i }
                else store.skills.add(Store.Skill(store.newSkillId(), n, whenUse.text.toString().trim(), i))
                store.saveSkills(); updateStatus(); skillManager()
            }
            .apply {
                if (sk != null) setNeutralButton("지우기") { _, _ ->
                    store.skills.removeAt(index); store.saveSkills()
                    store.rooms.forEach { r -> if (r.skills.remove(sk.id)) store.saveRoom(r) }
                    updateStatus(); skillManager()
                }
            }
            .setNegativeButton("취소") { _, _ -> skillManager() }
            .show()
    }

    private fun dialogInput(value: String, hintText: String, lines: Int = 1) = EditText(this).apply {
        setText(value)
        hint = hintText
        textSize = 15f
        if (lines > 1) {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = lines
            gravity = Gravity.TOP or Gravity.START
        }
    }

    private fun pad(v: View) = FrameLayout(this).apply {
        setPadding(dp(20), dp(8), dp(20), 0)
        addView(v)
    }

    // ───────────────────────── 왼쪽 대화 목록 ─────────────────────────

    private fun openPanel() {
        if (panel != null) return
        hideKeyboard()
        val scrim = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#66000000"))
            setOnClickListener { closePanel() }
        }
        val side = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
            isClickable = true
            setPadding(0, dp(12), 0, dp(8))
        }
        scrim.addView(side, FrameLayout.LayoutParams((resources.displayMetrics.widthPixels * 0.8).toInt().coerceAtMost(dp(380)), MATCH_PARENT))
        frame.addView(scrim, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        panel = scrim
        fillPanel(side)
        if (Build.VERSION.SDK_INT >= 33) {
            backCallback = OnBackInvokedCallback { closePanel() }.also {
                onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, it)
            }
        }
    }

    private fun closePanel() {
        val p = panel ?: return
        frame.removeView(p)
        panel = null
        if (Build.VERSION.SDK_INT >= 33) backCallback?.let { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) }
        backCallback = null
    }

    private fun refreshPanel() {
        val p = panel as? FrameLayout ?: return
        val side = p.getChildAt(0) as LinearLayout
        side.removeAllViews()
        fillPanel(side)
    }

    private fun panelRow(text: String, sub: String? = null, active: Boolean = false, onClick: () -> Unit,
                         onLong: (() -> Unit)? = null) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(12), dp(16), dp(12))
        if (active) background = rounded(LIGHT_BLUE, 12)
        addView(TextView(this@MainActivity).apply {
            this.text = text; textSize = 15f; setTextColor(if (active) BLUE else TEXT); maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            if (active) typeface = Typeface.DEFAULT_BOLD
        })
        if (sub != null) addView(TextView(this@MainActivity).apply { this.text = sub; textSize = 12f; setTextColor(SUB) })
        setOnClickListener { onClick() }
        if (onLong != null) setOnLongClickListener { onLong(); true }
    }

    private fun fillPanel(side: LinearLayout) {
        side.addView(TextView(this).apply {
            text = "대화 목록"; textSize = 20f; setTextColor(BLUE); typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(20), dp(8), dp(20), dp(8))
        })
        side.addView(panelRow("+ 새 대화", onClick = { onNewRoom() }))
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), 0, dp(8), 0) }
        store.sortedRooms().forEach { r ->
            val sub = Store.fmt(r.updated) + " · " + r.messages.size + "개"
            list.addView(panelRow(r.title, sub, r.id == store.currentId, { openRoom(r) }, { roomMenu(r) }),
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        side.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        side.addView(View(this).apply { setBackgroundColor(Color.parseColor("#E6E8EB")) },
            LinearLayout.LayoutParams(MATCH_PARENT, dp(1)))
        side.addView(panelRow("기억 관리", "나오가 모든 대화에서 아는 것 · ${store.memory.size}개", onClick = { memoryManager() }))
        side.addView(panelRow("스킬 관리", "정해 둔 방식대로 일하기 · ${store.skills.size}개", onClick = { skillManager() }))
        side.addView(panelRow("모든 대화 파일로 저장", onClick = { saveFile("나오-전체대화.md", REQ_SAVE_ALL) }))
        side.addView(TextView(this).apply {
            text = "대화를 길게 누르면 이름 바꾸기, 내보내기, 지우기"; textSize = 11f; setTextColor(SUB)
            setPadding(dp(20), dp(6), dp(20), 0)
        })
    }
}
