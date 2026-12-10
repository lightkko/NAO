package com.light.nao

import android.app.Activity
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.Toast
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import java.io.File

class MainActivity : Activity() {

    companion object {
        const val MODEL_FILE = "gemma-4-E4B-it.litertlm"
        const val MODEL_URL =
            "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/main/gemma-4-E4B-it.litertlm"
        const val MODEL_MIN_BYTES = 3_000_000_000L   // 받은 파일이 이보다 작으면 실패로 본다
        const val NEED_FREE_BYTES = 4_500_000_000L   // 받기 전에 필요한 여유 공간

        val BLUE = Color.parseColor("#1E90FF")
        val BG = Color.parseColor("#FFFFFF")
        val AI_BUBBLE = Color.parseColor("#F1F3F5")
        val TEXT = Color.parseColor("#16181D")
        val SUB = Color.parseColor("#8A8F98")
    }

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var root: LinearLayout
    private lateinit var status: TextView
    private lateinit var newChatBtn: TextView
    private lateinit var body: FrameLayout
    private lateinit var chatScroll: ScrollView
    private lateinit var chatList: LinearLayout
    private lateinit var inputBar: LinearLayout
    private lateinit var input: EditText
    private lateinit var sendBtn: Button

    private val prefs by lazy { getSharedPreferences("nao", Context.MODE_PRIVATE) }
    private val store by lazy { ChatStore(applicationContext) }

    /** 두뇌가 깨어나기 전에 보낸 말 (깨어나면 바로 보낸다) */
    private var pendingText: String? = null
    private var pendingAnswer: LinearLayout? = null
    private val modelFile by lazy { File(getExternalFilesDir(null), MODEL_FILE) }

    // ───────────────────────── 화면 만들기 ─────────────────────────

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        setContentView(root)
        decideStart()
    }

    private fun dp(v: Int) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
    ).toInt()

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
    }

    private fun buildUi() {
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
        }

        // 위쪽 막대: 나오 이름 + 상태 + 새 대화
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(14), dp(16), dp(14))
        }
        val titleBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val title = TextView(this).apply {
            text = "나오"
            setTextColor(BLUE)
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
        }
        status = TextView(this).apply {
            setTextColor(SUB); textSize = 12f
        }
        titleBox.addView(title); titleBox.addView(status)
        top.addView(titleBox, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        newChatBtn = TextView(this).apply {
            text = "새 대화"
            setTextColor(BLUE)
            textSize = 14f
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = GradientDrawable().apply {
                setStroke(dp(1), BLUE); cornerRadius = dp(18).toFloat()
            }
            visibility = View.GONE
            setOnClickListener { onNewChat() }
        }
        top.addView(newChatBtn)
        root.addView(top, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // 가운데: 대화 목록 또는 안내 화면
        body = FrameLayout(this)
        chatList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // 말풍선이 입력칸의 초점을 뺏지 않게 한다
            descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
            setPadding(dp(14), dp(4), dp(14), dp(12))
        }
        chatScroll = ScrollView(this).apply {
            isFillViewport = true
            isFocusable = false
            descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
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
        root.setOnApplyWindowInsetsListener { v, insets ->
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
            modelReady() -> { showChat(); loadBrain() }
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
                            loadBrain()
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

    // ───────────────────────── 두뇌 깨우기 ─────────────────────────

    private fun loadBrain() {
        status.text = "두뇌 깨우는 중… (먼저 써 둬도 돼요)"
        NaoBrain.load(applicationContext, modelFile.path, store.recentForBrain()) { ok ->
            ui.post {
                if (isFinishing || isDestroyed) return@post
                if (ok) {
                    status.text = "준비됨 · ${NaoBrain.backendName} · 인터넷 없이 동작"
                    refreshSendButton()
                    flushPending()
                } else {
                    status.text = "두뇌를 깨우지 못했어요"
                    centerPanel(
                        label("두뇌를 깨우지 못했어요", 20f, Color.parseColor("#E5484D"), true),
                        label(NaoBrain.lastError, 13f, SUB),
                        blueButton("다시 시도") { showChat(); loadBrain() },
                        blueButton("두뇌 다시 받기") {
                            prefs.edit().putBoolean("modelOk", false).apply()
                            inputBar.visibility = View.GONE
                            newChatBtn.visibility = View.GONE
                            showDownloadIntro()
                        },
                    )
                }
            }
        }
    }

    // ───────────────────────── 대화 ─────────────────────────

    private fun showChat() {
        if (NaoBrain.state == NaoBrain.State.READY) status.text = "준비됨 · ${NaoBrain.backendName} · 인터넷 없이 동작"
        body.removeAllViews()
        body.addView(chatScroll, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        inputBar.visibility = View.VISIBLE
        newChatBtn.visibility = View.VISIBLE
        if (chatList.childCount == 0) {
            // 저장된 예전 대화를 다시 보여준다
            if (store.messages.isEmpty()) addTextBubble("안녕, 나는 나오야. 뭐든 말해 줘.", false)
            else store.messages.forEach { m ->
                if (m.fromUser) addTextBubble(m.text, true) else renderAnswer(newAnswerBox(), m.text)
            }
        }
        input.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_SEND) { onSendOrStop(); true } else false
        }
        refreshSendButton()
        scrollToBottom()
    }

    private fun openKeyboard() {
        input.requestFocus()
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
            .showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun copy(text: String) {
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("나오", text))
        Toast.makeText(this, "복사했어요", Toast.LENGTH_SHORT).show()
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
        chatList.addView(box, LinearLayout.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.86).toInt(), WRAP_CONTENT
        ).apply { topMargin = dp(8); gravity = Gravity.START })
        // 글이 짧으면 상자도 줄어들게
        box.layoutParams = (box.layoutParams as LinearLayout.LayoutParams).apply { width = WRAP_CONTENT }
        return box
    }

    /** 대답 글을 ``` 기준으로 나눠서, 코드 부분은 코드 상자 + 복사 버튼으로 보여준다. */
    private fun renderAnswer(box: LinearLayout, raw: String) {
        box.removeAllViews()
        val maxW = (resources.displayMetrics.widthPixels * 0.86).toInt() - dp(28)
        val parts = raw.split("```")
        parts.forEachIndexed { i, part ->
            if (i % 2 == 0) {
                val t = part.trim('\n', ' ')
                if (t.isNotEmpty()) box.addView(bubbleText(t, false).apply { maxWidth = maxW })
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
        val hasCode = parts.size > 1
        box.layoutParams = (box.layoutParams as LinearLayout.LayoutParams).apply {
            width = if (hasCode) (resources.displayMetrics.widthPixels * 0.86).toInt() else WRAP_CONTENT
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
            setPadding(dp(12), dp(6), dp(6), dp(0))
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

    private fun refreshSendButton() {
        sendBtn.text = if (NaoBrain.busy) "멈춤" else "보내기"
        val canNew = !NaoBrain.busy && NaoBrain.state == NaoBrain.State.READY
        newChatBtn.isEnabled = canNew
        newChatBtn.alpha = if (canNew) 1f else 0.4f
    }

    private fun onSendOrStop() {
        if (NaoBrain.busy) { NaoBrain.stop(); return }
        val text = input.text.toString().trim()
        if (text.isEmpty()) return
        if (pendingText != null) return  // 이미 기다리는 말이 있음
        input.setText("")
        addTextBubble(text, true)
        store.add(ChatStore.Msg(true, text))
        val box = newAnswerBox()
        if (NaoBrain.state != NaoBrain.State.READY) {
            // 두뇌가 아직 깨는 중이면 기다렸다가 보낸다
            pendingText = text
            pendingAnswer = box
            renderAnswer(box, "두뇌가 깨는 중이라 잠깐만 기다려 줘…")
            if (NaoBrain.state == NaoBrain.State.ERROR || NaoBrain.state == NaoBrain.State.EMPTY) loadBrain()
            return
        }
        ask(text, box)
    }

    private fun flushPending() {
        val t = pendingText ?: return
        val box = pendingAnswer ?: return
        pendingText = null; pendingAnswer = null
        ask(t, box)
    }

    private fun ask(text: String, box: LinearLayout) {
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
                        store.add(ChatStore.Msg(false, shown))
                    }
                    scrollToBottom()
                    refreshSendButton()
                }
            },
            whenError = { msg ->
                val shown = TextFilter.clean(raw.toString()).trim()
                ui.post {
                    if (shown.isEmpty()) {
                        renderAnswer(box, "(문제가 생겨서 대화를 다시 정리할게. 한 번 더 말해 줘)\n$msg")
                        // 대화가 너무 길어진 경우 등: 최근 대화만 들고 다시 연다
                        NaoBrain.rebuild(store.recentForBrain(8)) { ui.post { refreshSendButton() } }
                    } else {
                        renderAnswer(box, shown)
                        store.add(ChatStore.Msg(false, shown))
                    }
                    refreshSendButton()
                }
            },
        )
        refreshSendButton()
    }

    private fun onNewChat() {
        if (NaoBrain.busy || NaoBrain.state != NaoBrain.State.READY) return
        newChatBtn.isEnabled = false
        store.clear()
        NaoBrain.newChat {
            ui.post {
                chatList.removeAllViews()
                addTextBubble("새 대화를 시작할게. 뭐든 말해 줘.", false)
                refreshSendButton()
            }
        }
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(input.windowToken, 0)
    }
}
