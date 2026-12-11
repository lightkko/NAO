package com.light.nao

import android.app.Activity
import android.app.Dialog
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import java.io.File

/**
 * 나오의 화면.
 * 디자인: 애플(깔끔한 글꼴, 아래에서 올라오는 시트, 부드러운 움직임)
 *       + 클로드(나오의 답은 말풍선 없이 글로, 떠 있는 입력창, 첫 화면 인사)
 *       + 피클(둥근 추천 버튼, 가볍고 친근한 느낌)
 * 0.1.12부터: 클로드 앱 느낌 (크림색 바탕, 도저블루 포인트, 답은 바탕체, 입력 카드 안 두뇌 고르기).
 */
class MainActivity : Activity() {

    companion object {
        const val MODEL_FILE = "gemma-4-E4B-it.litertlm"
        const val MODEL_URL =
            "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/main/gemma-4-E4B-it.litertlm"
        const val MODEL_MIN_BYTES = 3_000_000_000L   // 받은 파일이 이보다 작으면 실패로 본다
        const val NEED_FREE_BYTES = 4_500_000_000L   // 받기 전에 필요한 여유 공간
        const val REQ_SAVE_ROOM = 11
        const val REQ_SAVE_ALL = 12
        const val REQ_PICK_IMAGE = 13
        const val REQ_VOICE = 14
        const val REQ_PICK_FILE = 15
        const val REQ_CAMERA = 16
        const val REQ_PERM_WAIT = 41
        const val ACTION_VOICE = "com.light.nao.VOICE"
        const val ACTION_NEW = "com.light.nao.NEW"
        const val ACTION_TODO = "com.light.nao.TODO"
        const val ACTION_BRIEF = "com.light.nao.BRIEF"
        const val ACTION_TYPE = "com.light.nao.TYPE"

        // 클로드 앱 느낌: 따뜻한 크림색 바탕 + 도저블루 포인트
        val BLUE = Color.parseColor("#1E90FF")
        val BLUE_SOFT = Color.parseColor("#EAF4FF")
        val BG = Color.parseColor("#FFFFFF")          // 흰 바탕 (0.4.0)
        val CARD = Color.parseColor("#FFFFFF")        // 카드
        val SURFACE = Color.parseColor("#F1F3F5")     // 나오 말풍선, 버튼 (연한 회색)
        val LINE = Color.parseColor("#E6E8EB")
        val TEXT = Color.parseColor("#14171A")
        val SUB = Color.parseColor("#8B9199")
        val DISABLED = Color.parseColor("#D3D8DE")
        val RED = Color.parseColor("#FF3B30")
        val GREEN = Color.parseColor("#34C759")
        val ORANGE = Color.parseColor("#FF9F0A")
        val CODE_BG = Color.parseColor("#FFFFFF")
        val CODE_HEAD = Color.parseColor("#F7F8FA")
        val CODE_TEXT = Color.parseColor("#14171A")
    }

    // ───────── 글꼴 (프리텐다드) ─────────
    private val fRegular by lazy { font("Pretendard-Regular.otf") }
    private val fSemi by lazy { font("Pretendard-SemiBold.otf") }
    private val fBold by lazy { font("Pretendard-Bold.otf") }
    private fun font(name: String): Typeface =
        try { Typeface.createFromAsset(assets, "fonts/$name") } catch (_: Throwable) { Typeface.DEFAULT }

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var frame: FrameLayout
    private lateinit var root: LinearLayout
    private lateinit var topBar: LinearLayout
    private lateinit var roomTitle: TextView
    private lateinit var statusDot: View
    private lateinit var status: TextView
    private lateinit var brainChip: LinearLayout
    private lateinit var newChatBtn: ImageView
    private lateinit var body: FrameLayout
    private lateinit var chatScroll: ScrollView
    private lateinit var chatList: LinearLayout
    private lateinit var composer: LinearLayout
    private lateinit var input: EditText
    private lateinit var sendBtn: FrameLayout
    private lateinit var sendIcon: ImageView
    private var panel: FrameLayout? = null
    private var backCallback: OnBackInvokedCallback? = null

    private val prefs by lazy { getSharedPreferences("nao", Context.MODE_PRIVATE) }
    private val store by lazy { Store(applicationContext) }
    private val modelFile by lazy { File(getExternalFilesDir(null), MODEL_FILE) }

    /** 두뇌가 깨어나기 전에 보낸 말 (깨어나면 바로 실행한다) */
    private var pendingRun: (() -> Unit)? = null

    /** 웹 검색 켬/끔, 첨부한 사진 */
    private var pickedImage: String? = null
    /** 첨부한 문서 (PDF·워드·엑셀·한글·텍스트) */
    private var pickedFile: Files.Doc? = null
    private lateinit var fileChip: LinearLayout
    private lateinit var fileChipText: TextView
    private lateinit var micIcon: ImageView
    private lateinit var jumpBtn: FrameLayout
    private lateinit var quoteBar: LinearLayout
    private lateinit var quoteText: TextView
    private var quoted: String? = null

    /** 나오의 어떤 답에 이어서 물을지 (메신저 '답장') */
    private fun setQuote(raw: String?) {
        quoted = raw
        if (raw == null) { quoteBar.visibility = View.GONE; return }
        quoteText.text = "나오에게 답장: " + raw.replace(Regex("[#*`|>]"), "").replace(Regex("\\s+"), " ").trim().take(120)
        quoteBar.visibility = View.VISIBLE
        openKeyboard()
    }
    private var stickBottom = true
    @Volatile private var touchingChat = false
    /** 음성 대화: 답을 읽어 주고 다시 듣기를 되풀이 */
    private var voiceMode = false
    private lateinit var attachRow: FrameLayout
    private lateinit var attachThumb: ImageView
    /** 앱 안 브라우저 (나오가 직접 조작) */
    private var webView: android.webkit.WebView? = null
    private lateinit var browserPanel: LinearLayout
    private lateinit var browserTitle: TextView
    @Volatile private var agentRunning = false
    @Volatile private var agentStop = false
    @Volatile private var pageLoading = false

    // ═════════════════════════ 작은 도구들 ═════════════════════════

    private fun dp(v: Int) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
    ).toInt()

    private fun rounded(color: Int, radius: Int, stroke: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
        if (stroke != 0) setStroke(dp(1), stroke)
    }

    private fun text(
        s: CharSequence, size: Float = 16f, color: Int = TEXT,
        face: Typeface = fRegular, line: Float = 1.0f,
    ) = TextView(this).apply {
        this.text = s; textSize = size; setTextColor(color); typeface = face
        includeFontPadding = false
        if (line != 1.0f) setLineSpacing(0f, line)
    }

    private fun icon(res: Int, color: Int, size: Int = 24): ImageView = ImageView(this).apply {
        setImageDrawable(getDrawable(res)!!.mutate().apply { setTint(color) })
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
    }

    /** 눌렀을 때 살짝 작아졌다 돌아오는 느낌 (애플 버튼 느낌) */
    private fun View.pressable(onClick: () -> Unit) {
        isClickable = true
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.96f).scaleY(0.96f).alpha(0.75f).setDuration(90).start()
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL ->
                    v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(140).start()
            }
            false
        }
        setOnClickListener { onClick() }
    }

    private fun iconButton(res: Int, color: Int = TEXT, onClick: () -> Unit) = ImageView(this).apply {
        setImageDrawable(getDrawable(res)!!.mutate().apply { setTint(color) })
        setPadding(dp(10), dp(10), dp(10), dp(10))
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        pressable(onClick)
    }

    private fun pill(label: String, primary: Boolean, onClick: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 16f
        typeface = fSemi
        gravity = Gravity.CENTER
        includeFontPadding = false
        setTextColor(if (primary) Color.WHITE else TEXT)
        background = rounded(if (primary) BLUE else SURFACE, 16)
        setPadding(dp(18), dp(15), dp(18), dp(15))
        pressable(onClick)
    }

    /** 나오 캐릭터 (0.4.2): 파란 얼굴에 흰 눈 두 개 + 오른쪽 위 반짝이(AI 표시).
     *  alive면 가끔 눈을 깜빡인다. 눈 묶음은 tag "eyes" (생각 중에 두리번거리게) */
    private fun logo(size: Int, alive: Boolean = false): FrameLayout = FrameLayout(this).apply {
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.parseColor("#4FB0FF"), BLUE)).apply { shape = GradientDrawable.OVAL }
        val ew = maxOf(2, (size * 0.12f).toInt()); val eh = maxOf(3, (size * 0.215f).toInt()); val gap = maxOf(2, (size * 0.11f).toInt())
        val eyes = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL; tag = "eyes" }
        repeat(2) { i ->
            eyes.addView(View(this@MainActivity).apply {
                background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = ew / 2f }
            }, LinearLayout.LayoutParams(ew, eh).apply { if (i == 1) leftMargin = gap })
        }
        addView(eyes, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER).apply { topMargin = (size * 0.02f).toInt() })
        if (size >= dp(24)) addView(ImageView(this@MainActivity).apply { setImageDrawable(getDrawable(R.drawable.nao_sparkle)) },
            FrameLayout.LayoutParams((size * 0.2f).toInt(), (size * 0.2f).toInt(), Gravity.TOP or Gravity.START).apply {
                leftMargin = (size * 0.64f).toInt(); topMargin = (size * 0.19f).toInt()
            })
        layoutParams = LinearLayout.LayoutParams(size, size)
        if (alive) {
            val blink = object : Runnable {
                override fun run() {
                    if (!eyes.isAttachedToWindow) { eyes.postDelayed(this, 4000); return }
                    eyes.pivotY = eh / 2f
                    eyes.animate().scaleY(0.12f).setDuration(70).withEndAction { eyes.animate().scaleY(1f).setDuration(110).start() }.start()
                    eyes.postDelayed(this, 2600L + (Math.random() * 3800).toLong())
                }
            }
            eyes.postDelayed(blink, 1800)
        }
    }

    private var headerEyes: View? = null
    private var looking = false

    /** 생각 중: 위 막대의 나오가 눈을 좌우로 굴린다 */
    private fun lookAround(on: Boolean) {
        val e = headerEyes ?: return
        if (on == looking) return
        looking = on
        if (!on) { e.animate().translationX(0f).setDuration(200).start(); return }
        val step = dp(3).toFloat()
        val r = object : Runnable {
            var dir = 1
            override fun run() {
                if (!looking) return
                e.animate().translationX(step * dir).setDuration(420).start()
                dir = -dir
                e.postDelayed(this, 900)
            }
        }
        e.post(r)
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    private fun copy(t: String) {
        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("나오", t))
        toast("복사했어요")
    }

    private fun openKeyboard() {
        input.requestFocus()
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun hideKeyboard() {
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(input.windowToken, 0)
    }

    // ═════════════════════════ 화면 만들기 ═════════════════════════

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installCrashCatcher()
        // 지난번에 앱이 꺼졌으면 그 이유부터 보여준다
        val crash = File(filesDir, "crash.txt")
        if (crash.exists()) { showCrashReport(crash.readText()); return }
        try {
            buildUi()
            setContentView(frame)
            applyBarStyle()
            decideStart()
        } catch (t: Throwable) {
            showCrashReport(android.util.Log.getStackTraceString(t))
        }
    }

    /** 상태바 글자를 어둡게. 화면을 붙인 뒤(setContentView 다음)에 불러야 한다 (0.1.7 꺼짐 원인) */
    private fun applyBarStyle() {
        if (Build.VERSION.SDK_INT < 30) return
        try {
            window.decorView.windowInsetsController?.setSystemBarsAppearance(
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
            )
        } catch (_: Throwable) {}
    }

    /** 앱이 갑자기 꺼질 때 이유를 파일로 남긴다 (다음에 켤 때 보여주기 위해) */
    private fun installCrashCatcher() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { th, e ->
            try {
                File(filesDir, "crash.txt").writeText(
                    "나오 ${packageManager.getPackageInfo(packageName, 0).versionName} · ${Build.MODEL} · Android ${Build.VERSION.RELEASE}\n" +
                    "스레드: ${th.name}\n\n" + android.util.Log.getStackTraceString(e)
                )
            } catch (_: Throwable) {}
            prev?.uncaughtException(th, e)
        }
    }

    /** 오류 내용을 보여주는 단순한 화면 (꾸밈 없이, 최대한 안 꺼지게) */
    private fun showCrashReport(report: String) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 120, 40, 60)
            setBackgroundColor(Color.WHITE)
        }
        box.addView(TextView(this).apply { text = "나오가 지난번에 꺼졌어요"; textSize = 22f; setTextColor(Color.BLACK) })
        box.addView(TextView(this).apply {
            text = "아래 내용을 복사해서 Claude에게 보내 주면 고칠 수 있어요."; textSize = 15f; setTextColor(Color.DKGRAY)
            setPadding(0, 20, 0, 20)
        })
        box.addView(android.widget.Button(this).apply {
            text = "오류 내용 복사"
            setOnClickListener {
                (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("나오 오류", report))
                Toast.makeText(this@MainActivity, "복사했어요", Toast.LENGTH_SHORT).show()
            }
        })
        box.addView(android.widget.Button(this).apply {
            text = "지우고 다시 켜기"
            setOnClickListener { File(filesDir, "crash.txt").delete(); recreate() }
        })
        box.addView(TextView(this).apply {
            text = report; textSize = 11f; setTextColor(Color.DKGRAY); typeface = Typeface.MONOSPACE
            setPadding(0, 30, 0, 0); setTextIsSelectable(true)
        })
        setContentView(ScrollView(this).apply { addView(box) })
    }

    private fun buildUi() {
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT

        frame = FrameLayout(this).apply { setBackgroundColor(BG) }
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        frame.addView(root, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        // ── 위쪽 막대 (메신저 느낌): [목록] (프로필) 나오 / 상태  [새 대화] ──
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(6), dp(6), dp(8))
            background = GradientDrawable().apply { setColor(BG) }
        }
        topBar.addView(iconButton(R.drawable.ic_menu) { openPanel() })
        val center = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            pressable { roomMenu() }
        }
        center.addView(FrameLayout(this).apply {
            val face = logo(dp(38), alive = true)
            headerEyes = face.findViewWithTag("eyes")
            addView(face, FrameLayout.LayoutParams(dp(38), dp(38)))
            // 온라인 점 (프로필 오른쪽 아래)
            statusDot = View(this@MainActivity).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(ORANGE); setStroke(dp(2), BG) }
            }
            addView(statusDot, FrameLayout.LayoutParams(dp(12), dp(12), Gravity.END or Gravity.BOTTOM))
        }, LinearLayout.LayoutParams(dp(38), dp(38)))
        val names = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        roomTitle = text("나오", 16f, TEXT, fBold).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        names.addView(roomTitle)
        brainChip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), dp(8), dp(2))
            pressable { brainPicker() }
        }
        status = text("", 12.5f, SUB, fRegular).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        brainChip.addView(status)
        names.addView(brainChip)
        center.addView(names, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = dp(10) })
        topBar.addView(center, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        newChatBtn = iconButton(R.drawable.ic_new_chat) { onNewRoom() }
        topBar.addView(newChatBtn)
        topBar.visibility = View.INVISIBLE
        root.addView(topBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        root.addView(View(this).apply { setBackgroundColor(LINE) }, LinearLayout.LayoutParams(MATCH_PARENT, 1))

        // ── 가운데: 대화 ──
        body = FrameLayout(this)
        chatList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(6), dp(12), dp(18))
            // 말풍선이 입력칸의 초점을 뺏지 않게 한다
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
        chatScroll = ScrollView(this).apply {
            isFillViewport = true
            isFocusable = false
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            addView(chatList, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        body.addView(chatScroll, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        // 사용자가 위로 올려 보는 중이면 자동으로 내리지 않는다 (0.4.0)
        chatScroll.setOnScrollChangeListener { _, _, _, _, _ ->
            val gap = chatList.height - (chatScroll.scrollY + chatScroll.height)
            stickBottom = gap < dp(60)
            if (stickBottom) jumpBtn.visibility = View.GONE
        }
        chatScroll.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_MOVE -> touchingChat = true
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> touchingChat = false
            }
            false
        }
        jumpBtn = FrameLayout(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(CARD); setStroke(dp(1), LINE) }
            elevation = dp(4).toFloat()
            addView(ImageView(this@MainActivity).apply {
                setImageDrawable(getDrawable(R.drawable.ic_chevron_down)!!.mutate().apply { setTint(TEXT) })
            }, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
            visibility = View.GONE
            pressable { scrollToBottom(force = true) }
        }
        root.addView(body, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        buildBrowserPanel()

        // ── 아래: 메신저 입력줄 (0.4.0): [+] (글 칸 · 마이크) [보내기] ──
        composer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
            setPadding(dp(8), dp(6), dp(8), dp(8))
            visibility = View.GONE
        }
        // 첨부한 사진 미리보기 (작은 사진 + 빼기 버튼)
        attachRow = FrameLayout(this).apply { visibility = View.GONE; setPadding(dp(48), dp(4), 0, dp(6)) }
        attachThumb = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(SURFACE, 12); clipToOutline = true
        }
        attachRow.addView(attachThumb, FrameLayout.LayoutParams(dp(64), dp(64)))
        attachRow.addView(FrameLayout(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(TEXT) }
            addView(ImageView(this@MainActivity).apply {
                setImageDrawable(getDrawable(R.drawable.ic_close)!!.mutate().apply { setTint(Color.WHITE) })
            }, FrameLayout.LayoutParams(dp(12), dp(12), Gravity.CENTER))
            pressable { setImage(null) }
        }, FrameLayout.LayoutParams(dp(22), dp(22)).apply { leftMargin = dp(52); topMargin = -dp(4) })
        fileChip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = rounded(SURFACE, 12)
            setPadding(dp(10), dp(8), dp(8), dp(8))
            visibility = View.GONE
            addView(icon(R.drawable.ic_file, BLUE, 18))
        }
        fileChipText = text("", 13f, TEXT, fSemi).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE; maxWidth = dp(220) }
        fileChip.addView(fileChipText, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = dp(6); rightMargin = dp(6) })
        fileChip.addView(icon(R.drawable.ic_close, SUB, 14).apply { (layoutParams as LinearLayout.LayoutParams).leftMargin = dp(2) })
        fileChip.setOnClickListener { setFile(null) }
        attachRow.addView(fileChip, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        composer.addView(attachRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        // 답장(인용) 막대: '이 답에 이어서 묻기'를 누르면 보임
        quoteBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = rounded(BLUE_SOFT, 12)
            setPadding(dp(12), dp(8), dp(6), dp(8))
            visibility = View.GONE
        }
        quoteText = text("", 13f, TEXT, fRegular, 1.3f).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        quoteBar.addView(View(this).apply { setBackgroundColor(BLUE) }, LinearLayout.LayoutParams(dp(3), MATCH_PARENT).apply { rightMargin = dp(8) })
        quoteBar.addView(quoteText, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        quoteBar.addView(icon(R.drawable.ic_close, SUB, 16).apply { setPadding(dp(6), dp(6), dp(6), dp(6)); setOnClickListener { setQuote(null) } },
            LinearLayout.LayoutParams(dp(30), dp(30)))
        composer.addView(quoteBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { leftMargin = dp(46); rightMargin = dp(46); bottomMargin = dp(6) })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
        composer.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        // [+]
        row.addView(FrameLayout(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(SURFACE) }
            addView(ImageView(this@MainActivity).apply {
                setImageDrawable(getDrawable(R.drawable.ic_plus)!!.mutate().apply { setTint(TEXT) })
            }, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
            contentDescription = "사진·파일 넣기"
            pressable { attachMenu() }
        }, LinearLayout.LayoutParams(dp(40), dp(40)).apply { bottomMargin = dp(2) })
        // 글 칸 (둥근 알약 모양) + 마이크
        val pillBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM
            background = rounded(SURFACE, 22)
            setPadding(dp(4), 0, dp(4), 0)
        }
        input = EditText(this).apply {
            hint = "나오에게 메시지 보내기"
            setHintTextColor(SUB)
            setTextColor(TEXT)
            typeface = fRegular
            textSize = 16f
            background = null
            setPadding(dp(12), dp(11), dp(6), dp(11))
            maxLines = 6
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_SEND
            isFocusable = true
            isFocusableInTouchMode = true
            if (Build.VERSION.SDK_INT >= 29) textCursorDrawable = rounded(BLUE, 1).apply { setSize(dp(2), dp(20)) }
            // 한 번만 눌러도 바로 키보드가 뜨게 한다
            setOnClickListener { openKeyboard() }
            setOnFocusChangeListener { _, has -> if (has) openKeyboard() }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { refreshButtons() }
            })
            setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_SEND) { onSendOrStop(); true } else false
            }
        }
        pillBox.addView(input, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        pillBox.addView(FrameLayout(this).apply {
            micIcon = ImageView(this@MainActivity).apply {
                setImageDrawable(getDrawable(R.drawable.ic_mic)!!.mutate().apply { setTint(SUB) })
            }
            addView(micIcon, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
            contentDescription = "말로 하기 (길게 누르면 음성 대화)"
            pressable { startVoice() }
            setOnLongClickListener { toggleVoiceMode(); true }
        }, LinearLayout.LayoutParams(dp(38), dp(42)))
        row.addView(pillBox, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = dp(6); rightMargin = dp(6) })
        sendBtn = FrameLayout(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(DISABLED) }
            pressable { onSendOrStop() }
        }
        sendIcon = ImageView(this).apply { setImageDrawable(getDrawable(R.drawable.ic_arrow_up)!!.mutate().apply { setTint(Color.WHITE) }) }
        sendBtn.addView(sendIcon, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
        row.addView(sendBtn, LinearLayout.LayoutParams(dp(40), dp(40)).apply { bottomMargin = dp(2) })
        root.addView(composer, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // 상태바, 내비게이션바, 키보드 높이만큼 여백을 준다
        frame.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            val ime = insets.getInsets(WindowInsets.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            if (ime.bottom > 0) scrollToBottom()  // 아래에 붙어 있을 때만 내려감
            WindowInsets.CONSUMED
        }
    }

    // ═════════════════════════ 시작 순서 ═════════════════════════

    private fun decideStart() {
        when {
            NaoBrain.state == NaoBrain.State.READY -> showChat()
            modelReady() && prefs.getBoolean("brainLoading", false) && brainReallyCrashed() -> brainCrashedNotice()
            modelReady() -> { showChat(); startBrain() }
            prefs.getLong("downloadId", -1L) != -1L -> watchDownload()
            else -> showDownloadIntro()
        }
    }

    /**
     * 지난번 두뇌를 깨우던 중에 앱이 꺼진 게 '진짜 GPU 문제'인지 본다.
     * 앱을 나가 있는 동안 폰이 메모리를 비우려고 앱을 끈 것(흔함)은 문제가 아니라서 그냥 다시 깨운다.
     */
    private fun brainReallyCrashed(): Boolean {
        val wasFront = prefs.getBoolean("inFront", true)
        val reason = try {
            getSystemService(android.app.ActivityManager::class.java)
                .getHistoricalProcessExitReasons(packageName, 0, 1).firstOrNull()?.reason
        } catch (_: Throwable) { null }
        val crashReasons = setOf(android.app.ApplicationExitInfo.REASON_CRASH_NATIVE, android.app.ApplicationExitInfo.REASON_CRASH,
            android.app.ApplicationExitInfo.REASON_ANR, android.app.ApplicationExitInfo.REASON_INITIALIZATION_FAILURE)
        val crashed = if (reason == null) wasFront else reason in crashReasons && wasFront
        if (!crashed) prefs.edit().putBoolean("brainLoading", false).apply()
        return crashed
    }

    override fun onResume() {
        super.onResume()
        prefs.edit().putBoolean("inFront", true).apply()
        // 알림의 '끄기'로 두뇌를 내려놨다가 돌아온 경우: 다시 깨운다
        if (::topBar.isInitialized && topBar.visibility == View.VISIBLE && modelReady() &&
            (NaoBrain.state == NaoBrain.State.EMPTY)) startBrain()
        if (::topBar.isInitialized) updateStatus()
        if (::topBar.isInitialized) try { importTaskResults() } catch (_: Throwable) {}
    }

    override fun onPause() {
        prefs.edit().putBoolean("inFront", false).commit()
        android.webkit.CookieManager.getInstance().flush()
        super.onPause()
    }

    private fun modelReady() =
        prefs.getBoolean("modelOk", false) && modelFile.exists() && modelFile.length() > MODEL_MIN_BYTES

    /** 화면 가운데 안내 (두뇌 받기 등) */
    private fun centerPanel(vararg views: View) {
        body.removeAllViews()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(32), 0, dp(32), dp(40))
        }
        val wrap = LinearLayout(this).apply { gravity = Gravity.CENTER; addView(box, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }
        views.forEach { v ->
            val lp = if (v.layoutParams is LinearLayout.LayoutParams && v is FrameLayout && v.background is GradientDrawable && (v.layoutParams as LinearLayout.LayoutParams).width > 0)
                LinearLayout.LayoutParams((v.layoutParams as LinearLayout.LayoutParams).width, (v.layoutParams as LinearLayout.LayoutParams).height)
            else LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
            lp.topMargin = dp(12)
            box.addView(v, lp)
        }
        body.addView(wrap, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    private fun centered(t: TextView) = t.apply { gravity = Gravity.CENTER }

    // ═════════════════════════ 두뇌 받기 ═════════════════════════

    private fun showDownloadIntro(extra: String = "") {
        topBar.visibility = View.INVISIBLE
        composer.visibility = View.GONE
        val free = StatFs(getExternalFilesDir(null)!!.path).availableBytes
        val freeGb = "%.1f".format(free / 1_000_000_000.0)
        centerPanel(
            logo(dp(72)),
            centered(text("나오의 두뇌 받기", 24f, TEXT, fBold)),
            centered(text("처음 한 번만 Gemma 4 E4B 모델(약 3.7GB)을 받아요.\n와이파이에서 받는 걸 추천해요.\n받은 뒤에는 인터넷 없이도 대화할 수 있어요.", 15f, SUB, line = 1.45f)),
            centered(text("남은 저장공간 ${freeGb}GB", 13f, SUB)),
            centered(text(extra, 14f, RED)),
            pill("두뇌 받기 시작", true) { startDownload() },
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
        topBar.visibility = View.INVISIBLE
        composer.visibility = View.GONE
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progressTintList = ColorStateList.valueOf(BLUE)
            progressBackgroundTintList = ColorStateList.valueOf(LINE)
        }
        val pct = centered(text("준비 중…", 15f, SUB))
        centerPanel(
            logo(dp(72)),
            centered(text("두뇌 받는 중", 24f, TEXT, fBold)),
            bar, pct,
            centered(text("앱을 닫아도 계속 받아져요.", 13f, SUB)),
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
                            pct.text = "%.2f / %.2f GB  ·  %d%%".format(done / 1e9, total / 1e9, done * 100 / total)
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

    // ═════════════════════════ 두뇌 ═════════════════════════

    /** 지금 방에 맞는 설정서 (기본 + 기억 + 이 방에서 켠 스킬) */
    private fun promptFor(room: Store.Room): String =
        NaoBrain.buildPrompt(store.memoryText(), store.skills, prefs.getString("style", "") ?: "")

    private fun keyFor(room: Store.Room, prompt: String) = room.id + "|" + prompt.hashCode()

    /** 지난번에 두뇌를 깨우다가 앱이 통째로 꺼진 경우 (자바 오류가 아니라 두뇌 엔진이 꺼진 것) */
    private fun brainCrashedNotice() {
        topBar.visibility = View.INVISIBLE
        composer.visibility = View.GONE
        centerPanel(
            logo(dp(64)),
            centered(text("지난번에 두뇌를 깨우다가 꺼졌어요", 20f, TEXT, fBold)),
            centered(text("폰의 그래픽 칩(GPU)으로 깨우다 문제가 난 것 같아요.\n느리지만 더 안전한 CPU로 깨워 볼 수 있어요.", 14f, SUB, line = 1.45f)),
            pill("CPU로 깨우기", true) {
                prefs.edit().putBoolean("cpuOnly", true).putBoolean("brainLoading", false).commit()
                showChat(); startBrain()
            },
            pill("GPU로 다시 시도", false) {
                prefs.edit().putBoolean("cpuOnly", false).putBoolean("brainLoading", false).commit()
                showChat(); startBrain()
            },
        )
    }

    /** 앱을 나가도 두뇌가 꺼지지 않게 알림 서비스를 켠다 */
    private fun keepAwake() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
            && !prefs.getBoolean("askedNoti", false)) {
            prefs.edit().putBoolean("askedNoti", true).apply()
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 21)
        }
        if (!prefs.getBoolean("keepAwake", true)) return
        try { startForegroundService(Intent(this, NaoService::class.java)) } catch (_: Throwable) {}
    }

    private fun startBrain() {
        keepAwake()
        // 깨우는 중에 앱이 통째로 꺼지면 다음 실행 때 알 수 있게 표시해 둔다
        prefs.edit().putBoolean("brainLoading", true).commit()
        updateStatus()
        val room = store.current
        val prompt = promptFor(room)
        // 기다리는 말이 있으면 그 말은 빼고 들려준다 (깨어난 뒤 따로 보냄)
        val history = if (pendingRun != null) room.messages.dropLast(1) else room.messages.toList()
        NaoBrain.load(applicationContext, modelFile.path, prompt, history, keyFor(room, prompt),
            cpuOnly = prefs.getBoolean("cpuOnly", false), fast = prefs.getBoolean("fastMtp", false)) { ok ->
            prefs.edit().putBoolean("brainLoading", false).commit()
            ui.post {
                if (isFinishing || isDestroyed) return@post
                if (ok) {
                    updateStatus()
                    refreshButtons()
                    flushPending()
                } else {
                    updateStatus()
                    composer.visibility = View.GONE
                    centerPanel(
                        logo(dp(64)),
                        centered(text("두뇌를 깨우지 못했어요", 20f, TEXT, fBold)),
                        centered(text(NaoBrain.lastError, 13f, SUB)),
                        pill("다시 시도", true) { showChat(); startBrain() },
                        pill("두뇌 다시 받기", false) {
                            prefs.edit().putBoolean("modelOk", false).apply()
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
        status.text = "준비 중"
        NaoBrain.reset(prompt, history, k) { ui.post { updateStatus(); then() } }
    }

    private fun updateStatus() {
        roomTitle.text = "나오"
        val (color, label) = when (NaoBrain.state) {
            NaoBrain.State.READY -> GREEN to "E4B · ${NaoBrain.backendName}" + (if (NaoBrain.fastMode) " · 빠른 답" else "")
            NaoBrain.State.LOADING -> ORANGE to "깨우는 중"
            NaoBrain.State.ERROR -> RED to "두뇌 오류"
            else -> ORANGE to "준비 중"
        }
        (statusDot.background as GradientDrawable).setColor(color)
        statusDot.visibility = View.VISIBLE
        val busyNow = NaoBrain.busy || agentRunning
        status.text = when {
            agentRunning -> "웹에서 일하는 중…"
            busyNow && NaoBrain.state == NaoBrain.State.READY -> "입력 중…"
            NaoBrain.state == NaoBrain.State.READY -> "온라인 · $label"
            else -> label
        }
        status.setTextColor(if (busyNow) BLUE else SUB)
        lookAround(busyNow)
    }

    // ═════════════════════════ 두뇌 고르기 (클로드의 모델 고르기 자리) ═════════════════════════

    private fun brainPicker() {
        val cpuNow = prefs.getBoolean("cpuOnly", false)
        sheet("두뇌") { box, d ->
            box.addView(text("Gemma 4 E4B · 폰 안에서 돌아가요", 14f, SUB))
            fun row(title: String, desc: String, selected: Boolean, enabled: Boolean, onPick: () -> Unit) {
                val r = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(4), dp(14), dp(4), dp(14))
                    alpha = if (enabled) 1f else 0.4f
                    if (enabled) pressable { d.dismiss(); onPick() }
                }
                val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                col.addView(text(title, 16f, TEXT, fSemi))
                col.addView(text(desc, 13f, SUB, line = 1.35f), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(3) })
                r.addView(col, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                if (selected) r.addView(icon(R.drawable.ic_check, BLUE, 20))
                box.addView(r)
            }
            row("GPU", "빠름 · 폰의 그래픽 칩으로 돌려요. 보통은 이걸 써요", !cpuNow, true) { switchBrain(false) }
            row("CPU", "안정 · 느리지만 GPU에서 꺼지거나 이상할 때 써요", cpuNow, true) { switchBrain(true) }
            // 다른 기기(컴퓨터 등)는 실제로 연결됐을 때만 여기에 생긴다 (지금은 연결 기능이 없어서 목록이 비어 있음)
            connectedBrains().forEach { dev -> row(dev.first, dev.second, false, true) { toast("${dev.first} 연결은 아직 준비 중이에요") } }
            if (!cpuNow && NaoBrain.state == NaoBrain.State.READY && NaoBrain.backendName == "CPU")
                box.addView(text("GPU로 깨우지 못해서 지금은 CPU로 돌고 있어요.", 13f, ORANGE),
                    LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })
            if (NaoBrain.vision.not() && NaoBrain.state == NaoBrain.State.READY)
                box.addView(text("지금 설정에서는 사진 보기가 꺼져 있어요.", 13f, SUB),
                    LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) })
        }
    }

    /** 연결된 다른 기기 목록 (이름, 설명). 기기 연결 기능을 만들면 여기서 채운다. */
    private fun connectedBrains(): List<Pair<String, String>> = emptyList()

    /** GPU ↔ CPU 바꾸기: 두뇌를 내려놓고 새로 깨운다 (대화 기록은 그대로) */
    private fun switchBrain(cpu: Boolean) {
        if (prefs.getBoolean("cpuOnly", false) == cpu && NaoBrain.state == NaoBrain.State.READY) return
        if (NaoBrain.busy || agentRunning || NaoBrain.state == NaoBrain.State.LOADING) {
            toast("지금 하는 일이 끝난 뒤에 바꿀 수 있어요"); return
        }
        prefs.edit().putBoolean("cpuOnly", cpu).apply()
        status.text = "바꾸는 중"
        NaoBrain.unload { ui.post { startBrain() } }
    }

    // ═════════════════════════ 대화 화면 ═════════════════════════

    private fun showChat() {
        body.removeAllViews()
        body.addView(chatScroll, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        (jumpBtn.parent as? ViewGroup)?.removeView(jumpBtn)
        body.addView(jumpBtn, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(12) })
        topBar.visibility = View.VISIBLE
        composer.visibility = View.VISIBLE
        renderRoom()
        updateStatus()
        refreshButtons()
        handleIncoming(intent)
    }

    /** 지금 방의 대화를 화면에 다시 그린다. */
    private fun renderRoom() {
        chatList.removeAllViews()
        lastDayShown = null
        val room = store.current
        if (room.messages.isEmpty()) showWelcome()
        else room.messages.forEach { m ->
            if (m.fromUser) addUserBubble(m.text, animate = false, image = m.image, time = m.time)
            else {
                dayDivider(m.time)
                val box = newAnswerBox(animate = false)
                if (m.steps.isNotEmpty()) Proc(box).apply { steps.addAll(m.steps); working = false; render() }
                renderAnswer(box, m.text, done = true, time = m.time)
            }
        }
        updateStatus()
        scrollToBottom(force = true)
    }

    /** 빈 대화방의 첫 화면: 메신저 프로필 + 첫 인사 말풍선 + 눌러서 보내는 추천 말 */
    private fun showWelcome() {
        lastDayShown = null
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(36), 0, dp(10))
        }
        box.addView(logo(dp(80), alive = true))
        box.addView(text("나오", 20f, TEXT, fBold), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(12) })
        box.addView(centered(text("폰 안에서만 돌아가는 나만의 AI\n인터넷 서버로 대화를 보내지 않아", 13f, SUB, line = 1.4f)),
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(6) })
        chatList.addView(box, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        // 나오의 첫 인사 (메신저 말풍선)
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val hello = when (hour) {
            in 5..10 -> "좋은 아침이야!"
            in 11..16 -> "안녕! 오후 잘 보내고 있어?"
            in 17..21 -> "안녕! 오늘 하루 어땠어?"
            else -> "늦은 밤이네. 아직 안 자?"
        }
        val hi = newAnswerBox(animate = false)
        renderAnswer(hi, "$hello\n뭐든 편하게 말해 줘. 폰 조작, 일정, 날씨, 계산, 파일 정리, 조사까지 할 수 있어.")
        // 추천 말 (누르면 바로 보냄)
        val ideas = listOf("오늘 날씨 어때?", "오늘 브리핑 해줘", "할 일 보여줘", "1시간 뒤에 물 마시라고 알려줘",
            "다음 공휴일 언제야?", "뉴욕 지금 몇 시야?", "청주공항 메타 알려줘", "이번 달 가계부 보여줘",
            "드론 날려도 돼?", "오늘 수업 뭐야?", "설날 언제야?", "짜장면 짬뽕 중에 골라줘",
            "카톡 뭐 왔어?", "뭐 할 수 있어?", "오늘 뭐 입지?", "예약 목록 보여줘")
        val flow = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val rowsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(38), 0, dp(12), 0) }
        ideas.chunked(4).forEach { chunk ->
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            chunk.forEach { idea ->
                r.addView(text(idea, 14f, BLUE, fSemi).apply {
                    background = rounded(CARD, 18, BLUE_SOFT.let { Color.parseColor("#BFDFFF") })
                    setPadding(dp(14), dp(9), dp(14), dp(9))
                    pressable { input.setText(idea); onSendOrStop() }
                }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { rightMargin = dp(8) })
            }
            rowsBox.addView(r, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        }
        flow.addView(rowsBox)
        chatList.addView(flow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        box.alpha = 0f; box.translationY = dp(12).toFloat()
        box.animate().alpha(1f).translationY(0f).setDuration(320).setInterpolator(DecelerateInterpolator()).start()
    }

    private fun clearWelcomeIfAny() {
        if (store.current.messages.isEmpty()) chatList.removeAllViews()
    }

    private fun fadeIn(v: View) {
        v.alpha = 0f; v.translationY = dp(8).toFloat()
        v.animate().alpha(1f).translationY(0f).setDuration(220).setInterpolator(DecelerateInterpolator()).start()
    }

    // ───────── 메신저 말풍선 (0.4.0) ─────────

    private var lastDayShown: String? = null
    private val textScale get() = prefs.getFloat("textScale", 1f)

    private fun clock(t: Long): String {
        val c = java.util.Calendar.getInstance().apply { timeInMillis = t }
        val h = c.get(java.util.Calendar.HOUR_OF_DAY); val mi = c.get(java.util.Calendar.MINUTE)
        return (if (h < 12) "오전 " else "오후 ") + (if (h % 12 == 0) 12 else h % 12) + ":" + "%02d".format(mi)
    }

    /** 날이 바뀌면 가운데에 '2026년 12월 11일 금요일' 줄 */
    private fun dayDivider(t: Long) {
        val d = java.time.Instant.ofEpochMilli(t).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        val key = d.toString()
        if (key == lastDayShown) return
        lastDayShown = key
        val wd = d.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.KOREAN)
        chatList.addView(text("${d.year}년 ${d.monthValue}월 ${d.dayOfMonth}일 $wd", 12f, SUB, fSemi).apply {
            background = rounded(SURFACE, 12)
            setPadding(dp(12), dp(5), dp(12), dp(5))
        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(16); bottomMargin = dp(2) })
    }

    /** 모서리 하나만 덜 둥근 말풍선 (꼬리 느낌) */
    private fun bubbleBg(color: Int, mine: Boolean) = GradientDrawable().apply {
        setColor(color)
        val r = dp(20).toFloat(); val s = dp(6).toFloat()
        cornerRadii = if (mine) floatArrayOf(r, r, r, r, s, s, r, r) else floatArrayOf(s, s, r, r, r, r, r, r)
    }

    /** 내 말: 오른쪽 파란 말풍선 + 왼쪽에 작은 시간 */
    private fun addUserBubble(t: String, animate: Boolean = true, image: String? = null, time: Long = System.currentTimeMillis()) {
        dayDivider(time)
        if (image != null && File(image).exists()) {
            val iv = ImageView(this).apply {
                adjustViewBounds = true
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = rounded(SURFACE, 18); clipToOutline = true
                setImageBitmap(android.graphics.BitmapFactory.decodeFile(image, android.graphics.BitmapFactory.Options().apply { inSampleSize = 2 }))
                maxWidth = (resources.displayMetrics.widthPixels * 0.6).toInt()
                maxHeight = dp(280)
            }
            chatList.addView(iv, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(12); gravity = Gravity.END })
            if (animate) fadeIn(iv)
            if (t.isBlank()) { scrollToBottom(force = true); return }
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END or Gravity.BOTTOM }
        row.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.END
            setPadding(0, 0, dp(6), dp(2))
            addView(text("읽음", 10.5f, BLUE, fSemi))
            addView(text(clock(time), 11f, SUB))
        })
        val tv = text(t, 16f * textScale, Color.WHITE, fRegular, 1.4f).apply {
            setPadding(dp(14), dp(9), dp(14), dp(10))
            background = bubbleBg(BLUE, true)
            maxWidth = (resources.displayMetrics.widthPixels * 0.74).toInt()
            setLinkTextColor(Color.WHITE)
            setOnLongClickListener { userMenu(t); true }
        }
        row.addView(tv)
        chatList.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })
        if (animate) fadeIn(row)
        scrollToBottom(force = true)
    }

    /** 나오의 답: 왼쪽 프로필 + [과정 줄 / 회색 말풍선 / 카드 / 시간·버튼] */
    private fun newAnswerBox(animate: Boolean = true): LinearLayout {
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        wrap.addView(logo(dp(30)).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(2) })
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        wrap.addView(col, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = dp(8) })
        col.addView(text("나오", 12f, SUB, fSemi), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { bottomMargin = dp(3) })
        val proc = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; tag = "process"; visibility = View.GONE }
        col.addView(proc, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        val content = MaxLinear(this, (resources.displayMetrics.widthPixels * 0.80).toInt()).apply {
            orientation = LinearLayout.VERTICAL; tag = "content"
            background = bubbleBg(SURFACE, false)
            setPadding(dp(14), dp(10), dp(14), dp(11))
        }
        col.addView(content, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(2) })
        val extra = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; tag = "extra" }
        col.addView(extra, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        val meta = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; tag = "meta" }
        col.addView(meta, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(3) })
        chatList.addView(wrap, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(14) })
        if (animate) fadeIn(wrap)
        return wrap
    }

    /** 생각 중 표시: 점 세 개가 차례로 깜빡인다 */
    private fun thinking(): View {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(6), 0, dp(6)) }
        repeat(3) { i ->
            val d = View(this).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(SUB) } }
            row.addView(d, LinearLayout.LayoutParams(dp(7), dp(7)).apply { if (i > 0) leftMargin = dp(5) })
            val pulse = object : Runnable {
                var up = false
                override fun run() {
                    if (!d.isAttachedToWindow && up) return
                    d.animate().alpha(if (up) 1f else 0.25f).setDuration(380).start()
                    up = !up
                    d.postDelayed(this, 380)
                }
            }
            d.postDelayed(pulse, i * 140L)
        }
        return row
    }

    /** 대답 글을 ``` 기준으로 나눠서, 코드 부분은 코드 상자 + 복사 버튼으로 보여준다. */
    private fun renderAnswer(wrap: LinearLayout, raw: String, done: Boolean = false, waiting: Boolean = false, autoRun: Boolean = false,
                             time: Long = System.currentTimeMillis()) {
        val content = wrap.findViewWithTag<LinearLayout>("content")
        content.removeAllViews()
        wrap.findViewWithTag<LinearLayout>("meta")?.removeAllViews()
        // 표나 코드가 있으면 말풍선을 최대 폭으로 (MATCH 자식은 WRAP 말풍선 폭에 안 들어가서 좁게 잘렸음)
        val wide = raw.contains("```") || raw.lines().count { it.trim().startsWith("|") } >= 2
        (content.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            val w = if (wide) MATCH_PARENT else WRAP_CONTENT
            if (lp.width != w) { lp.width = w; content.layoutParams = lp }
        }
        if (waiting || raw.isEmpty()) {
            // 메신저의 '입력 중' 말풍선: 점 세 개
            content.addView(thinking(), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            return
        }
        val parts = raw.split("```")
        parts.forEachIndexed { i, part ->
            if (i % 2 == 0) {
                // 표(| 칸 |)는 표로, 나머지는 마크다운 글로
                val lines = part.trim('\n', ' ').lines()
                var j = 0
                val buf = StringBuilder()
                fun flush() {
                    val t = buf.toString().trim('\n', ' ')
                    buf.clear()
                    if (t.isEmpty()) return
                    content.addView(text("", 16f * textScale, TEXT, fRegular, 1.5f).apply {
                        this.text = md(t)
                        setOnLongClickListener { answerMenu(raw, wrap); true }
                        android.text.util.Linkify.addLinks(this, android.text.util.Linkify.WEB_URLS)
                        setLinkTextColor(BLUE)
                    }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = if (content.childCount > 0) dp(10) else 0 })
                }
                while (j < lines.size) {
                    if (lines[j].trim().startsWith("|") && j + 1 < lines.size && lines[j + 1].trim().startsWith("|")) {
                        flush()
                        val tl = StringBuilder()
                        while (j < lines.size && lines[j].trim().startsWith("|")) { tl.append(lines[j]).append('\n'); j++ }
                        content.addView(tableView(Files.table(tl.toString())), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = if (content.childCount > 0) dp(10) else 0 })
                    } else { buf.append(lines[j]).append('\n'); j++ }
                }
                flush()
            } else {
                // 첫 줄은 언어 이름 (python 등)
                val nl = part.indexOf('\n')
                val lang = if (nl >= 0) part.substring(0, nl).trim() else ""
                val code = (if (nl >= 0) part.substring(nl + 1) else part).trimEnd()
                val cb = codeBlock(lang, code)
                content.addView(cb, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = if (content.childCount > 0) dp(10) else 0 })
                // 새 답의 파이썬 코드는 바로 돌려서 결과까지 보여 준다 (입력을 받는 코드는 빼고)
                val tagS = cb.tag as? String
                val saved = getSharedPreferences("nao_runs", MODE_PRIVATE).getString(code.hashCode().toString(), null)
                if (done && saved != null) cb.findViewWithTag<TextView>("result")?.apply { text = saved; visibility = View.VISIBLE }
                else if (autoRun && done && tagS != null && tagS.startsWith("py") && !code.contains("input(") && prefs.getBoolean("autoRun", true))
                    runCode("py", code, cb.findViewWithTag("result"))
            }
        }
        if (done) {
            // 말풍선 아래: 시간 · 복사 · 읽기 · 다시 · 더 보기 (작은 아이콘)
            val meta = wrap.findViewWithTag<LinearLayout>("meta") ?: return
            meta.addView(text(clock(time), 11f, SUB).apply { setPadding(dp(4), dp(4), dp(10), dp(4)) })
            fun act(res: Int, desc: String, onClick: () -> Unit) = FrameLayout(this).apply {
                contentDescription = desc
                setPadding(dp(7), dp(5), dp(7), dp(5))
                addView(icon(res, SUB, 15))
                pressable { onClick() }
            }
            meta.addView(act(R.drawable.ic_copy, "복사") { copy(raw) })
            meta.addView(act(R.drawable.ic_speaker, "읽어 주기") { speak(raw) })
            meta.addView(act(R.drawable.ic_refresh, "다시 답하기") { regenerate(wrap) })
            meta.addView(act(R.drawable.ic_more, "더 보기") { answerMenu(raw, wrap) })
        }
    }

    /** 코드 상자: 어두운 배경 + 언어 이름 + 복사 */
    private fun codeBlock(lang: String, code: String): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(CODE_BG, 12, LINE)
            clipToOutline = true
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(CODE_HEAD)
            setPadding(dp(14), dp(8), dp(8), dp(8))
        }
        head.addView(text(lang.ifEmpty { "코드" }, 12f, SUB, fSemi), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        head.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(4), dp(8), dp(4))
            addView(icon(R.drawable.ic_copy, SUB, 14))
            addView(text("복사", 12f, SUB, fSemi), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = dp(4) })
            pressable { copy(code) }
        })
        box.addView(head)
        val codeView = TextView(this).apply {
            text = code
            typeface = Typeface.MONOSPACE
            textSize = 13f
            setTextColor(CODE_TEXT)
            setLineSpacing(0f, 1.3f)
            setHorizontallyScrolling(true)
            setPadding(dp(14), dp(12), dp(14), dp(14))
            setOnLongClickListener { copy(code); true }
        }
        box.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(codeView)
        })
        // 실행 결과 칸 (파이썬·자바스크립트)
        val result = TextView(this).apply {
            tag = "result"
            typeface = Typeface.MONOSPACE; textSize = 12.5f
            setTextColor(TEXT); setLineSpacing(0f, 1.3f)
            setBackgroundColor(CODE_HEAD)
            setPadding(dp(14), dp(10), dp(14), dp(12))
            visibility = View.GONE
            setTextIsSelectable(true)
        }
        box.addView(result, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        val l = lang.lowercase()
        val kind = when {
            l in setOf("python", "py", "python3") -> "py"
            l in setOf("javascript", "js") -> "js"
            l in setOf("html", "htm") -> "html"
            else -> null
        }
        if (kind != null) head.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(4), dp(8), dp(4))
            addView(text(if (kind == "html") "미리 보기" else "실행", 12f, BLUE, fSemi))
            pressable { if (kind == "html") htmlPreview(code) else runCode(kind, code, result) }
        }, 1)
        box.tag = if (kind == "py" || kind == "js") "$kind\u0000$code" else null
        return box
    }

    /** 맨 아래로. 사용자가 위로 올려 보는 중이면(force가 아니면) 내리지 않고 '아래로' 버튼만 보여 준다 */
    private fun scrollToBottom(force: Boolean = false) {
        if (force) stickBottom = true
        if (!stickBottom || (touchingChat && !force)) {
            if (::jumpBtn.isInitialized && jumpBtn.visibility != View.VISIBLE) { jumpBtn.visibility = View.VISIBLE; fadeIn(jumpBtn) }
            return
        }
        chatScroll.post {
            chatScroll.fullScroll(View.FOCUS_DOWN)
            if (::jumpBtn.isInitialized) jumpBtn.visibility = View.GONE
        }
    }

    /** 보내기 버튼 모양: 글이 없으면 회색, 있으면 파랑, 대답 중이면 검은 멈춤 */
    private fun refreshButtons() {
        if (!::sendBtn.isInitialized) return
        val bg = sendBtn.background as GradientDrawable
        when {
            (NaoBrain.busy || agentRunning) && input.text.isNullOrBlank() -> {
                bg.setColor(TEXT)
                sendIcon.setImageDrawable(getDrawable(R.drawable.ic_stop)!!.mutate().apply { setTint(Color.WHITE) })
            }
            else -> {
                bg.setColor(if (input.text.isNullOrBlank() && pickedImage == null) DISABLED else BLUE)
                sendIcon.setImageDrawable(getDrawable(R.drawable.ic_arrow_up)!!.mutate().apply { setTint(Color.WHITE) })
            }
        }
        input.hint = if (agentRunning || NaoBrain.busy) "하는 중에 말 걸기" else "나오에게 메시지 보내기"
        if (::status.isInitialized) updateStatus()
        val idle = !NaoBrain.busy && !agentRunning && pendingRun == null
        newChatBtn.alpha = if (idle) 1f else 0.35f
    }

    private fun isIdle(): Boolean {
        if (NaoBrain.busy || agentRunning || pendingRun != null) { toast("나오가 대답하는 중이에요. 끝나고 해 주세요."); return false }
        return true
    }

    // ═════════════════════════ 생각 과정 (평소엔 …, 누르면 자세히) ═════════════════════════

    /** 답 하나의 생각 과정. 답 칸(wrap)의 tag에 붙여 둔다. */
    inner class Proc(val wrap: LinearLayout) {
        val steps = mutableListOf<String>()
        var working = true
        var expanded = false
        var status = "생각 중"
        private val started = System.currentTimeMillis()
        private val box: LinearLayout = wrap.findViewWithTag("process")

        init { wrap.tag = this }

        private fun onUi(f: () -> Unit) { if (Looper.myLooper() == Looper.getMainLooper()) f() else ui.post { f() } }

        fun add(step: String) {
            val sec = (System.currentTimeMillis() - started) / 100 / 10.0
            val line = "${"%.1f".format(sec)}초  $step"
            onUi { steps.add(line); render() }
        }

        fun status(s: String) = onUi { status = s; render() }

        fun finish() = onUi { working = false; render() }

        fun render() {
            box.visibility = View.VISIBLE
            box.removeAllViews()
            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(4), dp(8), dp(4))
                pressable { expanded = !expanded; render() }
            }
            val label = if (working) "$status…" else "과정 보기 · ${steps.size}단계"
            row.addView(text(label, 12.5f, if (working) BLUE else SUB, fSemi))
            row.addView(icon(R.drawable.ic_chevron_down, SUB, 14).apply {
                rotation = if (expanded) 180f else 0f
                (layoutParams as LinearLayout.LayoutParams).leftMargin = dp(4)
            })
            box.addView(row)
            if (expanded) {
                val list = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = rounded(SURFACE, 12)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                }
                steps.forEach { s -> list.addView(text(s, 12f, SUB, fRegular, 1.35f).apply { setPadding(0, dp(2), 0, dp(2)) }) }
                if (steps.isEmpty()) list.addView(text("아직 기록된 과정이 없어요", 12f, SUB))
                box.addView(list, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) })
            }
        }
    }

    private fun procOf(box: LinearLayout): Proc = (box.tag as? Proc) ?: Proc(box)

    // ═════════════════════════ 보내기 ═════════════════════════

    private val rememberCmd = Regex("^(기억해줘|기억해 줘|기억해)[\\s:,.]+(.+)$", RegexOption.DOT_MATCHES_ALL)
    private val forgetCmd = Regex("^(잊어줘|잊어 줘|잊어|까먹어)[\\s:,.]+(.+)$", RegexOption.DOT_MATCHES_ALL)
    /** 나오가 답 끝에 붙이는 기억 표시: [기억+ 폴더: …] [기억~ 폴더: 예전 => 새] [기억- 폴더: …] */
    private val memTag = Regex("\\[\\s*기억\\s*([+~\\-])\\s*([^:\\]]*?)\\s*:\\s*([^\\]]+)\\]")
    /** 사진에서 읽은 시간표·영수증 표시 (0.4.7): [시간표+ 월 09:00-10:15 정역학 공학관301] [가계부+ 12500원 맘스터치] */
    private val lifeTag = Regex("\\[\\s*(시간표|가계부)\\s*\\+\\s*([^\\]]+)\\]")
    /** 나오가 스스로 도구를 쓰겠다는 표시: [검색: …] [브라우저: …] */
    private val toolTag = Regex("\\[\\s*(검색|브라우저)\\s*:\\s*([^\\]]+)\\]")

    /** 화면에 보일 글에서 표시들을 숨긴다 (쓰는 중인 반쪽 표시도) */
    /** 파이썬 코드를 앱이 바로 돌려 보여 줄 때는, 두뇌가 짐작한 '실행하면 결과는 ~' 문장을 뺀다 (0.4.2: '결과는 1' 같은 틀린 말) */
    private fun stripRunClaims(s: String): String {
        if (!prefs.getBoolean("autoRun", true)) return s
        val parts = s.split("```")
        if (parts.size < 3) return s
        val hasPy = parts.filterIndexed { i, _ -> i % 2 == 1 }.any { it.trimStart().lowercase().startsWith("py") && !it.contains("input(") }
        if (!hasPy) return s
        val claim = Regex("(실행하면|실행 ?결과|결과는|결과가|출력은|출력 ?결과|출력돼|출력된다|값은)[^\\n.!?]{0,40}(나와|나올|나온|이야|야|돼|된다|입니다|출력|이에요|예요)[^\\n]*")
        return parts.mapIndexed { i, part ->
            if (i % 2 == 1) part
            else part.lines().filterNot { l -> claim.containsMatchIn(l) && l.length < 120 }.joinToString("\n")
        }.joinToString("```").replace(Regex("\\n{3,}"), "\n\n").trim()
    }

    private fun hideTags(s: String): String {
        var t = memTag.replace(s, "")
        t = lifeTag.replace(t, "")
        t = Regex("\\[\\s*(검색|브라우저)\\s*:[^\\]]*\\]").replace(t, "")
        // 0.4.3: 짝 없는 '[기억]', 지어낸 '[첨부 파일: …]', '[지금: …]' 따라 쓰기 지우기
        t = Regex("(?m)^\\s*\\[\\s*(기억|첨부 ?파일|지금|파일|예전 대화에서 찾은 내용|바로 앞에[^\\]]*)[^\\]]{0,80}\\]\\s*$").replace(t, "")
        t = Regex("\\[\\s*기억\\s*\\]").replace(t, "")
        val open = t.lastIndexOf('[')
        if (open >= 0 && t.indexOf(']', open) < 0 && t.length - open < 40) {
            val tail = t.substring(open)
            if (tail.length < 4 || tail.startsWith("[기") || tail.startsWith("[검") || tail.startsWith("[브") || tail.startsWith("[시간") || tail.startsWith("[가계")) t = t.substring(0, open)
        }
        return t.trimEnd()
    }

    /** 브라우저 일 하는 중에 사용자가 한 말 (다음 단계에 반영) */
    private val agentInbox = mutableListOf<String>()
    /** 바로 전에 두뇌로 간 짧은 말 (이어 말하기용) */
    private var lastPlain: String? = null
    /** 마지막 무작위 뽑기 말 ('다시 뽑아줘'용) */
    private var lastRandom: String? = null
    /** 마지막 폰 조작 말 ('다시' 하면 한 번 더) */
    private var lastActText: String? = null
    /** 지금 이야기하는 주제 (할 일 등) — 두뇌로 간 말이 있어도 10분은 기억 */
    private var lastTopic: String? = null
    private var lastTopicTime = 0L

    /** 앱이 두뇌 없이 바로 답한 대화. 두뇌의 대화에는 안 들어가 있어서, 다음에 두뇌에게 물을 때 앞에 붙여 준다
     *  (0.4.1에서 '우유 다 했어 → 남은 할 일 1개' 다음 '뭔데'를 두뇌가 못 알아들은 문제) */
    private val localLog = mutableListOf<String>()
    private var lastLocalKind: String? = null
    private var lastLocalTime = 0L

    private fun noteLocal(user: String, reply: String, kind: String? = null) {
        localLog.add("사용자: $user\n나오: ${reply.replace(Regex("\\*\\*"), "").take(500)}")
        while (localLog.size > 6) localLog.removeAt(0)
        lastLocalKind = kind; lastLocalTime = System.currentTimeMillis()
    }
    private var agentBox: LinearLayout? = null

    private fun onSendOrStop() {
        val typed = input.text.toString().trim()
        if (agentRunning) {
            // 글이 없으면 멈춤, 글이 있으면 하던 일에 끼워 넣는 말
            if (typed.isEmpty() || Regex("^(멈춰|그만|중지|스톱|stop)[!.\\s]*$", RegexOption.IGNORE_CASE).matches(typed)) {
                if (typed.isNotEmpty()) input.setText("")
                stopAgent(); return
            }
            input.setText("")
            addUserBubble(typed)
            store.addMessage(store.current, Store.Msg(true, typed))
            agentInbox.add(typed)
            agentBox?.let { procOf(it).add("중간에 받은 말: $typed") }
            toast("나오가 다음 단계에 반영할게요")
            refreshButtons()
            return
        }
        if (NaoBrain.busy) {
            if (typed.isEmpty()) { NaoBrain.stop(); return }
            // 대답하는 중에 새로 말하면: 지금 대답을 멈추고 끝나는 대로 새 말을 보낸다
            input.setText("")
            NaoBrain.stop()
            toast("지금 대답을 멈추고 새 말을 보낼게요")
            val wait = object : Runnable {
                override fun run() {
                    if (NaoBrain.busy || agentRunning) { ui.postDelayed(this, 200); return }
                    input.setText(typed); onSendOrStop()
                }
            }
            ui.postDelayed(wait, 300)
            return
        }
        val t = input.text.toString().trim()
        val image = pickedImage
        if (t.isEmpty() && image == null && pickedFile == null) return
        if (pendingRun != null) return  // 이미 기다리는 말이 있음
        sendBtn.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY)
        clearChips()
        input.setText("")
        setImage(null)
        val file = pickedFile
        setFile(null)
        val quote = quoted
        if (quote != null) setQuote(null)
        val room = store.current
        clearWelcomeIfAny()

        // 1) 기억 명령은 두뇌를 거치지 않고 앱이 바로 처리한다 (확실하게 저장되도록)
        if (image == null) {
            rememberCmd.find(t)?.let { m ->
                val fact = m.groupValues[2].trim()
                store.addFact("나", fact)
                localReply(room, t, "기억했어: $fact\n\n목록 → 기억에서 폴더별로 보고 고칠 수 있어.")
                return
            }
            forgetCmd.find(t)?.let { m ->
                val key = m.groupValues[2].trim()
                val done = store.applyMemoryOps(listOf(Triple('-', "", key)))
                localReply(room, t, if (done.isEmpty()) "'$key'에 대한 기억은 없어." else "잊었어:\n" + done.joinToString("\n") { "- $it" })
                return
            }
        }

        // 글자 수 (0.4.7): 두뇌는 글자를 못 센다. 인용한 답 → '세줘: 글' → 따옴표 → 복사해 둔 글 순서로 센다
        if (image == null && file == null && Kit.isCount(t)) {
            var from = ""
            val target = quote?.replace(Regex("\\*\\*|`"), "")?.also { from = "가리킨 답" } ?: Kit.countTarget(t)
                ?: (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.takeIf { it.isNotBlank() }?.also { from = "복사해 둔 글" }
            val reply = if (target == null) "셀 글을 같이 보내 줘. 예: '글자 수 세줘: 여기에 글'\n(글을 복사해 두고 '복사한 글 글자 수'라고 해도 돼)"
                else (if (from.isNotEmpty()) "$from(${target.trim().take(20).replace("\n", " ")}…)의 " else "") + Kit.countText(target)
            localReply(room, t, reply, listOf("질문 받음", "글자 수 → 앱이 정확히 셈" + if (from.isNotEmpty()) " ($from)" else ""))
            return
        }

        val plain = image == null && file == null && quote == null
        val prevShort = lastPlain
        lastPlain = if (plain) t else null
        // 루틴 (0.4.7): '잘게' 한마디로 여러 일을 차례대로
        if (plain && (try { routineCmd(room, t) } catch (_: Throwable) { false })) return
        // 도움말 (0.4.7): 할 수 있는 말 모음
        if (plain && Kit.isHelp(t)) { localReply(room, t, Kit.HELP, listOf("질문 받음", "도움말 → 앱이 바로 보여 줌")); return }
        // 내 기록 내보내기 (0.4.7): 폰 안에만 있는 기록을 파일로 (백업)
        if (plain && Router.has("기록|데이터|가계부|시간표|근무", t) && Router.has("내보내|백업|파일로\\s*(저장|만들|줘)|한\\s*파일", t) && Router.has("내|전부|모든|다\\s|전체|백업", t)) {
            val today = java.time.LocalDate.now()
            val md = StringBuilder("# 나오 기록 백업 (${today})\n\n")
            try {
                val zone = java.time.ZoneId.systemDefault()
                fun dt(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(zone).toLocalDateTime()
                val led = Life.ledger(this).sortedBy { it.getLong("at") }
                md.append("## 가계부 (${led.size}건)\n\n| 날짜 | 내용 | 분류 | 금액 |\n| --- | --- | --- | --- |\n")
                led.forEach { md.append("| ${dt(it.getLong("at")).toLocalDate()} | ${it.getString("memo")} | ${it.getString("cat")} | ${if (it.optBoolean("inc")) "+" else ""}${Kit.n(it.getLong("amt"))} |\n") }
                val sh = Life.shifts(this).sortedBy { it.getLong("start") }
                md.append("\n## 근무 기록 (${sh.size}건, 시급 ${Kit.n(Life.wage(this))}원)\n\n| 날짜 | 시작 | 끝 | 쉬는 시간(분) |\n| --- | --- | --- | --- |\n")
                sh.forEach { md.append("| ${dt(it.getLong("start")).toLocalDate()} | ${dt(it.getLong("start")).toLocalTime().withSecond(0).withNano(0)} | ${if (it.optLong("end") > 0) dt(it.optLong("end")).toLocalTime().withSecond(0).withNano(0).toString() else "출근 중"} | ${it.optLong("rest")} |\n") }
                val cls = Life.classes(this)
                md.append("\n## 시간표 (${cls.size}개)\n\n| 요일 | 시작 | 끝 | 수업 | 장소 |\n| --- | --- | --- | --- | --- |\n")
                cls.forEach { c -> md.append("| ${"월화수목금토일"[(c.getLong("day") - 1).toInt()]} | ${c.getLong("start") / 60}:${"%02d".format(c.getLong("start") % 60)} | ${c.getLong("end") / 60}:${"%02d".format(c.getLong("end") % 60)} | ${c.getString("name")} | ${c.optString("place")} |\n") }
                val dd = Life.ddays(this)
                md.append("\n## 디데이 (${dd.size}개)\n\n| 이름 | 날짜 | 음력 | 매년 |\n| --- | --- | --- | --- |\n")
                dd.forEach { o -> md.append("| ${o.getString("name")} | ${o.optLong("y")}-${o.optLong("m")}-${o.optLong("d")} | ${if (o.optBoolean("lunar")) "음력" else ""} | ${if (o.optBoolean("yearly")) "매년" else ""} |\n") }
                val todo = Todo.list(this, "todo"); val notes = Todo.list(this, "note")
                md.append("\n## 할 일 (${todo.size}개)\n\n" + todo.joinToString("\n") { "- [${if (it.done) "x" else " "}] ${it.text}" } + "\n\n## 메모 (${notes.size}개)\n\n" + notes.joinToString("\n") { "- ${it.text}" } + "\n")
            } catch (_: Throwable) {}
            val b = localReply(room, t, "폰 안의 기록을 한 파일로 모아서 다운로드 폴더에 저장했어. 폰을 바꾸거나 정리할 때 백업으로 써.\n\n" + md.lines().filter { it.startsWith("## ") }.joinToString("\n") { "- " + it.removePrefix("## ") }, listOf("질문 받음", "내 기록 백업 파일 만들기"))
            saveAnswer(Router.fileFormat(t) ?: "md", md.toString(), b)
            return
        }
        // 오늘 하루 정리 (0.4.7): 가계부·근무·집중·습관·수업·할 일
        if (plain && Life.isWeekSummary(t) && !Router.has(Router.REPEAT, t) && !Router.has(Router.CLOCK_OR_REL, t)) {
            localReply(room, t, try { Life.weekSummary(this) } catch (_: Throwable) { "정리하다가 문제가 생겼어." }, listOf("질문 받음", "이번 주 정리 → 앱 기록으로 바로 만듦")); return
        }
        if (plain && Life.isDaySummary(t) && !Router.has(Router.REPEAT, t) && !Router.has(Router.CLOCK_OR_REL, t)) {
            val life = try { Life.daySummary(this) } catch (_: Throwable) { "" }
            val open = Todo.open(this)
            val today = java.time.LocalDate.now()
            val body = StringBuilder("${today.monthValue}월 ${today.dayOfMonth}일 하루 정리야.\n")
            if (life.isNotEmpty()) body.append(life).append("\n")
            body.append("- 남은 할 일: " + (if (open.isEmpty()) "없음" else "${open.size}개 (" + open.take(4).joinToString(", ") { it.text } + (if (open.size > 4) " 등" else "") + ")"))
            if (life.isEmpty()) body.append("\n\n오늘은 아직 기록한 게 없어. '점심 8000원 썼어', '출근', '물 한 잔 마셨어', '집중 모드'처럼 말하면 하루가 쌓여.")
            localReply(room, t, body.toString(), listOf("질문 받음", "하루 정리 → 앱 기록으로 바로 만듦")); return
        }
        // '다시', '한 번 더' → 방금 한 폰 조작을 다시
        if (plain && lastActText != null && Router.has("^(다시|다시 ?해 ?줘?|다시 ?해 ?봐|한 ?번 ?더|재시도|다시 ?시도)[.!~]*$", t)) {
            PhoneTools.matchEarly(this, lastActText!!)?.let { handleAct(t, it); return }
        }
        if (plain && Router.has("할\\s*일|할일|투두", t)) { lastTopic = "todo"; lastTopicTime = System.currentTimeMillis() }
        // 이어 말하기 (0.4.0): '손전등 켜줘' 다음의 '꺼줘', '꺼줘' 다음의 '아니 손전등'
        if (plain) {
            PhoneTools.followUp(this, t)?.let { handleAct(t, it); return }
            if (prevShort != null) PhoneTools.merge(this, prevShort, t)?.let { handleAct(t, it); return }
        }
        // 폰 조작 (손전등, 타이머, 알람, 전화, 문자, 길찾기, 캘린더, 배터리, 소리, 음악, 번호, 위치)
        if (plain) PhoneTools.matchEarly(this, t)?.let { handleAct(t, it); return }
        // 비 알림 (0.4.3): '비 오면 알려줘' → 매일 아침(또는 말한 시간) 날씨를 보고 비·눈 소식이 있을 때만 알림
        if (plain && Router.has("(비|눈)\\s*(오면|올 ?것 ?같으면|올 ?때|오는 ?날|소식 ?있으면|예보 ?있으면)", t) && Router.has("알려|말해|알림|깨워", t)) {
            askNotiPermission(); keepAwake()
            val w = Reminders.parseTime(t)
            var at = w?.at ?: java.time.LocalDate.now().atTime(7, 0)
            if (!at.isAfter(java.time.LocalDateTime.now())) at = at.plusDays(1)
            val repeat = w?.repeat?.ifEmpty { null } ?: if (Router.has("내일|오늘|이번", t) && !Router.has(Router.REPEAT, t)) "" else "daily"
            val city = Weather.cityIn(t) ?: ""
            Reminders.add(this, at, "비 오면 알려 주기" + if (city.isNotEmpty()) " ($city)" else "", kind = "rain", repeat = repeat, prompt = city)
            val reply = "알겠어! ${Reminders.whenText(at, repeat)}에 ${if (city.isNotEmpty()) "$city " else ""}날씨를 보고, 비나 눈 소식이 있을 때만 알려 줄게. (맑은 날엔 조용히 있을게)\n취소하려면 '예약 목록'에서 번호로 지우면 돼."
            localReply(room, t, reply, listOf("질문 받음", "비 알림 예약 → ${Reminders.whenText(at, repeat)}"))
            return
        }
        // 예약 작업: 정해진 시간에 나오가 찾아보고 알려 준다 (매일 아침 날씨 등)
        if (plain && Router.isScheduledTask(t)) Reminders.parseTime(t)?.let { w ->
            askNotiPermission(); keepAwake()
            val title = w.rest.take(30)
            Reminders.add(this, w.at, title, kind = "task", repeat = w.repeat, prompt = w.rest)
            val reply = "알겠어! ${Reminders.whenText(w.at, w.repeat)}에 '${title}' 해서 알려 줄게.\n앱을 꺼 둬도 그 시간에 내가 찾아보고 알림으로 보내 줄게. 예약은 왼쪽 목록 → 알림 예약에서 보고 지울 수 있어."
            localReply(room, t, reply, listOf("질문 받음", "예약 작업으로 판단 → ${Reminders.whenText(w.at, w.repeat)}"))
            return
        }
        // 알림 예약: 시간은 앱이 직접 계산한다 (작은 두뇌는 시간 계산을 자주 틀림)
        if (plain) Reminders.parse(t)?.let { (at, msg, repeat) ->
            askNotiPermission()
            val r = Reminders.add(this, at, msg, repeat = repeat)
            val reply = "알겠어! ${Reminders.whenText(at, repeat)}에 '${r.msg}' 알려 줄게.\n예약한 알림은 왼쪽 목록 → 알림 예약에서 보고 지울 수 있어."
            localReply(room, t, reply, listOf("질문 받음", "알림 예약으로 판단 → ${Reminders.whenText(at, repeat)}"))
            return
        }

        // 할 일·메모, 날짜, 계산, 단위 (0.4.0: 앱이 정확하게 바로 처리)
        if (plain) {
            val todoTalk = (lastLocalKind == "todo" && System.currentTimeMillis() - lastLocalTime < 10 * 60_000) ||
                (lastTopic == "todo" && System.currentTimeMillis() - lastTopicTime < 10 * 60_000)
            val todoFollow = todoTalk && t.length <= 16 &&
                Router.has("^(뭔데|뭐야|뭐|뭐지|그게 뭔데|뭐 ?남았|뭐가 ?남았|남은 ?(게|거|것)|남은게|뭐 ?있|보여|할 ?일|아니 ?할 ?일)", t.trim())
            // 시간이 붙은 할 일: '내일 3시까지 과제 제출 할 일 추가' → 할 일 + 그 시간에 알림
            if (Router.has("할\\s*일|할일", t) && Router.has("추가|넣어|등록", t)) Reminders.parseTime(t)?.let { w ->
                val what = w.rest.replace(Regex("할\\s*일(에|로|\\s*목록에)?|할일|추가해?\\s*줘?|넣어\\s*줘?|등록해?\\s*줘?|까지|에서|[:：]"), " ")
                    .replace(Regex("\\s+(을|를)\\s*$"), "").replace(Regex("\\s+"), " ").trim()
                if (what.isNotEmpty()) {
                    Todo.add(this, "todo", what)
                    askNotiPermission()
                    Reminders.add(this, w.at, what, repeat = w.repeat)
                    val reply = "할 일에 '$what' 넣었어. ${Reminders.whenText(w.at, w.repeat)}에 알림도 줄게."
                    localReply(room, t, reply, listOf("질문 받음", "시간 있는 할 일 → 할 일 + 알림 예약")); refreshPanel()
                    lastLocalKind = "todo"; lastLocalTime = System.currentTimeMillis(); lastTopic = "todo"; lastTopicTime = lastLocalTime
                    return
                }
            }
            (Todo.handle(this, t) ?: if (todoFollow) Todo.handle(this, "할 일 보여줘") else null)?.let {
                val b = localReply(room, t, it, listOf("질문 받음", "할 일·메모로 판단 → 앱이 바로 처리")); refreshPanel()
                lastLocalKind = "todo"; lastLocalTime = System.currentTimeMillis()
                lastTopic = "todo"; lastTopicTime = lastLocalTime
                if (it.startsWith("할 일에") || it.startsWith("할 일 ")) quickReplies(b, listOf("할 일 보여줘"))
                return
            }
            // 내 할 일을 표·엑셀로: 앱이 진짜 할 일 목록으로 바로 만든다 (0.4.2: 두뇌가 빈 표를 지어냄)
            val fmt0 = Router.fileFormat(t)
            if (Router.has("할\\s*일|할일|투두", t) && (fmt0 != null || Router.has("표로", t)) && Todo.list(this, "todo").isNotEmpty()) {
                val items = Todo.list(this, "todo").sortedWith(compareBy({ it.done }, { it.time }))
                val table = "## 할 일 목록\n\n| 할 일 | 상태 | 넣은 날 |\n| --- | --- | --- |\n" +
                    items.joinToString("\n") { "| ${it.text} | ${if (it.done) "끝" else "남음"} | ${Todo.short(it.time)} |" }
                val reply = "할 일 ${items.size}개를 표로 정리했어" + (if (fmt0 != null) " (파일도 만들었어)" else "") + ".\n\n" + table
                val b = localReply(room, t, reply, listOf("질문 받음", "내 할 일 표 → 앱이 할 일 목록으로 바로 만듦"))
                if (fmt0 != null) saveAnswer(fmt0, table, b)
                return
            }
            // 알림 예약 목록·취소
            if (Router.has("^(내\\s*)?(알림\\s*)?예약\\s*(목록|뭐|뭐 ?있어|보여|알려|확인)|^예약한\\s*(알림|거)\\s*(뭐|보여|알려)", t.trim())) {
                val list = Reminders.all(this).filter { it.at > System.currentTimeMillis() }.sortedBy { it.at }
                val reply = if (list.isEmpty()) "예약된 알림이 없어." else "예약 ${list.size}개야.\n\n" + list.mapIndexed { i, r ->
                    "${i + 1}. " + Reminders.whenText(java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(r.at), java.time.ZoneId.systemDefault()), r.repeat) + " · " + r.msg
                }.joinToString("\n") + "\n\n취소하려면 '예약 1번 취소'처럼 말해 줘."
                localReply(room, t, reply, listOf("질문 받음", "예약 목록 → 앱이 바로 보여 줌")); return
            }
            Regex("예약\\s*(\\d+)\\s*번\\s*(취소|지워|삭제)|(\\d+)\\s*번\\s*예약\\s*(취소|지워|삭제)").find(t)?.let { mm ->
                val n = (mm.groupValues[1].ifEmpty { mm.groupValues[3] }).toInt()
                val list = Reminders.all(this).filter { it.at > System.currentTimeMillis() }.sortedBy { it.at }
                val r = list.getOrNull(n - 1)
                val reply = if (r == null) "예약 ${n}번은 없어." else { Reminders.remove(this, r.id); "예약 '${r.msg}' 취소했어." }
                localReply(room, t, reply, listOf("질문 받음", "예약 취소 → 앱이 바로 처리")); refreshPanel(); return
            }
            // 수업 알림 (0.4.7): 시간표의 수업마다 매주 시작 10분 전 알림
            if (Router.has("수업|강의", t) && Router.has("알림", t) && !Router.has("할\\s*일|메모", t)) {
                val off = Router.has("꺼|끄|취소|지워|없애|그만|해제", t)
                val old = Reminders.all(this).filter { it.msg.startsWith("수업 알림") }
                val reply = if (off) {
                    old.forEach { Reminders.remove(this, it.id) }
                    if (old.isEmpty()) "켜져 있는 수업 알림이 없어." else "수업 알림 ${old.size}개를 껐어."
                } else {
                    val slots = Life.classSlots(this)
                    if (slots.isEmpty()) "시간표가 비어 있어. 먼저 '시간표 추가: 월 9시 정역학'처럼 넣어 줘."
                    else {
                        old.forEach { Reminders.remove(this, it.id) }
                        askNotiPermission()
                        val now = java.time.LocalDateTime.now()
                        slots.forEach { (day, start, name) ->
                            var at = now.toLocalDate().with(java.time.temporal.TemporalAdjusters.nextOrSame(java.time.DayOfWeek.of(day))).atStartOfDay().plusMinutes((start - 10).toLong())
                            if (!at.isAfter(now)) at = at.plusWeeks(1)
                            Reminders.add(this, at, "수업 알림: $name 10분 뒤 시작", repeat = "weekly")
                        }
                        "수업 ${slots.size}개마다 시작 10분 전에 알려 줄게. 끄려면 '수업 알림 꺼줘'."
                    }
                }
                localReply(room, t, reply, listOf("질문 받음", "수업 알림 → 시간표로 매주 알림 예약")); refreshPanel(); return
            }
            // 습관 알림 (0.4.7): '물 알림 켜줘', '스트레칭 알림 1시간마다' → 오전 9시~오후 9시 사이 매일 반복
            Regex("(물|스트레칭|눈\\s*휴식|자세|일어나기|환기)\\s*(?:마시기|하기)?\\s*알림").find(t)?.let { hm ->
                if (!Router.has("켜|꺼|끄|해\\s*줘|설정|맞춰|그만|해제|마다", t)) return@let
                val what = hm.groupValues[1].replace(Regex("\\s+"), " ")
                val tag = "습관 알림: $what"
                val old = Reminders.all(this).filter { it.msg.startsWith(tag) }
                old.forEach { Reminders.remove(this, it.id) }
                if (Router.has("꺼|끄|그만|해제|없애", t)) {
                    localReply(room, t, if (old.isEmpty()) "켜져 있는 $what 알림이 없어." else "$what 알림 ${old.size}개를 껐어.", listOf("질문 받음", "습관 알림 끄기")); refreshPanel(); return
                }
                val every = (Regex("(\\d+)\\s*시간\\s*마다").find(t)?.groupValues?.get(1)?.toIntOrNull() ?: if (Router.has("한\\s*시간\\s*마다|매\\s*시간", t)) 1 else 2).coerceIn(1, 6)
                askNotiPermission()
                val now = java.time.LocalDateTime.now()
                val hours = (9..21 step every).toList()
                val text = mapOf("물" to "물 한 잔 마실 시간이야", "스트레칭" to "잠깐 일어나서 스트레칭하자", "자세" to "허리 펴고 자세 바르게", "일어나기" to "잠깐 일어나서 걷자", "환기" to "창문 열고 환기하자").entries.firstOrNull { what.startsWith(it.key) }?.value ?: "눈 쉬게 먼 곳 20초 보기"
                hours.forEach { h ->
                    var at = now.toLocalDate().atTime(h, 0)
                    if (!at.isAfter(now)) at = at.plusDays(1)
                    Reminders.add(this, at, "$tag · $text", repeat = "daily")
                }
                localReply(room, t, "알겠어! 매일 ${hours.joinToString(", ") { "${it}시" }}에 '$text' 알려 줄게.\n끄려면 '$what 알림 꺼줘'.", listOf("질문 받음", "습관 알림 ${hours.size}개 예약 (매일)")); refreshPanel(); return
            }
            // 디데이 알림 (0.4.7): '일본 여행 디데이 전날 알려줘' → 그날(또는 전날) 아침 9시 알림
            if (Router.has("디데이|기념일|생일", t) && Router.has("전날|하루\\s*전|당일|그날|날\\s*아침|일주일\\s*전|\\d+\\s*일\\s*전", t) && Router.has("알려|알림", t)) {
                val list = Life.ddays(this)
                val today0 = java.time.LocalDate.now()
                val hit = list.firstOrNull { o -> t.contains(o.getString("name")) } ?: list.firstOrNull { o -> o.getString("name").split(" ").any { w -> w.length >= 2 && t.contains(w) } }
                    ?: list.filter { o -> Life.nextDate(o, today0)?.let { !it.isBefore(today0) } ?: false }.minByOrNull { o -> Life.nextDate(o, today0)!!.toEpochDay() }
                if (hit != null) {
                    val day = Life.nextDate(hit, java.time.LocalDate.now())
                    val before = when { Router.has("일주일\\s*전", t) -> 7L; Router.has("전날|하루\\s*전", t) -> 1L; else -> Regex("(\\d+)\\s*일\\s*전").find(t)?.groupValues?.get(1)?.toLongOrNull() ?: 0L }
                    val reply = if (day == null) "그 디데이 날짜를 계산하지 못했어." else {
                        val at = day.minusDays(before).atTime(9, 0)
                        if (!at.isAfter(java.time.LocalDateTime.now())) "그 알림 시간(${at.monthValue}월 ${at.dayOfMonth}일 오전 9시)은 이미 지났어."
                        else {
                            askNotiPermission()
                            Reminders.add(this, at, "디데이: ${hit.getString("name")} " + (if (before == 0L) "오늘이야!" else "${before}일 남았어"))
                            "알겠어! ${Reminders.whenText(at, "")}에 '${hit.getString("name")}' 알려 줄게."
                        }
                    }
                    localReply(room, t, reply, listOf("질문 받음", "디데이 알림 예약")); refreshPanel(); return
                }
            }
            // 카드 결제 알림 → 가계부 자동 켜고 끄기
            if (Router.has("카드|결제|은행|페이", t) && Router.has("알림", t) && Router.has("가계부", t) && Router.has("켜|꺼|끄|자동|해\\s*줘|그만|해제", t)) {
                val on = !Router.has("꺼|끄|그만|해제|하지\\s*마", t)
                Life.setAutoLedger(this, on)
                val reply = if (!on) "카드 결제 알림으로 가계부 자동 적기를 껐어."
                    else "켰어! 카드·은행 앱에서 결제 알림이 오면 금액과 가게 이름을 가계부에 자동으로 적을게 (폰 안에만 저장)." +
                        (if (!NotiListener.enabled(this)) "\n그러려면 '알림 접근'이 켜져 있어야 해. 설정 → 권한에서 알림 접근을 켜 줘." else "") +
                        "\n잘못 적힌 건 '가계부 보여줘'에서 번호로 지우면 돼."
                localReply(room, t, reply, listOf("질문 받음", "카드 알림 가계부 " + if (on) "켬" else "끔")); return
            }
            // 가계부·근무 기록·시간표 (0.4.7): 앱이 폰 안에 바로 적고 계산한다
            (try { Life.workHandle(this, t) ?: Life.ledgerHandle(this, t) ?: Life.timetableHandle(this, t) ?: Life.ddayHandle(this, t)
                ?: Life.habitHandle(this, t) ?: Life.studyHandle(this, t) } catch (_: Throwable) { null })?.let { r ->
                val b = localReply(room, t, r, listOf("질문 받음", "생활 기록(가계부·근무·시간표) → 앱이 바로 처리"))
                Router.fileFormat(t)?.let { f -> if (r.contains("| --- |")) saveAnswer(f, r.substring(r.indexOf("|")), b) }
                val chips = when {
                    r.startsWith("가계부에") -> listOf("오늘 얼마 썼어", "방금 거 지워", "이번 달 가계부 보여줘")
                    r.startsWith("출근 기록") -> listOf("퇴근")
                    r.startsWith("퇴근 기록") -> listOf("이번 달 근무 기록 보여줘", "오늘 하루 정리해줘")
                    r.startsWith("시간표에") -> listOf("시간표 보여줘", "수업 알림 켜줘")
                    r.startsWith("디데이에") -> listOf("디데이 보여줘", (Regex("넣었어: (.+?) · ").find(r)?.groupValues?.get(1) ?: "디데이") + " 디데이 전날 알려줘")
                    r.startsWith("기록했어!") -> listOf("오늘 하루 정리해줘")
                    else -> emptyList()
                }
                if (chips.isNotEmpty()) quickReplies(b, chips)
                refreshPanel(); return
            }
            // 공휴일·음력·세계 시간·시간 계산·나이·학점·더치페이·숫자 읽기·무작위 (0.4.7)
            Kit.reply(t)?.let { (a, step) ->
                val b = localReply(room, t, a, listOf("질문 받음", step))
                when {
                    step.startsWith("공휴일") -> quickReplies(b, listOf("다음 연휴 언제야", "올해 공휴일 보여줘", "오늘 음력 며칠이야"))
                    step.startsWith("무작위") -> quickReplies(b, listOf("다시 뽑아줘"))
                }
                if (step.startsWith("무작위")) lastRandom = t
                return
            }
            if (lastRandom != null && Router.has("^(다시|다시\\s*(뽑아|해|골라|던져|굴려)\\s*줘?|한\\s*번\\s*더)[.!~]*$", t.trim())) {
                Kit.randomReply(lastRandom!!)?.let { a -> val b = localReply(room, t, a, listOf("질문 받음", "무작위 다시 뽑기")); quickReplies(b, listOf("다시 뽑아줘")); return }
            }
            Calc.dateReply(t)?.let { localReply(room, t, it, listOf("질문 받음", "날짜 계산 → 앱이 정확히 계산")); return }
            Calc.unitReply(t)?.let { localReply(room, t, it, listOf("질문 받음", "단위 바꾸기 → 앱이 정확히 계산")); return }
            Calc.calcReply(t)?.let { localReply(room, t, it, listOf("질문 받음", "계산식 → 앱이 정확히 계산")); return }
            // 항공 기상 METAR (0.4.7): '청주공항 메타', 'RKSI METAR', METAR 글 붙여 넣기 → 한국어로 풀기
            if (Aviation.isMetar(t) && !Router.has(Router.REPEAT, t)) { asyncReply(t, "항공 기상(METAR) → 받아서 한국어로 풀기") { Aviation.reply(t) }; return }
            if (Weather.isWeather(t) && !Router.has(Router.REPEAT, t)) { weatherReply(t); return }
            if (Calc.isCurrency(t)) { asyncReply(t, "환율 → 기준 환율 받아서 계산") { Calc.currencyReply(t) }; return }
        }

        // 앱 열기 (유튜브 열어줘 등) — 못 찾으면 그냥 넘어감
        if (plain) PhoneTools.matchOpen(this, t)?.let { handleAct(t, it); return }

        // /검색, /브라우저, /스킬 같은 명령은 없앴다. 검색·브라우저·스킬은 나오가 스스로 판단해서 쓴다.
        var toBrain = t
        if (toBrain.isEmpty()) toBrain = if (file != null) "이 파일 내용을 정리해 줘." else "이 사진에 대해 설명해 줘."
        if (file != null) toBrain = "[첨부 파일: ${file.name}]\n${file.text}\n\n[요청]\n$toBrain"
        if (quote != null) toBrain = "[사용자가 가리킨 나오의 앞 답]\n${quote.take(1500)}\n\n[그 답에 대한 사용자 말]\n$toBrain"
        // 사진 → 시간표·가계부 (0.4.7): 두뇌가 표시로 쓰면 앱이 기록에 넣는다
        if (image != null && Router.has("시간표", t) && Router.has("넣어|추가|저장|등록|입력|옮겨|만들어", t))
            toBrain = "[요청: 사진 속 시간표의 수업을 하나도 빠짐없이 한 줄에 하나씩 [시간표+ 요일 시작-끝 과목 장소] 형식으로 써. 요일은 월화수목금토일 중 한 글자, 시각은 24시간제로 09:00처럼. 예: [시간표+ 월 09:00-10:15 정역학 공학관301]. 표시를 다 쓴 다음 몇 개를 읽었는지 한 줄로 말해.]\n" + toBrain
        else if (image != null && Router.has("영수증|가계부|결제|계산서", t) && Router.has("넣어|적어|추가|기록|저장|정리", t))
            toBrain = "[요청: 사진 속 영수증의 총 결제 금액과 가게 이름을 [가계부+ 금액원 가게이름] 형식으로 한 줄만 써. 예: [가계부+ 12500원 맘스터치]. 그다음 무엇을 적었는지 한 줄로 말해.]\n" + toBrain
        val shown = if (file != null) (t + "\n(파일: ${file.name})").trim() else if (quote != null) "↳ " + quote.replace(Regex("[#*`|>]"), "").replace(Regex("\\s+"), " ").trim().take(40) + "…\n" + t else t
        val format = Router.fileFormat(t)

        addUserBubble(shown, image = image)
        store.addMessage(room, Store.Msg(true, shown, image = image))
        updateStatus()
        val box = newAnswerBox()
        val proc = Proc(box)
        proc.add("질문 받음" + if (image != null) " (사진 1장)" else "")
        if (store.memoryCount() > 0 || store.skills.isNotEmpty())
            proc.add("참고: 기억 ${store.memoryCount()}개, 쓸 수 있는 스킬 ${store.skills.size}개")
        renderAnswer(box, "", waiting = true)

        if (file != null) proc.add("첨부 파일 읽음: ${file.name} (${file.text.length}자)")
        if (format != null) {
            box.setTag(R.id.nao_format, format); proc.add("답을 ${format.uppercase()} 파일로 만들기로 함")
            val kind = mapOf("pdf" to "PDF", "docx" to "워드", "xlsx" to "엑셀", "csv" to "CSV", "md" to "마크다운", "txt" to "텍스트")[format]
            toBrain += "\n\n(앱이 네 답을 $kind 파일로 바로 저장해 줄 거야. '복사해서 붙여넣어'나 '파일은 못 만들어' 같은 말은 하지 말고, 파일에 들어갈 내용만 잘 써." +
                (if (format == "xlsx" || format == "csv") " 내용은 꼭 마크다운 표 하나로 써." else "") + ")"
        }
        // 할 일 이야기면 진짜 할 일 목록을 같이 준다 (두뇌가 지어내지 않게)
        if (plain && (Router.has("할\\s*일|할일|투두|남은", t) || (lastTopic == "todo" && System.currentTimeMillis() - lastTopicTime < 10 * 60_000))) {
            val open = Todo.open(this)
            toBrain = "[사용자의 할 일 목록 (앱에 저장된 진짜 목록)]\n" + (if (open.isEmpty()) "(남은 할 일 없음)" else open.joinToString("\n") { "- " + it.text }) + "\n\n[사용자 말]\n" + toBrain
            proc.add("할 일 목록 ${open.size}개를 같이 줌")
        }
        // 내 기록을 두뇌에게 (0.4.7): 돈 고민엔 가계부, 계획 짜기엔 시간표·디데이
        if (plain) try {
            if (Router.has("돈|지출|소비|절약|아껴|아끼|예산|용돈|생활비|과소비|많이\\s*썼", t) && Life.ledger(this).isNotEmpty() && !Router.has("환율|주식|코인", t)) {
                toBrain = "[사용자의 가계부 (앱에 적힌 진짜 기록)]\n" + Life.summary(this, "이번 달", java.time.LocalDate.now(), table = false) + "\n\n[사용자 말]\n" + toBrain
                proc.add("가계부 기록을 같이 줌")
            }
            if (Router.has("공부\\s*계획|시험\\s*(계획|준비)|계획\\s*(짜|세워)|스케줄\\s*(짜|정리)|시간\\s*관리|일정\\s*짜", t)) {
                val cls = Life.classes(this)
                val dd = Life.soonDdays(this)
                if (cls.isNotEmpty() || dd.isNotEmpty()) {
                    val days = "월화수목금토일"
                    toBrain = "[사용자의 시간표·디데이 (앱 기록)]\n" + cls.joinToString("\n") { c -> "- ${days[(c.getLong("day") - 1).toInt()]} ${c.getLong("start") / 60}:${"%02d".format(c.getLong("start") % 60)} ${c.getString("name")}" } +
                        (if (dd.isNotEmpty()) "\n" + dd.joinToString("\n") { "- $it" } else "") + "\n\n[사용자 말]\n" + toBrain
                    proc.add("시간표 ${cls.size}개·디데이 ${dd.size}개를 같이 줌")
                }
            }
        } catch (_: Throwable) {}
        // 영어 글 쉽게 (0.4.7): 영어가 많거나 '해석해줘'면 한국어로 옮기고 어려운 단어 뜻도
        run {
            val latin = t.count { it in 'a'..'z' || it in 'A'..'Z' }
            val codey = t.count { it in "{};=<>" } > 4 || Router.has("코드|code|```|def |fun |class |import |function", t)
            if (!codey && ((latin >= 25 && latin > t.length * 0.5) || (Router.has("해석|번역|무슨\\s*뜻|뭐라는|뭐라고\\s*(써|적|하|되)", t) && (latin >= 8 || image != null)))) {
                toBrain = "[요청: 영어를 한국어로 자연스럽게 옮겨 줘. 그다음 어려운 영어 단어 3~5개를 '- 단어: 뜻' 목록으로 짧게 알려 줘. 설명은 전부 한국어로.]\n" + toBrain
                proc.add("영어 글 → 한국어로 풀어 주기")
            }
        }
        // 클립보드 (복사한 글 요약·번역)
        if (plain && Router.has("클립보드|복사한\\s*(거|것|글|내용)|복사해\\s*둔", t)) {
            val clip = (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.take(6000)
            if (!clip.isNullOrBlank()) { toBrain = "[클립보드 내용]\n$clip\n\n[요청]\n$toBrain"; proc.add("클립보드 글 ${clip.length}자 읽음") }
            else proc.add("클립보드가 비어 있음")
        }
        val url = Router.urlIn(t)
        val run = {
            when {
                !plain -> ask(toBrain, box, image)
                Router.wantsBriefing(t) -> { proc.add("스스로 판단: 브리핑"); briefingNow(toBrain, box) }
                NotiListener.wants(t) -> { proc.add("스스로 판단: 받은 알림 정리"); notiThenAsk(t, toBrain, box) }
                Router.wantsPastChat(t) -> { proc.add("스스로 판단: 예전 대화에서 찾아봐야 함"); pastChatThenAsk(t, toBrain, box) }
                Router.wantsFetch(t) && url != null -> { proc.add("스스로 판단: 링크를 읽어야 함"); fetchThenAsk(url, toBrain, box) }
                Router.needsBrowser(t) -> { proc.add("스스로 판단: 웹사이트에서 직접 해야 하는 일 → 브라우저"); browserTask(t, box) }
                Router.needsResearch(t) -> { proc.add("스스로 판단: 여러 자료를 모아 조사해야 함"); researchThenAsk(t, toBrain, box) }
                Router.needsSearch(t) || Router.has("근처|주변", t) && Router.has("맛집|카페|병원|약국|편의점|가볼|갈 ?만한|추천", t) -> {
                    proc.add("스스로 판단: 최신 정보라 웹에서 찾아봐야 함")
                    var q = Router.searchQuery(t)
                    // '근처 맛집'은 지금 있는 동네 이름을 붙여서 찾는다
                    if (Router.has("근처|주변|여기", q)) Weather.here(this)?.let { pl -> if (pl.name != "지금 있는 곳") { q = q.replace(Regex("(내\\s*)?(근처|주변|여기)"), pl.name + " "); proc.add("지금 위치: ${pl.name}") } }
                    webThenAsk(q, toBrain, box, image)
                }
                else -> ask(toBrain, box, image)
            }
        }
        if (NaoBrain.state != NaoBrain.State.READY) {
            // 두뇌가 아직 깨는 중이면 기다렸다가 실행한다
            proc.status("두뇌가 깨는 중이라 기다리는 중")
            proc.add("두뇌 깨는 중… 기다림")
            pendingRun = run
            if (NaoBrain.state == NaoBrain.State.ERROR || NaoBrain.state == NaoBrain.State.EMPTY) startBrain()
            refreshButtons()
            return
        }
        ensureBrain(room.messages.dropLast(1)) { run() }
    }

    // ═════════════════════════ 루틴 (0.4.7) ═════════════════════════
    // '루틴 만들어: 잘게 = 방해 금지 켜줘, 밝기 10%로, 내일 7시 알람' → '잘게'라고 하면 차례대로 한다.
    // 단계마다 보통 말처럼 보내서, 앱이 하는 일은 앱이, 나머지는 두뇌가 한다.

    private val routinePrefs get() = getSharedPreferences("nao_routines", MODE_PRIVATE)
    private fun routineNames(): List<String> = (routinePrefs.getString("names", "") ?: "").split("\n").filter { it.isNotBlank() }
    private fun routineSteps(n: String): List<String> = (routinePrefs.getString("r_$n", "") ?: "").split("\n").filter { it.isNotBlank() }
    private fun routineKey(s: String) = s.replace(Regex("[\\s.!~?'\"“”‘’]"), "")
    private val routineQueue = ArrayDeque<String>()

    private fun runRoutineQueue() {
        if (routineQueue.isEmpty()) return
        if (NaoBrain.busy || agentRunning || pendingRun != null) { ui.postDelayed({ runRoutineQueue() }, 500); return }
        val step = routineQueue.removeFirst()
        input.setText(step); onSendOrStop()
        if (routineQueue.isNotEmpty()) ui.postDelayed({ runRoutineQueue() }, 1200)
    }

    private fun routineCmd(room: Store.Room, t: String): Boolean {
        val names = routineNames()
        // 만들기
        val mk = Regex("^루틴\\s*(?:만들어\\s*줘?|만들기|추가해?\\s*줘?|저장해?\\s*줘?|등록해?\\s*줘?)?\\s*[:：]?\\s*['\"“‘]?([^=:：→'\"“”‘’]{1,15}?)['\"”’]?\\s*(?:=|→|->|[:：])\\s*(.+)$", RegexOption.DOT_MATCHES_ALL).find(t.trim())
            ?: Regex("^['\"“‘]?([^=:：→'\"“”‘’]{1,15}?)['\"”’]?\\s*루틴\\s*(?:만들어\\s*줘?|추가해?\\s*줘?|저장해?\\s*줘?)?\\s*(?:=|→|->|[:：])\\s*(.+)$", RegexOption.DOT_MATCHES_ALL).find(t.trim())
        // 자연어: '루틴 만들어줘 내가 잔다고 하면 방해금지 모드랑 밝기 10퍼로'
        val nat = if (mk == null && Router.has("루틴", t)) Regex("(?:루틴\\s*(?:만들어\\s*줘?|만들기|추가해?\\s*줘?)?\\s*[:：,]?\\s*)?(?:내가|나\\s*)?\\s*['\"“‘]?([가-힣A-Za-z0-9 ]{1,12}?)['\"”’]?\\s*(?:이?라고|다고|라구|라고만)?\\s*(?:하면|말하면|그러면)\\s*(.+)$").find(t.trim()) else null
        if (nat != null) {
            var name = nat.groupValues[1].trim().replace(Regex("^(루틴\\s*(만들어\\s*줘?|만들기)?|내가|나)\\s*"), "").trim()
            name = name.replace(Regex("^(잔다|잔|잘게|자러\\s*간다|잘래|잘께)$"), "잘게").ifEmpty { "잘게" }
            val steps = nat.groupValues[2].replace(Regex("(하는|되는|줄이는|켜는|바꾸는)?\\s*(걸로|걸루|거로|것으로|식으로)\\s*(해\\s*줘|만들어\\s*줘?)?\\s*[.!~]*$|(해\\s*줘|만들어\\s*줘)[.!~]*$"), "")
                .split(Regex("\\s*(?:,|，|랑|이랑|하고|그리고|그\\s*다음에?|다음에|;|(?<=[주하켜꺼])고\\s)\\s*")).map { it.trim() }.filter { it.isNotEmpty() }
                .map { s -> if (Router.has("켜|꺼|끄|줄여|올려|낮춰|키워|해|알람|타이머|로$|으로$|%|퍼$|뭐|알려", s)) s else "$s 켜줘" }.take(10)
            if (steps.isNotEmpty()) {
                val all = (names.filter { routineKey(it) != routineKey(name) } + name).joinToString("\n")
                routinePrefs.edit().putString("names", all).putString("r_$name", steps.joinToString("\n")).apply()
                localReply(room, t, "루틴 **$name** 만들었어. '$name'(또는 '잔다', '자러 간다')라고 하면 이 순서대로 할게.\n" +
                    steps.mapIndexed { i, s -> "${i + 1}. $s" }.joinToString("\n") + "\n\n고치려면 다시 만들면 되고, 지우려면 '$name 루틴 지워'.", listOf("질문 받음", "루틴 저장 (${steps.size}단계)"))
                return true
            }
        }
        if (mk != null) {
            val name = mk.groupValues[1].trim()
            val steps = mk.groupValues[2].split(Regex("\\s*(?:,|，|\\n|;|→|->|그리고|그\\s*다음에?|다음에)\\s*")).map { it.trim().trim('.') }
                .filter { it.isNotEmpty() && routineKey(it) != routineKey(name) && names.none { n -> routineKey(n) == routineKey(it) } }.take(10)
            if (name.isEmpty() || steps.isEmpty()) return false
            val all = (names.filter { routineKey(it) != routineKey(name) } + name).joinToString("\n")
            routinePrefs.edit().putString("names", all).putString("r_$name", steps.joinToString("\n")).apply()
            localReply(room, t, "루틴 **$name**${Calc.eun(name).let { if (it == "은") "을" else "를" }} 만들었어. '$name' 한마디면 이 순서대로 할게.\n" +
                steps.mapIndexed { i, s -> "${i + 1}. $s" }.joinToString("\n") + "\n\n지우려면 '$name 루틴 지워'.", listOf("질문 받음", "루틴 저장 (${steps.size}단계)"))
            return true
        }
        if (Router.has("루틴", t)) {
            if (Router.has("목록|보여|뭐\\s*있|알려|확인", t) && names.none { t.contains(it) }) {
                val reply = if (names.isEmpty()) "아직 루틴이 없어.\n예: '루틴 만들어: 잘게 = 방해 금지 켜줘, 밝기 10%로, 내일 7시 알람'"
                    else "루틴 ${names.size}개야.\n" + names.joinToString("\n") { n -> "- **$n**: " + routineSteps(n).joinToString(" → ") }
                localReply(room, t, reply, listOf("질문 받음", "루틴 목록")); return true
            }
            names.firstOrNull { t.contains(it) }?.let { n ->
                if (Router.has("지워|삭제|없애", t)) {
                    routinePrefs.edit().putString("names", names.filter { it != n }.joinToString("\n")).remove("r_$n").apply()
                    localReply(room, t, "루틴 '$n'을 지웠어.", listOf("질문 받음", "루틴 지우기")); return true
                }
            }
        }
        // 실행: 이름만 말하거나 'X 루틴 실행'
        val tk = routineKey(t.replace(Regex("^(나|이제|그럼)\\s*"), "")).replace(Regex("^(잔다|자러간다|잘래|자야겠다|잘께)$"), "잘게")
        val hit = names.firstOrNull { routineKey(it) == routineKey(t) || routineKey(it) == tk }
            ?: names.firstOrNull { n -> Router.has("루틴", t) && t.contains(n) && Router.has("실행|시작|해\\s*줘|돌려|켜", t) }
            ?: return false
        val steps = routineSteps(hit)
        if (steps.isEmpty()) return false
        localReply(room, t, "루틴 **$hit** 시작할게 (${steps.size}단계).\n" + steps.mapIndexed { i, s -> "${i + 1}. $s" }.joinToString("\n"), listOf("질문 받음", "루틴 '$hit' 실행"))
        routineQueue.clear(); routineQueue.addAll(steps)
        ui.postDelayed({ runRoutineQueue() }, 900)
        return true
    }

    /** 두뇌 없이 앱이 바로 대답하는 경우 (기억 명령 등) */
    private fun localReply(room: Store.Room, userText: String, reply: String, steps: List<String> = emptyList()): LinearLayout {
        addUserBubble(userText)
        store.addMessage(room, Store.Msg(true, userText))
        val box = newAnswerBox()
        if (steps.isNotEmpty()) Proc(box).apply { steps.forEach { add(it) }; finish() }
        renderAnswer(box, reply, done = true)
        store.addMessage(room, Store.Msg(false, reply, steps = (box.tag as? Proc)?.steps?.toList() ?: emptyList()))
        noteLocal(userText, reply)
        updateStatus()
        refreshButtons()
        speakIfVoice(reply)
        return box
    }

    private fun flushPending() {
        val run = pendingRun ?: return
        pendingRun = null
        // 대화가 새로 열려야 하면 연 다음 실행 (기다리던 말은 빼고 들려줌)
        ensureBrain(store.current.messages.dropLast(1)) { run() }
    }

    /** 대화방 대화가 아닌 상태(브라우저 조종 뒤 등)면 대화방 기록으로 다시 연 뒤 실행 */
    private fun withRoomConversation(then: () -> Unit) = ensureBrain(store.current.messages.dropLast(1), then)

    // ═════════════════════════ 두뇌에게 묻기 ═════════════════════════

    /**
     * 나오에게 묻는다. 나오가 첫 줄에 [검색: …] 이나 [브라우저: …] 를 쓰면
     * 그 자리에서 멈추고 앱이 도구를 쓴 뒤 다시 묻는다 (스스로 판단).
     * depth: 도구를 쓴 뒤의 두 번째 질문이면 1 (도구를 또 쓰지 않게)
     */
    private fun ask(t: String, box: LinearLayout, image: String? = null,
                    sources: List<WebSearch.Source> = emptyList(), depth: Int = 0) {
        val room = store.current
        val proc = procOf(box)
        val raw = StringBuilder()
        var lastDraw = 0L
        var tool: Pair<String, String>? = null
        val started = System.currentTimeMillis()
        // 사진을 못 보는 상태면 글만 보낸다
        val img = if (image != null && NaoBrain.vision) image else null
        if (image != null) proc.add(if (img != null) "사진 보는 중" else "사진 기능이 꺼져 있어 글만 보냄")
        lastLocalKind = null
        val recent = if (localLog.isNotEmpty()) "[바로 앞에 앱이 나오 대신 처리한 대화 — 네가 한 말로 알고 이어서 대화해]\n" + localLog.joinToString("\n") + "\n\n[지금 사용자 말]\n" else ""
        localLog.clear()
        val text = Router.nowLine() + "\n" + recent + (if (image != null && img == null) "$t\n\n(사용자가 사진을 보냈지만 지금은 사진을 볼 수 없어. 그렇다고 솔직하게 말해.)" else t)
        // 출처 번호([1])나 출처 줄은 답에서 지운다 (출처는 '과정 보기'에만 남김)
        fun noCites(s: String): String {
            if (sources.isEmpty()) return s
            // 코드 상자(```) 안은 건드리지 않는다 (arr[1] 같은 코드 보호)
            val noTail = s.replace(Regex("(?m)^\\s*(출처|참고 자료)\\s*([:：].*)?$(\\n.*)*\\z"), "")
            return noTail.split("```").mapIndexed { i, part ->
                if (i % 2 == 1) part
                else part.replace(Regex("(?<![A-Za-z0-9_\\]])[ \\t]?\\[\\s*\\d+(\\s*[,，]\\s*\\d+)*\\s*\\]"), "")
            }.joinToString("```").trimEnd()
        }
        proc.status(if (depth == 0) "생각 중" else "자료를 보고 답 쓰는 중")

        fun finish(full: String, ok: Boolean) {
            // 기억 표시를 찾아 적용하고, 화면과 기록에서는 숨긴다
            val ops = memTag.findAll(full).map { Triple(it.groupValues[1][0], it.groupValues[2].trim(), it.groupValues[3].trim()) }.toList()
            val shown = noCites(hideTags(TextFilter.clean(full))).trim()
            val changed = store.applyMemoryOps(ops.take(2))
            changed.forEach { proc.add(it) }
            // 사진에서 읽은 시간표·영수증을 앱 기록에 넣는다
            var lifeNote = ""
            lifeTag.findAll(full).map { it.groupValues[1] to it.groupValues[2].trim() }.toList().take(30).let { tags ->
                var tt = 0; var led = 0
                tags.forEach { (k, v) ->
                    val r = try { if (k == "시간표") Life.timetableHandle(this, "시간표 추가: $v") else Life.ledgerHandle(this, "가계부 $v 썼어") } catch (_: Throwable) { null }
                    if (r != null && r.startsWith("시간표에")) tt++
                    if (r != null && r.startsWith("가계부에")) led++
                }
                if (tt > 0) { proc.add("사진 속 시간표 ${tt}개를 시간표에 넣음"); lifeNote += "\n\n시간표에 수업 ${tt}개를 넣었어. '시간표 보여줘'로 확인하고, 틀린 건 번호로 지워 줘." }
                if (led > 0) { proc.add("영수증을 가계부에 ${led}건 적음"); lifeNote += "\n\n가계부에 ${led}건 적었어. '가계부 보여줘'로 확인해 줘." }
                if (tt > 0 || led > 0) refreshPanel()
            }
            proc.add("답 완성 (${(System.currentTimeMillis() - started) / 100 / 10.0}초)")
            proc.finish()
            if (shown.isEmpty() && changed.isNotEmpty()) {
                // 나오가 기억 표시만 쓰고 말을 안 했을 때: 짧게 대답을 채운다
                val reply = if (ops.any { it.first == '-' }) "알겠어, 잊을게." else "알겠어, 기억해 둘게."
                renderAnswer(box, reply, done = true)
                store.addMessage(room, Store.Msg(false, reply, steps = proc.steps.toList()))
            } else if (shown.isEmpty()) {
                renderAnswer(box, if (ok) "(대답이 멈췄어)" else "문제가 생겼어. 한 번 더 말해 줘.", done = true)
            } else {
                val finalText = stripRunClaims(shown) + lifeNote
                if (finalText != shown) proc.add("코드 결과를 짐작한 문장은 뺌 (앱이 실제로 실행해서 보여 줌)")
                renderAnswer(box, finalText, done = true, autoRun = true)
                store.addMessage(room, Store.Msg(false, finalText, steps = proc.steps.toList()))
                (box.getTag(R.id.nao_format) as? String)?.let { f -> saveAnswer(f, finalText, box) }
                speakIfVoice(finalText)
            }
            if (changed.isNotEmpty()) {
                updateStatus()
                val content = box.findViewWithTag<LinearLayout>("content")
                content.addView(LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    background = rounded(BLUE_SOFT, 12)
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                    addView(icon(R.drawable.ic_memory, BLUE, 16))
                    addView(text(changed.joinToString("\n"), 13f, BLUE, fSemi, 1.3f),
                        LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = dp(8) })
                    pressable { memoryManager() }
                }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(6) })
            }
            scrollToBottom()
            refreshButtons()
            if (shown.isNotEmpty()) notifyIfAway("나오가 답했어", shown)
        }

        /** 나오가 도구를 쓰겠다고 했을 때: 멈춘 답이 끝나면 도구 실행 */
        fun runTool(kind: String, arg: String) {
            if (kind == "검색") {
                proc.add("스스로 판단: 웹에서 찾아봐야 함 → '$arg'")
                webThenAsk(arg, t, box, image)
            } else {
                proc.add("스스로 판단: 웹사이트에서 직접 해야 함 → '$arg'")
                browserTask(arg, box)
            }
        }

        NaoBrain.send(
            text, img,
            onChunk = { piece ->
                raw.append(piece)
                // 첫 부분에 도구 표시가 나오면 바로 멈추고 도구를 쓴다
                if (depth == 0 && tool == null) {
                    toolTag.find(raw)?.let { m ->
                        tool = m.groupValues[1] to m.groupValues[2].trim()
                        ui.post { NaoBrain.stop() }
                        return@send
                    }
                }
                if (tool != null) return@send
                val now = System.currentTimeMillis()
                if (now - lastDraw > 120) {  // 너무 자주 다시 그리지 않게
                    lastDraw = now
                    val shown = noCites(hideTags(TextFilter.clean(raw.toString()))).trimStart()
                    if (shown.isNotEmpty()) ui.post {
                        if (proc.status != "답 쓰는 중") proc.status("답 쓰는 중")
                        renderAnswer(box, shown); scrollToBottom()
                    }
                }
            },
            whenDone = {
                val full = raw.toString()
                ui.post { tool?.let { (k, a) -> runTool(k, a) } ?: finish(full, true) }
            },
            whenError = { msg ->
                val full = raw.toString()
                ui.post {
                    val tl = tool
                    when {
                        tl != null -> runTool(tl.first, tl.second)
                        full.isBlank() -> {
                            proc.add("오류: $msg"); proc.finish()
                            renderAnswer(box, "문제가 생겨서 대화를 다시 정리할게. 한 번 더 말해 줘.\n($msg)", done = true)
                            // 대화가 너무 길어진 경우 등: 최근 대화만 들고 다시 연다
                            val p = promptFor(room)
                            NaoBrain.reset(p, NaoBrain.trim(room.messages, 8), keyFor(room, p)) { ui.post { refreshButtons() } }
                            refreshButtons()
                        }
                        else -> finish(full, false)
                    }
                }
            },
        )
        refreshButtons()
    }

    // ═════════════════════════ 웹 검색 ═════════════════════════

    /** 웹에서 자료를 찾고 읽은 뒤, 그 자료를 붙여서 나오에게 다시 묻는다 */
    private fun webThenAsk(query: String, toBrain: String, box: LinearLayout, image: String?) {
        val proc = procOf(box)
        NaoBrain.markBusy(true); refreshButtons()
        proc.status("웹에서 찾는 중")
        proc.add("웹 검색: '$query'")
        Thread {
            val found = WebSearch.search(query, 6)
            val top = found.take(3)
            proc.add(if (found.isEmpty()) "검색 결과 없음" else "결과 ${found.size}개 찾음, 위 ${top.size}개 읽기")
            if (top.isNotEmpty()) {
                proc.status("자료 읽는 중")
                WebSearch.readPages(top, 1500) { n -> proc.add("읽음: ${top[n - 1].title}\n   ${top[n - 1].url}") }
            }
            val prompt = if (top.isEmpty())
                "$toBrain\n\n(앱이 웹 검색을 했지만 자료를 찾지 못했어. 이번엔 도구 표시를 쓰지 말고, 아는 만큼만 답하고 최신 정보는 확실하지 않다고 말해.)"
            else buildString {
                append("[웹에서 찾은 자료]\n")
                top.forEachIndexed { i, s ->
                    append("자료 ").append(i + 1).append(": ").append(s.title).append("\n")
                    append(s.text.ifBlank { s.snippet }).append("\n\n")
                }
                append("[질문]\n").append(toBrain).append("\n\n")
                append("위 자료를 바탕으로 한국어로 자연스럽게 답해. 자료 번호, 출처, 사이트 이름 목록, 주소(URL)는 쓰지 마. ")
                append("자료에 없는 내용은 지어내지 말고 모른다고 해. 이번엔 [검색]이나 [브라우저] 표시를 쓰지 마.")
            }
            ui.post {
                NaoBrain.markBusy(false)
                withRoomConversation { ask(prompt, box, image, top, depth = 1) }
            }
        }.start()
    }

    // ═════════════════════════ 브라우저 (나오가 직접 조작) ═════════════════════════

    private val AGENT_MAX_STEPS = 12
    // 누르기 전에 꼭 물어보는 버튼 (로그인은 이제 해도 됨)
    private val riskyWords = Regex("결제|구매|주문하기|송금|이체|삭제|탈퇴|pay|buy|checkout|delete", RegexOption.IGNORE_CASE)
    /** 나오가 사용자에게 넘겨 준 일(비밀번호 입력 등)이 끝나면 부를 것 */
    private var handoffContinue: (() -> Unit)? = null
    private lateinit var handoffBar: LinearLayout
    private lateinit var handoffText: TextView
    private var browserBig = false
    private lateinit var handoffBtn: TextView
    private var handoffAction: () -> Unit = { resumeFromHandoff() }

    private val AGENT_PROMPT = """너는 나오의 브라우저 조종 담당이다. 목표를 이루려고 앱 안 브라우저를 한 번에 한 동작씩 움직인다.
반드시 아래 형식 중 딱 한 줄만 쓴다. 다른 말은 쓰지 않는다.
열기: 주소
누르기: 번호
입력: 번호 | 넣을 글
엔터: 번호
스크롤
뒤로
직접: 사용자에게 부탁할 일 (비밀번호 넣기, 본인 인증, 자동입력 방지 문자처럼 사람이 해야 하는 것)
끝: 사용자에게 알려줄 결과 (한국어 반말, 2~5문장, 찾은 내용을 구체적으로)
규칙:
- 검색이 필요하면 열기: https://m.search.naver.com/search.naver?query=검색어 처럼 연다. 구글이 필요하면 열기: https://www.google.com/search?q=검색어
- 로그인 주소: 네이버는 열기: https://nid.naver.com/nidlogin.login , 구글은 열기: https://accounts.google.com
- 로그인할 때 아이디가 목표에 없으면 아이디와 비밀번호 모두 직접: 으로 사용자에게 부탁한다. 이미 로그인된 화면이면 바로 끝: 으로 알린다.
- OTP, 일회용 번호로 로그인하는 버튼은 누르지 않는다. 2단계 인증은 사용자가 폰에서 승인한다.
- 지금까지 한 일에 '사용자가 중간에 말함'이 있으면 그 말을 가장 먼저 따른다.
- 지금까지 한 일에 '로그인 완료'나 '로그인은 이미 끝났음'이 있으면 로그인을 다시 하지 않고 목표의 다음 일로 넘어간다.
- 원하는 정보가 페이지 글에 이미 있으면 더 돌아다니지 말고 바로 끝: 으로 그 내용을 구체적으로 알려 준다.
- 번호는 '누를 수 있는 것' 목록의 번호만 쓴다.
- 로그인은 해도 된다. 이미 로그인돼 있으면 그대로 쓴다. 아이디는 목표에 적혀 있을 때만 입력한다.
- 비밀번호칸에는 절대 입력하지 않는다. 비밀번호, 본인 인증, 자동입력 방지 문자가 나오면 직접: 으로 사용자에게 부탁한다.
- 결제, 구매, 송금, 삭제는 하지 않는다. 그런 단계가 오면 끝: 으로 사용자가 직접 하라고 알린다.
- 같은 동작을 반복하지 않는다. 목표를 이뤘거나 더 할 게 없으면 바로 끝: 을 쓴다."""

    private val readPageJs = """(function(){
var out=[];var n=0;
document.querySelectorAll('[data-nao-id]').forEach(function(e){e.removeAttribute('data-nao-id')});
var els=document.querySelectorAll('a[href],button,input,textarea,select,[role=button],[onclick]');
for(var i=0;i<els.length&&out.length<40;i++){var e=els[i];
 var r=e.getBoundingClientRect(); if(r.width<2||r.height<2) continue;
 var st=getComputedStyle(e); if(st.visibility=='hidden'||st.display=='none') continue;
 var type=(e.type||'').toLowerCase(); if(type=='hidden') continue;
 var pw=(type=='password');
 var label=(e.innerText||(pw?'':e.value)||e.placeholder||e.getAttribute('aria-label')||e.title||'').trim().replace(/\s+/g,' ').slice(0,60);
 if(!label&&e.tagName=='A'){var im=e.querySelector('img'); if(im) label=(im.alt||'').trim();}
 var isIn=(e.tagName=='INPUT'||e.tagName=='TEXTAREA');
 if(!label&&!isIn) continue;
 n++; e.setAttribute('data-nao-id',n);
 var k=e.tagName=='A'?'링크':pw?'비밀번호칸':isIn?'입력칸':e.tagName=='SELECT'?'선택':'버튼';
 out.push({id:n,k:k,t:label||(e.name||'')});
}
var txt=(document.body?document.body.innerText:'').replace(/[ \t]+/g,' ').replace(/\n\s*\n+/g,'\n').slice(0,2500);
return JSON.stringify({title:document.title||'',url:location.href,items:out,text:txt});
})()"""

    private fun buildBrowserPanel() {
        browserPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(BG, 20, LINE)
            elevation = dp(12).toFloat()
            clipToOutline = true
            visibility = View.INVISIBLE
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(8), dp(10))
            setBackgroundColor(SURFACE)
        }
        head.addView(icon(R.drawable.ic_globe, BLUE, 18))
        browserTitle = text("나오의 브라우저", 13f, TEXT, fSemi).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        head.addView(browserTitle, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = dp(8) })
        head.addView(text("뒤로", 13f, SUB, fSemi).apply {
            setPadding(dp(8), dp(4), dp(8), dp(4))
            pressable { webView?.let { if (it.canGoBack()) it.goBack() } }
        })
        head.addView(text("크게", 13f, SUB, fSemi).apply {
            setPadding(dp(8), dp(4), dp(8), dp(4))
            pressable { setBrowserBig(!browserBig); this.text = if (browserBig) "작게" else "크게" }
        })
        head.addView(text("닫기", 13f, BLUE, fSemi).apply {
            setPadding(dp(8), dp(4), dp(10), dp(4))
            pressable {
                android.webkit.CookieManager.getInstance().flush()
                hideBrowser()  // 창만 닫는다. 나오는 하던 일을 계속함
            }
        })
        browserPanel.addView(head)
        // 나오가 사용자에게 넘겨 줄 때 (비밀번호 등): 안내 + 계속 버튼
        handoffBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(BLUE_SOFT)
            setPadding(dp(14), dp(10), dp(10), dp(10))
            visibility = View.GONE
        }
        handoffText = text("", 13f, TEXT, fSemi, 1.3f)
        handoffBar.addView(handoffText, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        handoffBtn = text("다 했어", 13f, Color.WHITE, fSemi).apply {
            background = rounded(BLUE, 10)
            setPadding(dp(12), dp(7), dp(12), dp(7))
            pressable { handoffAction() }
        }
        handoffBar.addView(handoffBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = dp(8) })
        browserPanel.addView(handoffBar)
        val h = (resources.displayMetrics.heightPixels * 0.42).toInt()
        // 대화 화면(body)이 아니라 맨 바깥(frame)에 붙인다. body는 화면을 바꿀 때 통째로 비워져서
        // 예전에는 브라우저 창이 떨어져 나가 안 보이고 눌리지도 않았다.
        frame.addView(browserPanel, FrameLayout.LayoutParams(MATCH_PARENT, h, Gravity.TOP).apply {
            setMargins(dp(8), dp(52), dp(8), 0)
        })
    }

    private fun setBrowserBig(big: Boolean) {
        browserBig = big
        val lp = browserPanel.layoutParams as FrameLayout.LayoutParams
        lp.height = if (big) MATCH_PARENT else (resources.displayMetrics.heightPixels * 0.42).toInt()
        lp.topMargin = if (big) dp(4) else dp(52)
        lp.bottomMargin = if (big) dp(4) else 0
        browserPanel.layoutParams = lp
    }

    private var browserBack: OnBackInvokedCallback? = null

    /** 브라우저 창 보이기 (뒤로 가기 = 브라우저 뒤로, 더 갈 곳 없으면 닫기) */
    private fun showBrowser() {
        browserPanel.visibility = View.VISIBLE
        browserPanel.bringToFront()
        if (Build.VERSION.SDK_INT >= 33 && browserBack == null) {
            browserBack = OnBackInvokedCallback {
                val wv = webView
                when {
                    !agentRunning && wv != null && wv.canGoBack() -> wv.goBack()
                    agentRunning -> hideBrowser()  // 나오가 쓰는 중이면 페이지를 건드리지 않고 창만 닫음
                    else -> hideBrowser()
                }
            }.also { onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, it) }
        }
    }

    private fun hideBrowser() {
        browserPanel.visibility = View.INVISIBLE
        hideKeyboard()
        android.webkit.CookieManager.getInstance().flush()
        if (Build.VERSION.SDK_INT >= 33) browserBack?.let { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) }
        browserBack = null
    }

    /** 목록에서 직접 여는 브라우저: 미리 로그인해 두면 나오가 그 상태로 쓴다 */
    private fun openBrowser() {
        showBrowser()
        setBrowserBig(true)
        val wv = ensureWebView()
        if (wv.url.isNullOrEmpty() || wv.url == "about:blank") wv.loadUrl("https://m.naver.com")
        browserTitle.text = "브라우저 · 여기서 로그인해 두면 나오가 그대로 써"
    }

    /** 사람이 해야 하는 일(비밀번호 등)을 사용자에게 넘긴다. 다 하면 then() */
    private fun handoff(what: String, box: LinearLayout, then: () -> Unit) {
        handoffText.text = "나오: $what\n브라우저에서 직접 하고 '다 했어'를 눌러 줘."
        handoffBtn.text = "다 했어"
        handoffAction = { resumeFromHandoff() }
        handoffBar.visibility = View.VISIBLE
        handoffContinue = then
        browserTitle.text = "너를 기다리는 중"
        sendBtn.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        notifyIfAway("나오가 부탁할 게 있어", what)
        // 페이지에 아이디·비밀번호 칸이 있는지 보고, 있으면 채팅에 입력 카드를 띄운다 (피클처럼)
        val wv = webView
        if (wv == null) { showAskCard(box, what, false, false, ""); return }
        wv.evaluateJavascript(loginFieldsJs) { res ->
            val o = try { org.json.JSONObject(org.json.JSONTokener(res).nextValue() as String) } catch (_: Throwable) { null }
            showAskCard(box, what, o?.optBoolean("u") == true, o?.optBoolean("p") == true, o?.optString("host") ?: "")
        }
    }

    private var askCard: View? = null
    private var lastLoginId: String? = null
    private var vaultCache: Triple<String, Pair<String, String>, Long>? = null

    /** 금고 열기 (2분 안에 같은 사이트면 다시 묻지 않음: 구글처럼 두 번 묻는 곳) */
    private fun vaultLogin(host: String, then: (Pair<String, String>?) -> Unit) {
        val c = vaultCache
        if (c != null && c.first == Vault.site(host) && System.currentTimeMillis() - c.third < 120_000) { then(c.second); return }
        Vault.unlock(this, host) { cred ->
            if (cred != null) vaultCache = Triple(Vault.site(host), cred, System.currentTimeMillis())
            then(cred)
        }
    }

    /** 페이지에서 로그인 칸(아이디, 비밀번호)을 찾아 표시해 둔다 */
    private val loginFieldsJs = """(function(){
function vis(e){var r=e.getBoundingClientRect();var s=getComputedStyle(e);return r.width>1&&r.height>1&&s.visibility!='hidden'&&s.display!='none';}
document.querySelectorAll('[data-nao-login]').forEach(function(e){e.removeAttribute('data-nao-login')});
var pw=[].slice.call(document.querySelectorAll('input[type=password]')).filter(vis)[0]||null;
var cand=[].slice.call(document.querySelectorAll('input[type=email],input[type=text],input[type=tel],input:not([type])')).filter(vis);
var user=null;
if(pw){for(var i=0;i<cand.length;i++){if((!pw.form||cand[i].form==pw.form)&&(cand[i].compareDocumentPosition(pw)&4))user=cand[i];}}
else{user=cand.filter(function(e){var a=((e.name||'')+' '+(e.id||'')+' '+(e.type||'')+' '+(e.autocomplete||'')+' '+(e.placeholder||'')+' '+(e.getAttribute('aria-label')||'')).toLowerCase();return /(^|[^a-z])(id|user|username|userid|email|mail|login|phone)([^a-z]|$)|아이디|이메일|전화/.test(a.replace(/[_\-]/g,' '));})[0]||null;}
if(user)user.setAttribute('data-nao-login','u');if(pw)pw.setAttribute('data-nao-login','p');
return JSON.stringify({u:!!user,p:!!pw,host:location.host});})()"""

    /** 채팅 안 부탁 카드. 로그인 칸이 있으면 아이디·비밀번호를 여기서 받아 페이지 칸에 바로 넣는다 (나오 두뇌는 내용을 못 봄) */
    private fun showAskCard(box: LinearLayout, what: String, hasUser: Boolean, hasPw: Boolean, host: String) {
        val extra = box.findViewWithTag<LinearLayout>("extra") ?: return
        removeAskCard()
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(CARD, 16, LINE)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        }
        val login = hasUser || hasPw
        card.addView(text(if (login) "로그인 정보가 필요해" else "나오가 부탁할 게 있어", 15f, TEXT, fBold))
        card.addView(text(what + if (host.isNotEmpty()) "\n$host" else "", 13f, SUB, line = 1.35f),
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) })
        if (login && host.isNotEmpty() && Vault.has(this, host)) {
            card.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = rounded(BLUE_SOFT, 12)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                addView(icon(R.drawable.ic_lock, BLUE, 18))
                addView(text("금고에 저장된 정보로 로그인", 14f, BLUE, fSemi), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = dp(8) })
                pressable {
                    vaultLogin(host) { cred ->
                        if (cred == null) { toast("금고를 열지 못했어요"); return@vaultLogin }
                        hideKeyboard(); removeAskCard()
                        procOf(box).add("금고 정보로 로그인 (나오는 내용을 몰라)")
                        afterLoginSubmit(box, hasPw) { done -> fillLogin(if (hasUser) cred.first else null, if (hasPw) cred.second else null, done) }
                    }
                }
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        }
        var idField: EditText? = null
        var pwField: EditText? = null
        if (hasUser) {
            idField = field("", "아이디 또는 이메일").apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                typeface = fRegular
                setOnClickListener { requestFocus(); (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showSoftInput(this, 0) }
            }
            card.addView(idField, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        }
        if (hasPw) {
            val pf = field("", "비밀번호").apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                typeface = fRegular
                setPadding(dp(14), dp(13), dp(48), dp(13))
                setOnClickListener { requestFocus(); (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showSoftInput(this, 0) }
            }
            pwField = pf
            // 눈 모양: 누르면 비밀번호 보이기/가리기
            var shown = false
            val eye = ImageView(this).apply {
                setImageDrawable(getDrawable(R.drawable.ic_eye_off)!!.mutate().apply { setTint(SUB) })
                setPadding(dp(12), dp(12), dp(12), dp(12))
                contentDescription = "비밀번호 보기"
                setOnClickListener {
                    shown = !shown
                    val sel = pf.selectionEnd
                    pf.inputType = InputType.TYPE_CLASS_TEXT or
                        (if (shown) InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else InputType.TYPE_TEXT_VARIATION_PASSWORD)
                    pf.typeface = fRegular
                    pf.setSelection(maxOf(0, minOf(sel, pf.text.length)))
                    setImageDrawable(getDrawable(if (shown) R.drawable.ic_eye else R.drawable.ic_eye_off)!!.mutate().apply { setTint(if (shown) BLUE else SUB) })
                    contentDescription = if (shown) "비밀번호 가리기" else "비밀번호 보기"
                }
            }
            val wrap = FrameLayout(this)
            wrap.addView(pf, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            wrap.addView(eye, FrameLayout.LayoutParams(dp(46), dp(46), Gravity.END or Gravity.CENTER_VERTICAL))
            card.addView(wrap, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        }
        if (login) card.addView(text("입력한 내용은 나오 두뇌에게 보이지 않아. 이 사이트 칸에 바로 들어가.", 12f, SUB, line = 1.35f),
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        val keep = android.widget.CheckBox(this).apply {
            text = "금고에 저장 (이 폰에만 암호화, 꺼낼 때 잠금 확인)"
            textSize = 12.5f; setTextColor(SUB); typeface = fRegular
            buttonTintList = android.content.res.ColorStateList.valueOf(BLUE)
            isChecked = prefs.getBoolean("vaultDefault", false)
        }
        if (login && host.isNotEmpty()) card.addView(keep, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) })
        val openBtn = pill("브라우저에서 직접", false) { showBrowser(); setBrowserBig(true) }
        val okBtn = if (login) pill("넣고 계속", true) {
            val u = idField?.text?.toString()
            val p = pwField?.text?.toString()
            idField?.setText(""); pwField?.setText("")
            // 금고 저장: 구글처럼 아이디·비밀번호를 따로 묻는 곳은 아이디를 잠깐 기억했다가 같이 저장
            if (!u.isNullOrEmpty()) lastLoginId = u
            if (keep.isChecked && host.isNotEmpty()) {
                prefs.edit().putBoolean("vaultDefault", true).apply()
                val id = u ?: lastLoginId
                if (!p.isNullOrEmpty() && !id.isNullOrEmpty()) { Vault.save(this, host, id, p); procOf(box).add("금고에 저장함 (${Vault.site(host)})") }
            }
            hideKeyboard()
            procOf(box).add("로그인 정보 넣음 (나오는 내용을 몰라)")
            removeAskCard()
            afterLoginSubmit(box, hasPw) { done -> fillLogin(u, p, done) }
        } else pill("다 했어", true) { resumeFromHandoff() }
        card.addView(buttonsRow(openBtn, okBtn), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })
        card.addView(text("그만하기", 13f, SUB, fSemi).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(10), 0, 0)
            pressable { stopAgent() }
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        extra.addView(card, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        askCard = card
        // 대화 목록은 평소 칸 누르기를 막아 두는데(입력창 초점 보호), 카드가 있는 동안만 풀어 준다
        chatList.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        chatScroll.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        fadeIn(card)
        scrollToBottom()
        (idField ?: pwField)?.let { f -> f.postDelayed({ f.requestFocus() }, 250) }
    }

    private fun removeAskCard() {
        askCard?.let { (it.parent as? ViewGroup)?.removeView(it) }
        askCard = null
        chatList.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        chatScroll.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
    }

    private var loginFails = 0
    private var loginDone = false
    /** 부탁이 끝났을 때 나오에게 남길 메모 (없으면 '사용자가 직접 함') */
    private var handoffNote: String? = null

    /** 로그인 정보를 넣은 뒤: 페이지가 넘어갈 때까지 기다렸다가 로그인이 됐는지 본다 */
    private fun afterLoginSubmit(box: LinearLayout, hadPw: Boolean, fill: (() -> Unit) -> Unit) {
        val wv = webView ?: return resumeFromHandoff()
        val before = wv.url
        procOf(box).status("로그인 정보 넣는 중")
        fill { startPolling(box, hadPw, wv, before) }
    }

    private fun startPolling(box: LinearLayout, hadPw: Boolean, wv: android.webkit.WebView, before: String?) {
        procOf(box).status("로그인 확인 중")
        val start = System.currentTimeMillis()
        val poll = object : Runnable {
            override fun run() {
                val waited = System.currentTimeMillis() - start
                if (wv.url != before || waited > 7000) waitLoad { check() } else ui.postDelayed(this, 300)
            }
            fun check() {
                val url = wv.url ?: ""
                val onLoginSite = Regex("login|signin|nid\\.|accounts\\.|auth|verify|challenge|2fa|otp", RegexOption.IGNORE_CASE).containsMatchIn(url)
                wv.evaluateJavascript(twoFaJs) { r2 ->
                    val f = try { org.json.JSONObject(org.json.JSONTokener(r2).nextValue() as String) } catch (_: Throwable) { null }
                    if (onLoginSite && f?.optBoolean("is") == true) {
                        procOf(box).add("2단계 인증 화면이 나옴")
                        show2faCard(box, f.optString("msg"), f.optBoolean("code"), f.optString("host"))
                    } else checkFields()
                }
            }
            fun checkFields() {
                wv.evaluateJavascript(loginFieldsJs) { res ->
                    val o = try { org.json.JSONObject(org.json.JSONTokener(res).nextValue() as String) } catch (_: Throwable) { null }
                    val u = o?.optBoolean("u") == true; val p = o?.optBoolean("p") == true
                    when {
                        // 로그인 칸이 사라짐 → 성공
                        !u && !p -> {
                            loginDone = true; loginFails = 0
                            procOf(box).add("로그인 된 것 같아")
                            handoffNote = "로그인 완료. 다시 로그인하지 말 것."
                            resumeFromHandoff()
                        }
                        // 아이디만 넣었는데 이제 비밀번호 칸이 나옴 (구글 등) → 비밀번호 카드 바로
                        !hadPw && p -> showAskCard(box, "이제 비밀번호를 넣어 줘.", false, true, o?.optString("host") ?: "")
                        // 비밀번호까지 넣었는데 또 로그인 칸 → 실패
                        else -> {
                            loginFails++
                            procOf(box).add("로그인이 안 된 것 같아 (${loginFails}번째)")
                            wv.evaluateJavascript("(document.body?document.body.innerText:'').replace(/\\s+/g,' ').slice(0,1500)") { t ->
                                val page = (try { org.json.JSONTokener(t).nextValue() as? String } catch (_: Throwable) { null }) ?: ""
                                val hint = Regex("[^.!?\\n]*(비밀번호|아이디|자동입력|올바르지|잘못|확인해|다시|incorrect|wrong|try again|captcha)[^.!?\\n]*")
                                    .find(page)?.value?.trim()?.take(80)
                                if (Regex("자동입력|보안문자|보안 문자|captcha|로봇이 아닙니다|not a robot", RegexOption.IGNORE_CASE).containsMatchIn(page)) {
                                    showAskCard(box, "자동입력 방지 문자가 떴어. '브라우저에서 직접'을 눌러서 그 문자를 넣고 로그인한 다음 '다 했어'를 눌러 줘.", false, false, o?.optString("host") ?: "")
                                } else if (loginFails >= 3) {
                                    showAskCard(box, "로그인이 계속 안 돼. '브라우저에서 직접'으로 확인해 줘." + (hint?.let { "\n사이트 안내: $it" } ?: ""), false, false, o?.optString("host") ?: "")
                                } else {
                                    showAskCard(box, "로그인이 안 된 것 같아. 다시 넣어 줘." + (hint?.let { "\n사이트 안내: $it" } ?: ""), u, p, o?.optString("host") ?: "")
                                }
                            }
                        }
                    }
                }
            }
        }
        ui.postDelayed(poll, 400)
    }

    /** 2단계 인증 화면인지, 인증번호 칸이 있는지 본다 */
    private val twoFaJs = """(function(){
var t=(document.body?document.body.innerText:'').slice(0,3000);
var is=/2단계|2차|인증번호|인증 번호|본인 확인|본인확인|승인|새로운 기기|새 기기|보안 코드|확인 코드|verify|verification|2-step|two-step|one-time|OTP/i.test(t);
var pwv=[].slice.call(document.querySelectorAll('input[type=password]')).some(function(e){var r=e.getBoundingClientRect();return r.width>1&&r.height>1;});
if(pwv)is=false;
document.querySelectorAll('[data-nao-login=c]').forEach(function(e){e.removeAttribute('data-nao-login')});
var code=[].slice.call(document.querySelectorAll('input')).filter(function(e){var r=e.getBoundingClientRect();if(r.width<2||r.height<2)return false;var ty=(e.type||'').toLowerCase();if(/hidden|password|checkbox|radio|submit|button/.test(ty))return false;var a=((e.name||'')+' '+(e.id||'')+' '+(e.autocomplete||'')+' '+(e.placeholder||'')+' '+(e.getAttribute('aria-label')||'')+' '+(e.inputMode||'')).toLowerCase();return /code|otp|pin|auth|verif|token|numeric|one-time|인증|코드|번호/.test(a)||ty=='tel'||ty=='number';})[0]||null;
if(code)code.setAttribute('data-nao-login','c');
var m=t.match(/[^.!?\n]*(2단계|인증|승인|verify|code|코드)[^.!?\n]*/i);
return JSON.stringify({is:is,code:!!code,msg:m?m[0].trim().slice(0,90):'',host:location.host});})()"""

    /** 2단계 인증 카드: 인증번호 칸이 있으면 번호를 받아 넣고, 없으면 폰에서 승인한 뒤 '승인했어' */
    /**
     * 2단계 인증 카드. 먼저 '폰에서 승인'을 기다리고(승인되면 저절로 넘어감),
     * 사용자가 'OTP로 할게'를 고를 때만 페이지를 OTP 화면으로 바꾸고 번호 칸을 보여 준다.
     */
    private fun show2faCard(box: LinearLayout, msg: String, hasCode: Boolean, host: String, otpMode: Boolean = false) {
        val extra = box.findViewWithTag<LinearLayout>("extra") ?: return
        removeAskCard()
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(CARD, 16, LINE)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        card.addView(text("2단계 인증이 필요해", 15f, TEXT, fBold))
        val guide = if (!otpMode) "휴대폰 알림에서 로그인을 승인해 줘. 승인하면 나오가 알아서 다음으로 넘어가."
            else "OTP 앱이나 문자로 받은 번호를 넣어 줘."
        card.addView(text(guide + (if (otpMode && msg.isNotBlank()) "\n사이트 안내: $msg" else "") + (if (host.isNotEmpty()) "\n$host" else ""), 13f, SUB, line = 1.35f),
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) })
        var codeField: EditText? = null
        if (!otpMode) {
            // 승인 기다리는 중 표시
            card.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(thinking())
                addView(text("폰 승인 기다리는 중", 13f, BLUE, fSemi), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = dp(8) })
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
            val otpBtn = pill("OTP로 할게", false) {
                procOf(box).add("OTP로 하기로 함")
                removeAskCard()
                // 페이지에서 OTP 쪽으로 바꾸는 버튼을 누른 뒤 번호 칸을 찾는다
                webView?.evaluateJavascript("""(function(){var b=[].slice.call(document.querySelectorAll('a,button,[role=button],label,li,span')).filter(function(e){var r=e.getBoundingClientRect();return r.width>1&&r.height>1&&/OTP|일회용/i.test(e.innerText||'');})[0];if(b){b.click();return 'ok';}return 'no';})()""") {
                    ui.postDelayed({
                        webView?.evaluateJavascript(twoFaJs) { r2 ->
                            val f = try { org.json.JSONObject(org.json.JSONTokener(r2).nextValue() as String) } catch (_: Throwable) { null }
                            show2faCard(box, f?.optString("msg") ?: "", true, f?.optString("host") ?: host, otpMode = true)
                        }
                    }, 1500)
                }
            }
            val okBtn = pill("승인했어", true) {
                removeAskCard()
                procOf(box).add("폰에서 승인했다고 함")
                afterLoginSubmit(box, true) { done -> done() }
            }
            card.addView(buttonsRow(otpBtn, okBtn), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })
        } else {
            codeField = field("", "OTP·인증번호").apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                typeface = fRegular
                setOnClickListener { requestFocus(); (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showSoftInput(this, 0) }
            }
            card.addView(codeField, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
            val backBtn = pill("폰 승인으로", false) { show2faCard(box, msg, hasCode, host, otpMode = false) }
            val okBtn = pill("넣고 계속", true) {
                val c = codeField?.text?.toString()
                codeField?.setText("")
                hideKeyboard()
                removeAskCard()
                procOf(box).add("인증번호 넣음")
                afterLoginSubmit(box, true) { done -> if (!c.isNullOrEmpty()) typeAndSubmit(listOf("[data-nao-login=c]" to c), done) else done() }
            }
            card.addView(buttonsRow(backBtn, okBtn), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })
        }
        card.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            addView(text("브라우저에서 직접", 13f, SUB, fSemi).apply { setPadding(dp(10), dp(10), dp(10), 0); pressable { showBrowser(); setBrowserBig(true) } })
            addView(text("그만하기", 13f, SUB, fSemi).apply { setPadding(dp(10), dp(10), dp(10), 0); pressable { stopAgent() } })
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        extra.addView(card, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        askCard = card
        chatList.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        chatScroll.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        sendBtn.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        fadeIn(card)
        scrollToBottom()
        if (otpMode) { codeField?.let { f -> f.postDelayed({ f.requestFocus() }, 250) }; return }
        // 폰 승인 기다리기: 페이지가 넘어가거나 인증 화면이 사라지면 알아서 이어 감
        val wv = webView
        val startUrl = wv?.url
        val watch = object : Runnable {
            override fun run() {
                if (askCard !== card || wv == null) return  // 카드가 이미 닫힘 (OTP로 바꿈 등)
                if (pageLoading) { ui.postDelayed(this, 1500); return }
                if (wv.url != startUrl) { moveOn(); return }
                wv.evaluateJavascript(twoFaJs) { r2 ->
                    val f = try { org.json.JSONObject(org.json.JSONTokener(r2).nextValue() as String) } catch (_: Throwable) { null }
                    if (askCard !== card) return@evaluateJavascript
                    if (f != null && !f.optBoolean("is")) moveOn() else ui.postDelayed(this, 1500)
                }
            }
            fun moveOn() {
                procOf(box).add("폰에서 승인돼서 넘어감")
                removeAskCard()
                afterLoginSubmit(box, true) { done -> done() }
            }
        }
        ui.postDelayed(watch, 1500)
    }

    /**
     * 받은 아이디·비밀번호를 페이지 칸에 '진짜 키보드로 치듯이' 한 글자씩 넣고 엔터를 누른다.
     * 네이버 같은 곳은 스크립트로 값만 바꾸면 자동 입력으로 보고 '비밀번호가 틀렸다'고 막아서,
     * 안드로이드 키 이벤트를 웹뷰에 직접 보낸다 (사이트 입장에서는 사람이 친 것과 같음).
     */
    private fun fillLogin(u: String?, p: String?, done: () -> Unit) {
        val list = mutableListOf<Pair<String, String>>()
        if (!u.isNullOrEmpty()) list.add("[data-nao-login=u]" to u)
        if (!p.isNullOrEmpty()) list.add("[data-nao-login=p]" to p)
        typeAndSubmit(list, done)
    }

    private fun typeAndSubmit(fields: List<Pair<String, String>>, done: () -> Unit) {
        val wv = webView ?: return done()
        // 안 보이는 창은 키 입력을 못 받아서, 치는 동안만 거의 투명하게 보이게 한다
        val wasHidden = browserPanel.visibility != View.VISIBLE
        if (wasHidden) { browserPanel.alpha = 0.02f; browserPanel.visibility = View.VISIBLE }
        wv.isFocusableInTouchMode = true
        wv.requestFocus()
        val kcm = android.view.KeyCharacterMap.load(android.view.KeyCharacterMap.VIRTUAL_KEYBOARD)
        val before = wv.url
        fun finish() {
            // 엔터 (사람이 누른 것처럼)
            wv.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_ENTER))
            wv.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_ENTER))
            ui.postDelayed({
                // 엔터로 안 넘어가면 로그인/다음 버튼을 누른다
                if (wv.url == before && !pageLoading) wv.evaluateJavascript("""(function(){var t=document.querySelector('[data-nao-login=p]')||document.querySelector('[data-nao-login=c]')||document.querySelector('[data-nao-login=u]');if(!t)return 'gone';var f=t.form;
var btn=f?f.querySelector('button[type=submit],input[type=submit]'):null;
if(!btn){btn=[].slice.call(document.querySelectorAll('button,[role=button],input[type=submit]')).filter(function(b){var s=b.innerText||b.value||'';return /로그인|다음|확인|인증|next|sign in|log in|verify|continue/i.test(s)&&!/OTP|일회용|다른 방법|another way/i.test(s)})[0];}
if(btn){btn.click();return 'click';}return 'none';})()""", null)
                ui.postDelayed({
                    if (wasHidden && browserPanel.alpha < 0.5f) { browserPanel.visibility = View.INVISIBLE; browserPanel.alpha = 1f }
                    hideKeyboard()
                    done()
                }, 400)
            }, 1800)
        }
        fun typeField(idx: Int) {
            if (idx >= fields.size) { finish(); return }
            val (sel, value) = fields[idx]
            wv.evaluateJavascript("(function(){var e=document.querySelector('$sel');if(!e)return 'no';e.scrollIntoView({block:'center'});e.focus();if(e.select)e.select();return 'ok';})()") { r ->
                if (r?.contains("no") == true) { typeField(idx + 1); return@evaluateJavascript }
                val chars = value.toCharArray()
                var i = 0
                val step = object : Runnable {
                    override fun run() {
                        if (i >= chars.size) { ui.postDelayed({ typeField(idx + 1) }, 150); return }
                        val ch = chars[i++]
                        val evs = kcm.getEvents(charArrayOf(ch))
                        if (evs != null) evs.forEach { wv.dispatchKeyEvent(it) }
                        else wv.evaluateJavascript("document.execCommand('insertText',false,${org.json.JSONObject.quote(ch.toString())})", null)
                        ui.postDelayed(this, (40..90).random().toLong())
                    }
                }
                ui.postDelayed(step, 200)
            }
        }
        ui.postDelayed({ typeField(0) }, 150)
    }

    /** 답 아래 '브라우저 보기' 칩 (누르면 열고 닫기) */
    private fun addBrowserChip(box: LinearLayout, live: Boolean) {
        val extra = box.findViewWithTag<LinearLayout>("extra") ?: return
        if (extra.findViewWithTag<View>("browserChip") != null) return
        extra.addView(LinearLayout(this).apply {
            tag = "browserChip"
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = rounded(SURFACE, 12)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            addView(icon(R.drawable.ic_globe, BLUE, 16))
            addView(text(if (live) "브라우저 보기 · 나오가 쓰는 중" else "브라우저 보기", 13f, BLUE, fSemi),
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = dp(6) })
            pressable { if (browserPanel.visibility == View.VISIBLE) hideBrowser() else { showBrowser(); setBrowserBig(true) } }
        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(6) })
    }

    private fun resumeFromHandoff() {
        val next = handoffContinue ?: return
        handoffContinue = null
        handoffBar.visibility = View.GONE
        removeAskCard()
        hideKeyboard()
        android.webkit.CookieManager.getInstance().flush()
        next()
    }

    /** 구글이 앱 안 브라우저 로그인을 막았을 때: 알려 주고 크롬에서 열 수 있게 */
    private fun googleBlocked(url: String) {
        if (handoffContinue != null) return  // 나오가 기다리는 중이면 그 안내를 유지
        handoffText.text = "구글은 앱 안 브라우저에서 로그인하는 걸 막아 둬. 크롬에서 열면 로그인할 수 있지만, 나오는 크롬 안은 조작하지 못해."
        handoffBtn.text = "크롬에서 열기"
        handoffAction = {
            handoffBar.visibility = View.GONE
            try { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))) } catch (_: Throwable) { toast("열 수 있는 브라우저가 없어요") }
        }
        handoffBar.visibility = View.VISIBLE
        toast("구글이 앱 안 로그인을 막았어요. '브라우저 보기'에서 크롬으로 열 수 있어요")
    }

    /** 브라우저 일 멈추기 (기다리는 중이어도 바로 멈춤) */
    private fun stopAgent() {
        agentStop = true
        NaoBrain.stop()
        toast("멈추는 중이에요")
        if (handoffContinue != null) resumeFromHandoff()
    }

    private fun ensureWebView(): android.webkit.WebView {
        webView?.let { return it }
        val wv = android.webkit.WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            // 로그인이 유지되게 쿠키 저장 + 일반 크롬처럼 보이게 ('wv' 표시 빼기)
            android.webkit.CookieManager.getInstance().setAcceptCookie(true)
            android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            settings.userAgentString = settings.userAgentString.replace("; wv", "")
                .replace(Regex("Version/\\d+(\\.\\d+)* "), "")
            // 앱 이름을 알려 주는 머리글(X-Requested-With)을 보내지 않게 (지원하는 폰에서만)
            try {
                if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST))
                    androidx.webkit.WebSettingsCompat.setRequestedWithHeaderOriginAllowList(settings, emptySet())
            } catch (_: Throwable) {}
            settings.javaScriptCanOpenWindowsAutomatically = true
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            webViewClient = object : android.webkit.WebViewClient() {
                override fun shouldOverrideUrlLoading(v: android.webkit.WebView, r: android.webkit.WebResourceRequest): Boolean {
                    val s = r.url.scheme ?: ""
                    return !(s == "http" || s == "https")  // 앱 열기 같은 다른 주소는 막는다
                }
                override fun onPageStarted(v: android.webkit.WebView?, url: String?, f: android.graphics.Bitmap?) { pageLoading = true }
                override fun onPageFinished(v: android.webkit.WebView?, url: String?) {
                    pageLoading = false
                    if (url != null && url.contains("accounts.google.com")) {
                        v?.evaluateJavascript("(document.body?document.body.innerText:'').slice(0,3000)") { t ->
                            if (t != null && (t.contains("disallowed_useragent") || t.contains("안전하지 않") || t.contains("may not be secure")))
                                ui.post { googleBlocked(url) }
                        }
                    }
                }
            }
        }
        browserPanel.addView(wv, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        webView = wv
        return wv
    }

    /** 브라우저 일: 나오에게 페이지를 보여주고, 나오가 고른 동작을 하나씩 실행한다 */
    private fun browserTask(goal: String, box: LinearLayout) {
        val proc = procOf(box)
        agentRunning = true; agentStop = false
        loginFails = 0; loginDone = false; handoffNote = null
        agentInbox.clear(); agentBox = box
        refreshButtons()
        hideKeyboard()
        ensureWebView()
        addBrowserChip(box, live = true)
        browserTitle.text = "나오가 브라우저 쓰는 중 · 0/$AGENT_MAX_STEPS"
        proc.status("브라우저 사용 중")
        proc.add("브라우저 목표: $goal")
        agentStep(goal, 1, mutableListOf(), box, 0)
    }

    private fun readPage(cb: (org.json.JSONObject?) -> Unit) {
        val wv = webView ?: return cb(null)
        wv.evaluateJavascript(readPageJs) { res ->
            val o = try {
                val s = org.json.JSONTokener(res).nextValue() as? String
                if (s != null) org.json.JSONObject(s) else null
            } catch (_: Throwable) { null }
            cb(o)
        }
    }

    /** 동작 뒤 페이지가 다 열릴 때까지 기다린다 (최대 8초) */
    private fun waitLoad(then: () -> Unit) {
        val start = System.currentTimeMillis()
        val r = object : Runnable {
            override fun run() {
                val waited = System.currentTimeMillis() - start
                if ((!pageLoading && waited > 900) || waited > 8000) ui.postDelayed(then, 400)
                else ui.postDelayed(this, 250)
            }
        }
        ui.postDelayed(r, 300)
    }

    private fun agentStep(goal: String, n: Int, done: MutableList<String>, box: LinearLayout, fails: Int) {
        val proc = procOf(box)
        if (agentStop) return agentFinish(box, "중간에 멈췄어. 지금까지 한 일은 '과정 보기'에서 볼 수 있어.", done)
        if (n > AGENT_MAX_STEPS) return agentFinish(box, "${AGENT_MAX_STEPS}단계 안에 끝내지 못했어. 지금 브라우저 화면을 직접 확인해 줘.", done)
        browserTitle.text = "나오가 브라우저 쓰는 중 · $n/$AGENT_MAX_STEPS"
        if (agentInbox.isNotEmpty()) { agentInbox.forEach { done.add("사용자가 중간에 말함: $it") }; agentInbox.clear() }
        readPage { page ->
            val sb = StringBuilder()
            sb.append(Router.nowLine()).append("\n목표: ").append(goal).append("\n\n")
            sb.append("지금까지 한 일:\n").append(if (done.isEmpty()) "(아직 없음)\n" else done.mapIndexed { i, s -> "${i + 1}. $s" }.joinToString("\n") + "\n")
            sb.append("\n[지금 페이지]\n")
            val url = page?.optString("url") ?: ""
            if (page == null || url.isEmpty() || url == "about:blank") sb.append("(빈 페이지. 먼저 열기: 로 시작해)\n")
            else {
                sb.append("제목: ").append(page.optString("title")).append("\n주소: ").append(url).append("\n누를 수 있는 것:\n")
                val items = page.optJSONArray("items")
                if (items != null) for (i in 0 until items.length()) {
                    val it = items.getJSONObject(i)
                    sb.append("[").append(it.getInt("id")).append("] ").append(it.getString("k")).append(" '").append(it.getString("t")).append("'\n")
                }
                sb.append("\n페이지 글(일부):\n").append(page.optString("text").take(2000)).append("\n")
            }
            sb.append("\n다음 동작 한 줄:")
            proc.status("다음 동작 고르는 중 ($n/$AGENT_MAX_STEPS)")
            NaoBrain.oneShot(AGENT_PROMPT, sb.toString()) { out ->
                ui.post { agentAct(goal, n, done, box, fails, out ?: "", page) }
            }
        }
    }

    private fun agentAct(goal: String, n: Int, done: MutableList<String>, box: LinearLayout, fails: Int,
                         out: String, page: org.json.JSONObject?) {
        val proc = procOf(box)
        if (agentStop) return agentFinish(box, "중간에 멈췄어.", done)
        val line = TextFilter.clean(out).lines().map { it.trim().trim('`', '*', '-', ' ') }.firstOrNull { it.isNotEmpty() } ?: ""
        val wv = webView ?: return agentFinish(box, "브라우저를 열 수 없어.", done)
        fun label(id: String): String {
            val items = page?.optJSONArray("items") ?: return ""
            for (i in 0 until items.length()) { val o = items.getJSONObject(i); if (o.getInt("id").toString() == id) return o.getString("t") }
            return ""
        }
        fun next(desc: String) {
            done.add(desc); proc.add("${n}단계: $desc")
            waitLoad { agentStep(goal, n + 1, done, box, 0) }
        }
        fun askUser(what: String) {
            proc.add("${n}단계: 너에게 부탁함 — $what")
            proc.status("너를 기다리는 중")
            // 이미 로그인했는데 또 로그인을 부탁하면: 부탁하지 않고 넘어간다
            if (loginDone && Regex("로그인|아이디|비밀번호|login|password", RegexOption.IGNORE_CASE).containsMatchIn(what)) {
                done.add("로그인은 이미 끝났음. 다시 로그인하지 말 것.")
                proc.add("${n}단계: 이미 로그인해서 다시 묻지 않음")
                agentStep(goal, n + 1, done, box, 0)
                return
            }
            handoff(what, box) {
                val note = handoffNote; handoffNote = null
                done.add(note ?: "사용자가 직접 함: $what")
                proc.add("너가 끝냄")
                // 그냥 '로그인해 줘'였으면 로그인됐을 때 바로 끝낸다
                if (note != null && note.startsWith("로그인 완료") && Regex("^.{0,20}로그인\\s*(해|하|좀|부탁)?.{0,8}$").matches(goal.trim())) {
                    agentFinish(box, "로그인했어! 이제 로그인된 상태로 내가 이 사이트를 쓸 수 있어.", done, finished = true)
                } else waitLoad { agentStep(goal, n + 1, done, box, 0) }
            }
        }
        fun bad(why: String) {
            proc.add("${n}단계: 이해 못 한 동작 ($why)")
            if (fails >= 1) agentFinish(box, "브라우저를 다루다가 막혔어. 지금 화면을 직접 확인해 줘.", done)
            else agentStep(goal, n + 1, done, box, fails + 1)
        }
        val head = line.substringBefore(':').trim()
        val arg = line.substringAfter(':', "").trim()
        when {
            head.startsWith("끝") -> agentFinish(box, arg.ifEmpty { "다 했어." }, done, finished = true)
            head.startsWith("열기") -> {
                var u = arg.trim().trim('"', '\'', '<', '>', '(', ')')
                if (u.isEmpty()) return bad("주소 없음")
                if (!u.startsWith("http")) u = "https://$u"
                // 0.4.3: 진짜 주소가 아니면(한글·띄어쓰기·점 없는 이름) 열지 말고 네이버에서 찾는다
                val host = try { android.net.Uri.parse(u).host ?: "" } catch (_: Throwable) { "" }
                if (!host.matches(Regex("[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")) || u.contains(' ')) {
                    val q = arg.replace(Regex("^https?://"), "").trim()
                    u = "https://m.search.naver.com/search.naver?query=" + android.net.Uri.encode(q)
                }
                wv.loadUrl(u); next("열기 $u")
            }
            head.startsWith("누르기") -> {
                val id = Regex("\\d+").find(arg)?.value ?: return bad("번호 없음")
                val lb = label(id)
                if (Regex("OTP|일회용", RegexOption.IGNORE_CASE).containsMatchIn(lb) && !Regex("OTP|일회용", RegexOption.IGNORE_CASE).containsMatchIn(goal)) {
                    proc.add("${n}단계: OTP 버튼은 안 누름 (폰 승인 먼저)")
                    done.add("'$lb'은 누르지 않음. OTP는 쓰지 말 것.")
                    agentStep(goal, n + 1, done, box, fails)
                    return
                }
                val doClick = {
                    wv.evaluateJavascript("(function(){var e=document.querySelector('[data-nao-id=\"$id\"]');if(!e)return 'no';e.scrollIntoView({block:'center'});if(e.tagName=='A')e.target='_self';e.click();return 'ok';})()") { r ->
                        if (r?.contains("no") == true) bad("[$id]을 못 찾음") else next("누르기 [$id] $lb")
                    }
                }
                // 위험한 버튼이면 사용자에게 먼저 묻는다
                if (riskyWords.containsMatchIn(lb)) {
                    proc.add("${n}단계: '$lb'는 위험할 수 있어서 사용자에게 물어봄")
                    var decided = false
                    sheet("나오가 이걸 누르려고 해요") { b, d ->
                        b.addView(text("'$lb'\n\n결제, 송금, 삭제 같은 일일 수 있어요. 누를까요?", 15f, SUB, line = 1.4f))
                        b.addView(buttonsRow(
                            pill("그만하기", false) { decided = true; d.dismiss(); agentFinish(box, "'$lb' 단계는 너가 직접 해 줘. 지금 브라우저 화면을 확인해 줘.", done) },
                            pill("누르기", true) { decided = true; d.dismiss(); doClick() },
                        ), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(20) })
                        d.setOnDismissListener { if (!decided) agentFinish(box, "'$lb' 단계는 너가 직접 해 줘.", done) }
                    }
                } else doClick()
            }
            head.startsWith("입력") -> {
                val id = Regex("^\\s*(\\d+)").find(arg)?.groupValues?.get(1) ?: return bad("번호 없음")
                val value = arg.substringAfter('|', arg.substringAfter(id)).trim()
                val js = "(function(){var e=document.querySelector('[data-nao-id=\"$id\"]');if(!e)return 'no';if((e.type||'').toLowerCase()=='password')return 'pw';e.focus();" +
                    "var d=Object.getOwnPropertyDescriptor(Object.getPrototypeOf(e),'value');var v=${org.json.JSONObject.quote(value)};" +
                    "if(d&&d.set)d.set.call(e,v);else e.value=v;e.dispatchEvent(new Event('input',{bubbles:true}));e.dispatchEvent(new Event('change',{bubbles:true}));return 'ok';})()"
                wv.evaluateJavascript(js) { r ->
                    when {
                        r?.contains("pw") == true -> askUser("비밀번호는 내가 넣지 않을게. 비밀번호를 넣고 로그인까지 해 줘.")
                        r?.contains("no") == true -> bad("[$id]을 못 찾음")
                        else -> next("입력 [$id] '$value'")
                    }
                }
            }
            head.startsWith("엔터") -> {
                val id = Regex("\\d+").find(arg)?.value ?: return bad("번호 없음")
                val js = "(function(){var e=document.querySelector('[data-nao-id=\"$id\"]');if(!e)return 'no';var f=e.form;" +
                    "if(f){if(f.requestSubmit)f.requestSubmit();else f.submit();}else{e.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',keyCode:13,bubbles:true}));}return 'ok';})()"
                wv.evaluateJavascript(js) { r -> if (r?.contains("no") == true) bad("[$id]을 못 찾음") else next("엔터 [$id]") }
            }
            head.startsWith("직접") -> askUser(arg.ifEmpty { "이 단계는 직접 해 줘." })
            head.startsWith("스크롤") -> { wv.evaluateJavascript("window.scrollBy(0, window.innerHeight*0.8)", null); next("스크롤") }
            head.startsWith("뒤로") -> { if (wv.canGoBack()) wv.goBack(); next("뒤로") }
            else -> bad(line.take(40))
        }
    }

    private fun agentFinish(box: LinearLayout, result: String, done: List<String>, finished: Boolean = false) {
        val proc = procOf(box)
        agentRunning = false; agentStop = false
        handoffContinue = null
        handoffBar.visibility = View.GONE
        removeAskCard()
        android.webkit.CookieManager.getInstance().flush()
        val url = webView?.url?.takeIf { it.startsWith("http") }
        proc.add(if (finished) "브라우저 일 끝 (${done.size}단계)" else "브라우저 일 중단 (${done.size}단계)")
        proc.finish()
        browserTitle.text = "나오의 브라우저 · 끝"
        val finalText = result + (if (url != null) "\n\n마지막으로 본 페이지\n$url" else "")
        renderAnswer(box, finalText, done = true)
        store.addMessage(store.current, Store.Msg(false, finalText, steps = proc.steps.toList()))
        // 다시 볼 수 있게 답 아래에 '브라우저 보기' (이미 있으면 문구만 바꿈)
        box.findViewWithTag<LinearLayout>("extra")?.findViewWithTag<View>("browserChip")?.let { (it.parent as ViewGroup).removeView(it) }
        addBrowserChip(box, live = false)
        scrollToBottom()
        refreshButtons()
        speakIfVoice(result)
        notifyIfAway(if (finished) "나오가 일을 끝냈어" else "나오가 일을 멈췄어", result)
    }

    // ═════════════════════════ 0.4.0: 앱이 바로 하는 일 (날씨·환율·알림) ═════════════════════════

    /** 내 말풍선 + 나오의 빈 답 칸을 만든다 */
    private fun beginAnswer(t: String, step: String): LinearLayout {
        addUserBubble(t)
        store.addMessage(store.current, Store.Msg(true, t))
        val box = newAnswerBox()
        val proc = Proc(box)
        proc.add("질문 받음")
        proc.add(step)
        renderAnswer(box, "", waiting = true)
        return box
    }

    private fun endAnswer(box: LinearLayout, reply: String) {
        store.current.messages.lastOrNull { it.fromUser }?.let { noteLocal(it.text, reply) }
        val proc = procOf(box)
        proc.add("끝"); proc.finish()
        renderAnswer(box, reply, done = true)
        store.addMessage(store.current, Store.Msg(false, reply, steps = proc.steps.toList()))
        updateStatus(); refreshButtons(); scrollToBottom()
        speakIfVoice(reply)
        notifyIfAway("나오가 답했어", reply)
    }

    private var chipsView: View? = null

    private fun clearChips() { chipsView?.let { (it.parent as? ViewGroup)?.removeView(it) }; chipsView = null }

    /** 답 아래 '빠른 답장' 버튼 (메신저 느낌). 누르면 그 말을 바로 보낸다 */
    private fun quickReplies(box: LinearLayout, items: List<String>) {
        clearChips()
        if (items.isEmpty()) return
        val extra = box.findViewWithTag<LinearLayout>("extra") ?: return
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        items.forEach { s ->
            row.addView(text(s, 13.5f, BLUE, fSemi).apply {
                background = rounded(CARD, 16, Color.parseColor("#BFDFFF"))
                setPadding(dp(12), dp(7), dp(12), dp(7))
                pressable { clearChips(); input.setText(s); onSendOrStop() }
            }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { rightMargin = dp(6) })
        }
        val sv = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(row) }
        extra.addView(sv, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        chipsView = sv
        scrollToBottom()
    }

    /** 인터넷이 필요한 앱 일 (환율 등): 뒤에서 하고, 못 하면 두뇌에게 넘긴다 */
    private fun asyncReply(t: String, step: String, work: () -> String?) {
        val box = beginAnswer(t, step)
        Thread {
            val r = try { work() } catch (_: Throwable) { null }
            ui.post {
                if (r != null) endAnswer(box, r)
                else { procOf(box).add("앱이 못 해서 두뇌에게 넘김"); toBrainFrom(box, t) }
            }
        }.start()
    }

    /** 앱 일로 시작했다가 두뇌에게 넘길 때 */
    private fun toBrainFrom(box: LinearLayout, t: String, prompt: String = t) {
        val run = { ask(prompt, box) }
        if (NaoBrain.state != NaoBrain.State.READY) {
            procOf(box).status("두뇌가 깨는 중이라 기다리는 중")
            pendingRun = run
            if (NaoBrain.state == NaoBrain.State.ERROR || NaoBrain.state == NaoBrain.State.EMPTY) startBrain()
            refreshButtons(); return
        }
        ensureBrain(store.current.messages.dropLast(1)) { run() }
    }

    // ───────── 날씨 ─────────

    private fun weatherReply(t: String) {
        val box = beginAnswer(t, "날씨로 판단 → 기상 수치 받아 오기")
        val proc = procOf(box)
        proc.status("날씨 받아 오는 중")
        val needLoc = Weather.cityIn(t) == null &&
            checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED &&
            !prefs.getBoolean("askedLoc", false)
        if (needLoc) {
            // 처음 한 번만 위치 권한을 묻는다 (거절하면 설정한 지역으로)
            prefs.edit().putBoolean("askedLoc", true).apply()
            requestPermissions(arrayOf(android.Manifest.permission.ACCESS_COARSE_LOCATION, android.Manifest.permission.ACCESS_FINE_LOCATION), 33)
        }
        NaoBrain.markBusy(true); refreshButtons()
        Thread {
            val place = Weather.findPlace(this, t)
            proc.add("장소: ${place?.name ?: "?"}")
            val r = place?.let { Weather.fetch(it) }
            ui.post {
                NaoBrain.markBusy(false)
                if (r == null) {
                    proc.add("날씨를 못 받아 옴 → 웹 검색으로")
                    webThenAsk(Router.searchQuery(t), t, box, null)
                    return@post
                }
                proc.add("지금 ${Weather.tempShort(r.temp)}, ${Weather.sky(r.code)}, 습도 ${r.humidity}%")
                val off = Weather.dayOffset(t)
                weatherCard(box, r)
                if (Weather.isSun(t) && !Weather.isDrone(t)) {
                    endAnswer(box, Weather.sunText(r, if (off < 0) 0 else off))
                    quickReplies(box, listOf("드론 날려도 돼?", "내일 해 몇 시에 떠?"))
                }
                else if (Weather.isDrone(t)) {
                    endAnswer(box, Weather.droneAdvice(r))
                    quickReplies(box, listOf("청주공항 메타 알려줘", "내일 날씨는?"))
                }
                else if (Weather.isOutfit(t)) {
                    endAnswer(box, Weather.outfit(r, if (off < 0) 0 else off))
                    quickReplies(box, listOf("우산 챙겨야 돼?", "내일 뭐 입지?"))
                }
                else if (Weather.simple(t)) {
                    val dustOnly = Router.has("미세먼지|초미세|공기", t) && !Router.has("날씨|기온|비|눈|우산|덥|춥|몇 ?도", t)
                    endAnswer(box, if (dustOnly) Weather.dustSentence(r) else Weather.sentence(r, off))
                    quickReplies(box, if (off == 0) listOf("내일 날씨는?", "이번 주 날씨", "우산 챙겨야 돼?") else listOf("오늘 날씨는?", "이번 주 날씨"))
                }
                else {
                    proc.add("판단이 필요한 질문 → 두뇌에게 날씨 자료를 줌")
                    toBrainFrom(box, t, "[날씨 자료 (정확한 수치)]\n${Weather.brief(r)}\n[질문]\n$t\n위 날씨 자료만 보고 짧고 실용적으로 답해. 숫자는 자료 그대로. 이번엔 [검색]이나 [브라우저] 표시를 쓰지 마.")
                }
            }
        }.start()
    }

    /** 날씨 카드: 큰 온도, 하늘, 최저/최고, 습도·바람·미세먼지, 시간별 */
    private fun weatherCard(box: LinearLayout, r: Weather.Report) {
        val extra = box.findViewWithTag<LinearLayout>("extra") ?: return
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.parseColor("#4FB0FF"), BLUE)).apply { cornerRadius = dp(20).toFloat() }
            setPadding(dp(18), dp(16), dp(18), dp(14))
        }
        card.addView(text(r.place.name, 14f, Color.WHITE, fSemi))
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
        top.addView(text(Weather.tempShort(r.temp), 46f, Color.WHITE, fBold))
        val side = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, dp(8)) }
        side.addView(text(Weather.sky(r.code), 16f, Color.WHITE, fSemi), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        r.days.firstOrNull()?.let { side.addView(text("최저 ${Weather.tempShort(it.min)} · 최고 ${Weather.tempShort(it.max)}", 13f, Color.WHITE), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)) }
        top.addView(side)
        card.addView(top, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(2) })
        val facts = listOfNotNull("체감 ${Weather.tempShort(r.feels)}", "습도 ${r.humidity}%", "바람 ${"%.1f".format(r.wind)}m/s",
            r.pm10?.let { "미세먼지 ${Weather.pm10Grade(it)}" }, r.pm25?.let { "초미세 ${Weather.pm25Grade(it)}" })
        card.addView(text(facts.joinToString("  ·  "), 12.5f, Color.WHITE, line = 1.3f), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })
        // 시간별 (3시간마다)
        val hours = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        r.hours.filterIndexed { i, _ -> i % 3 == 0 }.take(8).forEach { h ->
            val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(8), 0, dp(8), 0) }
            c.addView(text(Weather.hourShort(h), 12f, Color.WHITE), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            c.addView(text(Weather.tempShort(h.temp), 15f, Color.WHITE, fSemi), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(3) })
            c.addView(text(if (h.rain > 0) "${h.rain}%" else " ", 11f, Color.parseColor("#D6ECFF")), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(2) })
            hours.addView(c)
        }
        card.addView(View(this).apply { setBackgroundColor(Color.parseColor("#55FFFFFF")) }, LinearLayout.LayoutParams(MATCH_PARENT, 1).apply { topMargin = dp(12); bottomMargin = dp(10) })
        card.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(hours) })
        extra.addView(card, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        scrollToBottom()
    }

    // ───────── 받은 알림 정리 ─────────

    private fun notiThenAsk(t: String, toBrain: String, box: LinearLayout) {
        val proc = procOf(box)
        if (!NotiListener.enabled(this)) {
            proc.add("알림 접근이 꺼져 있음"); proc.finish()
            val reply = "받은 알림을 정리하려면 '알림 접근'을 한 번 켜 줘야 해. 아래 버튼을 누르고 '나오'를 켜 줘.\n켠 다음부터 오는 알림만 폰 안에 모아 둬. 밖으로는 안 보내."
            renderAnswer(box, reply, done = true)
            store.addMessage(store.current, Store.Msg(false, reply, steps = proc.steps.toList()))
            box.findViewWithTag<LinearLayout>("extra")?.addView(buttonsRow(pill("알림 접근 켜기", true) {
                try { startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } catch (_: Throwable) { toast("설정을 열 수 없어요") }
            }), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
            refreshButtons(); return
        }
        NotiListener.refresh(this)
        val app = NotiListener.appWord(t)
        val hours = if (Router.has("오늘", t)) java.time.LocalTime.now().hour.coerceAtLeast(1) else if (Router.has("어제", t)) 36 else 12
        val list = NotiListener.recent(this, hours, app)
        proc.add("최근 ${hours}시간 알림 ${list.size}개" + (app?.let { " ($it)" } ?: ""))
        if (list.isEmpty()) {
            proc.finish()
            val reply = "최근 ${hours}시간 동안 ${app?.let { "$it " } ?: ""}온 알림이 없어."
            renderAnswer(box, reply, done = true)
            store.addMessage(store.current, Store.Msg(false, reply, steps = proc.steps.toList()))
            refreshButtons(); return
        }
        val lines = list.takeLast(60).joinToString("\n") { n ->
            "- [${n.app}] ${clock(n.time)} ${n.title}: ${n.body.replace('\n', ' ').take(160)}"
        }
        val prompt = "[최근에 받은 알림]\n$lines\n\n[요청]\n$toBrain\n위 알림을 앱별로 묶어서 짧게 정리해. 답장이 필요해 보이거나 중요한 건 맨 위에 따로 알려 줘. 광고는 한 줄로 묶어. 이번엔 [검색]이나 [브라우저] 표시를 쓰지 마."
        withRoomConversation { ask(prompt, box, depth = 1) }
    }

    // ───────── 공유·바로가기·위젯으로 들어온 것 ─────────

    private fun handleIncoming(i: Intent?) {
        if (i == null || !::input.isInitialized) return
        when (i.action) {
            Intent.ACTION_SEND -> {
                val txt = i.getStringExtra(Intent.EXTRA_TEXT)
                @Suppress("DEPRECATION") val uri = i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                val type = i.type ?: ""
                when {
                    uri != null && type.startsWith("image/") -> importImage(uri)
                    uri != null -> Thread {
                        val d = try { Files.read(this, uri) } catch (_: Throwable) { null }
                        ui.post { if (d != null) setFile(d) else toast("파일을 읽지 못했어요") }
                    }.start()
                    !txt.isNullOrBlank() -> {
                        val pre = if (Router.urlIn(txt) != null && txt.trim().length < 300) "이 링크 요약해줘\n" else "이 글 요약해줘\n\n"
                        input.setText(pre + txt.trim()); input.setSelection(0, pre.trim().length)
                    }
                }
                openKeyboard()
            }
            ACTION_VOICE -> ui.postDelayed({ startVoice() }, 400)
            ACTION_TYPE -> ui.postDelayed({ openKeyboard() }, 300)
            ACTION_NEW -> { if (store.current.messages.isNotEmpty() && isIdleQuiet()) onNewRoom(); ui.postDelayed({ openKeyboard() }, 300) }
            ACTION_TODO -> ui.postDelayed({ todoSheet("todo") }, 300)
            ACTION_BRIEF -> ui.postDelayed({ if (isIdleQuiet()) { input.setText("오늘 브리핑 해줘"); onSendOrStop() } }, 500)
        }
        i.action = null
    }

    private fun isIdleQuiet() = !NaoBrain.busy && !agentRunning && pendingRun == null

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncoming(intent)
    }

    // ───────── 할 일·메모 목록 (왼쪽 목록에서) ─────────

    private fun todoSheet(kind: String) {
        sheet(if (kind == "todo") "할 일" else "메모") { box, d ->
            val items = Todo.list(this, kind)
            val f = field("", if (kind == "todo") "새 할 일 (예: 우유 사기)" else "새 메모")
            box.addView(f, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) })
            box.addView(pill("추가", true) {
                val v = f.text.toString().trim()
                if (v.isNotEmpty()) { Todo.add(this, kind, v); d.dismiss(); todoSheet(kind); refreshPanel() }
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
            if (items.isEmpty()) box.addView(text(if (kind == "todo") "할 일이 없어요. 대화창에서 '할 일 추가: 우유 사기'라고 해도 돼요." else "메모가 없어요. '메모해줘: 주차 B2 34번'처럼 말해도 돼요.", 14f, SUB, line = 1.4f).apply { setPadding(dp(2), dp(14), 0, 0) })
            val sorted = if (kind == "todo") items.sortedWith(compareBy({ it.done }, { -it.time })) else items.sortedByDescending { it.time }
            sorted.forEach { it0 ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(2), dp(12), dp(2), dp(12))
                }
                if (kind == "todo") row.addView(FrameLayout(this).apply {
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; if (it0.done) setColor(BLUE) else setStroke(dp(2), DISABLED) }
                    if (it0.done) addView(icon(R.drawable.ic_check, Color.WHITE, 14), FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER))
                    pressable {
                        val all = Todo.list(this@MainActivity, kind)
                        all.firstOrNull { x -> x.id == it0.id }?.done = !it0.done
                        Todo.save(this@MainActivity, kind, all); d.dismiss(); todoSheet(kind); refreshPanel()
                    }
                }, LinearLayout.LayoutParams(dp(24), dp(24)).apply { rightMargin = dp(12) })
                row.addView(text(it0.text, 15.5f, if (it0.done) SUB else TEXT, line = 1.35f).apply {
                    if (it0.done) paintFlags = paintFlags or android.graphics.Paint.STRIKE_THRU_TEXT_FLAG
                    setOnLongClickListener { copy(it0.text); true }
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                row.addView(text(Todo.short(it0.time), 12f, SUB).apply { setPadding(dp(8), 0, dp(4), 0) })
                row.addView(icon(R.drawable.ic_close, SUB, 16).apply {
                    setOnClickListener {
                        Todo.save(this@MainActivity, kind, Todo.list(this@MainActivity, kind).filter { x -> x.id != it0.id })
                        d.dismiss(); todoSheet(kind); refreshPanel()
                    }
                })
                box.addView(row)
                box.addView(View(this).apply { setBackgroundColor(LINE) }, LinearLayout.LayoutParams(MATCH_PARENT, 1))
            }
        }
    }

    /** 글자 크기 */
    private fun textSizeSheet() {
        sheet("글자 크기") { box, d ->
            listOf(0.9f to "작게", 1f to "보통", 1.12f to "크게", 1.25f to "아주 크게").forEach { (v, label) ->
                val now = Math.abs(textScale - v) < 0.01f
                box.addView(sheetRow(label + if (now) "  ✓" else "", null, R.drawable.ic_settings) {
                    prefs.edit().putFloat("textScale", v).apply(); d.dismiss(); renderRoom()
                })
            }
        }
    }

    // ═════════════════════════ 0.3.0: 첨부 파일 ═════════════════════════

    private fun attachMenu() {
        sheet("넣기") { box, d ->
            box.addView(sheetRow("카메라로 찍기", "찍은 사진을 바로 보고 답해요", R.drawable.ic_image) { d.dismiss(); takePhoto() })
            box.addView(sheetRow("사진", "사진을 보고 답해요", R.drawable.ic_image) { d.dismiss(); pickImage() })
            box.addView(sheetRow("파일", "PDF · 워드 · 엑셀 · 파워포인트 · 한글(hwpx) · 텍스트", R.drawable.ic_file) { d.dismiss(); pickFile() })
        }
    }

    private var photoUri: Uri? = null

    /** 카메라 앱으로 찍어서 '사진/나오' 폴더에 저장 → 그 사진을 첨부 (FileProvider 없이 MediaStore 사용) */
    private fun takePhoto() {
        val v = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "nao_" + System.currentTimeMillis() + ".jpg")
            put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/나오")
        }
        val uri = try { contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v) } catch (_: Throwable) { null }
        if (uri == null) { toast("사진 저장 자리를 못 만들었어요"); return }
        photoUri = uri
        val i = Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE).putExtra(android.provider.MediaStore.EXTRA_OUTPUT, uri)
            .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        try { startActivityForResult(i, REQ_CAMERA) } catch (_: Throwable) { toast("카메라 앱을 열 수 없어요") }
    }

    private fun pickFile() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        try { startActivityForResult(i, REQ_PICK_FILE) } catch (_: Throwable) { toast("파일 고르는 화면을 열 수 없어요") }
    }

    private fun setFile(doc: Files.Doc?) {
        pickedFile = doc
        if (doc == null) {
            fileChip.visibility = View.GONE
            if (pickedImage == null) attachRow.visibility = View.GONE
        } else {
            setImage(null)
            fileChipText.text = doc.name
            fileChip.visibility = View.VISIBLE
            attachThumb.visibility = View.GONE
            attachRow.visibility = View.VISIBLE
            attachRow.getChildAt(1)?.visibility = View.GONE  // 사진용 빼기 버튼
        }
        refreshButtons()
    }

    // ═════════════════════════ 폰 조작 실행 ═════════════════════════

    private var permWait: ((Boolean) -> Unit)? = null

    /** 권한을 물어보고, 답이 오면 then(허용했는지) */
    private fun askPerms(perms: Array<String>, then: (Boolean) -> Unit) {
        val miss = perms.filter { checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED }
        if (miss.isEmpty()) { then(true); return }
        permWait = then
        requestPermissions(miss.toTypedArray(), REQ_PERM_WAIT)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PERM_WAIT) {
            val w = permWait; permWait = null
            // 위치처럼 '대략/정확' 둘 중 하나만 허용해도 된다
            val ok = grantResults.isNotEmpty() && grantResults.any { it == android.content.pm.PackageManager.PERMISSION_GRANTED }
            w?.invoke(ok)
        }
    }

    private fun permName(p: String) = when {
        p.contains("CONTACTS") -> "연락처"
        p.contains("LOCATION") -> "위치"
        p.contains("CALENDAR") -> "캘린더"
        p.contains("CALL_PHONE") -> "전화"
        else -> "권한"
    }

    private fun handleAct(t: String, act: PhoneTools.Act, reuse: LinearLayout? = null) {
        val room = store.current
        if (reuse == null) {
            addUserBubble(t)
            store.addMessage(room, Store.Msg(true, t))
        }
        val box = reuse ?: newAnswerBox()
        val proc = procOf(box)
        if (reuse == null) { proc.add("질문 받음"); proc.add("스스로 판단: 폰 조작 (${act.label})") }
        lastActText = t
        val miss = PhoneTools.missing(this, act)
        if (miss.isNotEmpty()) {
            // 0.4.3: 권한 창에서 허용하면 다시 말하지 않아도 바로 이어서 한다
            val names = miss.map { permName(it) }.distinct().joinToString(", ")
            proc.status("$names 권한을 기다리는 중")
            renderAnswer(box, "이걸 하려면 $names 권한이 필요해. 뜨는 창에서 허용해 줘.")
            askPerms(miss.toTypedArray()) { ok ->
                if (ok) {
                    proc.add("$names 권한 받음 → 이어서 함")
                    val again = PhoneTools.matchEarly(this, t) ?: act
                    handleAct(t, again, box)
                } else {
                    proc.add("$names 권한 거절"); proc.finish()
                    val r = "권한이 없어서 못 했어. 설정 → 권한에서 언제든 켤 수 있어."
                    renderAnswer(box, r, done = true)
                    store.addMessage(room, Store.Msg(false, r, steps = proc.steps.toList()))
                }
            }
            return
        }
        fun go() {
            val reply = try { act.run(this) } catch (e: Throwable) { "하다가 문제가 생겼어: ${e.message}" }
            noteLocal(t, reply, "act")
            proc.add("끝")
            proc.finish()
            renderAnswer(box, reply, done = true)
            store.addMessage(room, Store.Msg(false, reply, steps = proc.steps.toList()))
            updateStatus(); refreshButtons(); scrollToBottom()
            speakIfVoice(reply)
            when (act.label) {
                "손전등" -> quickReplies(box, listOf(if (reply.contains("켰")) "손전등 꺼줘" else "손전등 켜줘"))
                "음악" -> quickReplies(box, listOf("다음 곡", "음악 멈춰", "다시 틀어줘"))
                "볼륨" -> quickReplies(box, listOf("소리 키워줘", "소리 줄여줘", "진동 모드로"))
                "배터리" -> quickReplies(box, listOf("저장 공간 얼마나 남았어?"))
            }
        }
        val confirm = act.confirm
        if (confirm == null) { go(); return }
        proc.status("너의 확인을 기다리는 중")
        renderAnswer(box, confirm)
        val extra = box.findViewWithTag<LinearLayout>("extra")
        val row = buttonsRow(
            pill("아니", false) {
                extra.removeAllViews()
                proc.add("안 하기로 함"); proc.finish()
                renderAnswer(box, "알겠어, 안 할게.", done = true)
                store.addMessage(room, Store.Msg(false, "알겠어, 안 할게.", steps = proc.steps.toList()))
            },
            pill("응, 해 줘", true) { extra.removeAllViews(); go() },
        )
        extra.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        scrollToBottom()
        speakIfVoice(confirm)
    }

    // ═════════════════════════ 마크다운 (굵게·제목·목록·인용·표) ═════════════════════════

    private fun md(text: String): CharSequence {
        val sb = android.text.SpannableStringBuilder()
        val lines = text.lines()
        lines.forEachIndexed { idx, raw ->
            val start = sb.length
            val line = raw.trimEnd()
            val h = Regex("^(#{1,4})\\s+(.*)$").find(line)
            val bullet = Regex("^(\\s*)[-*•]\\s+(.*)$").find(line)
            val numbered = Regex("^(\\s*)(\\d+)[.)]\\s+(.*)$").find(line)
            when {
                line.matches(Regex("^\\s*(-{3,}|\\*{3,}|_{3,})\\s*$")) -> {}
                h != null -> {
                    inline(sb, h.groupValues[2])
                    val size = when (h.groupValues[1].length) { 1 -> 1.3f; 2 -> 1.18f; else -> 1.08f }
                    sb.setSpan(android.text.style.RelativeSizeSpan(size), start, sb.length, 0)
                    sb.setSpan(android.text.style.TypefaceSpan(fBold), start, sb.length, 0)
                }
                bullet != null -> {
                    val depth = bullet.groupValues[1].length / 2
                    sb.append("•  ")
                    inline(sb, bullet.groupValues[2])
                    sb.setSpan(android.text.style.LeadingMarginSpan.Standard(dp(4 + depth * 14), dp(20 + depth * 14)), start, sb.length, 0)
                }
                numbered != null -> {
                    sb.append(numbered.groupValues[2]).append(".  ")
                    inline(sb, numbered.groupValues[3])
                    sb.setSpan(android.text.style.LeadingMarginSpan.Standard(dp(4), dp(22)), start, sb.length, 0)
                }
                line.startsWith(">") -> {
                    inline(sb, line.removePrefix(">").trim())
                    sb.setSpan(android.text.style.ForegroundColorSpan(SUB), start, sb.length, 0)
                    sb.setSpan(android.text.style.QuoteSpan(LINE, dp(3), dp(10)), start, sb.length, 0)
                }
                else -> inline(sb, line)
            }
            if (idx < lines.size - 1) sb.append('\n')
        }
        return sb
    }

    /** 한 줄 안의 **굵게**, `코드` */
    private fun inline(sb: android.text.SpannableStringBuilder, s: String) {
        var last = 0
        Regex("\\*\\*(.+?)\\*\\*|`([^`]+)`").findAll(s).forEach { m ->
            sb.append(s, last, m.range.first)
            val st = sb.length
            if (m.groups[1] != null) {
                sb.append(m.groupValues[1])
                sb.setSpan(android.text.style.TypefaceSpan(fBold), st, sb.length, 0)
            } else {
                sb.append(m.groupValues[2])
                sb.setSpan(android.text.style.TypefaceSpan(Typeface.MONOSPACE), st, sb.length, 0)
                sb.setSpan(android.text.style.BackgroundColorSpan(SURFACE), st, sb.length, 0)
            }
            last = m.range.last + 1
        }
        sb.append(s, last, s.length)
    }

    /** 표 */
    private fun tableView(rows: List<List<String>>): View {
        val cols = rows.maxOfOrNull { it.size } ?: 0
        val tl = android.widget.TableLayout(this).apply {
            background = rounded(CARD, 10, LINE); clipToOutline = true
            // 0.4.3: 표가 말풍선보다 좁으면 칸을 늘려서 꽉 채운다 (넓으면 옆으로 밀어서 봄)
            isStretchAllColumns = true
        }
        rows.forEachIndexed { r, row ->
            val tr = android.widget.TableRow(this)
            for (c in 0 until cols) {
                val cell = text("", 14f, TEXT, if (r == 0) fSemi else fRegular, 1.35f).apply {
                    this.text = md(row.getOrElse(c) { "" })
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    maxWidth = dp(200)
                    background = GradientDrawable().apply {
                        setColor(if (r == 0) SURFACE else CARD)
                        setStroke(1, LINE)
                    }
                }
                tr.addView(cell, android.widget.TableRow.LayoutParams(WRAP_CONTENT, MATCH_PARENT))
            }
            tl.addView(tr)
        }
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = true
            addView(tl, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            post { scrollTo(0, 0) }
        }
    }

    // ═════════════════════════ 코드 실행 (파이썬은 Pyodide, 자바스크립트는 그대로) ═════════════════════════

    private var runner: android.webkit.WebView? = null
    private var pyReady = false
    private var runSeq = 0
    private var runnerLoaded = false
    private val runQueue = mutableListOf<String>()
    private val runWait = mutableMapOf<Int, (String) -> Unit>()

    inner class RunBridge {
        @android.webkit.JavascriptInterface
        fun done(id: Int, out: String) {
            ui.post { pyReady = true; runWait.remove(id)?.invoke(out) }
        }
    }

    private val runnerHtml = """<!doctype html><html><body><script>
let py=null, loading=null;
function load(){ if(loading) return loading; loading=new Promise(function(res,rej){ var s=document.createElement('script');
 s.src='https://cdn.jsdelivr.net/pyodide/v0.26.4/full/pyodide.js';
 s.onload=async function(){ try{ py=await loadPyodide(); res(py);}catch(e){ loading=null; rej(e);} };
 s.onerror=function(){ loading=null; rej(new Error('파이썬 실행기를 받지 못했어 (인터넷을 확인해 줘)')); };
 document.head.appendChild(s); }); return loading; }
async function runPy(id, code){ var out=[]; try{ var p=await load();
 p.setStdout({batched:function(s){out.push(s);}}); p.setStderr({batched:function(s){out.push(s);}});
 await p.runPythonAsync("import builtins\nbuiltins.input=lambda prompt='': (print(prompt, end='') or '')");
 var r=await p.runPythonAsync(code); if(r!==undefined && r!==null && out.length==0) out.push(String(r));
 }catch(e){ var m=String(e.message||e).trim().split('\n'); out.push(m.slice(-4).join('\n')); }
 NaoRun.done(id, out.join('\n')); }
function runJs(id, code){ var out=[]; var log=console.log; console.log=function(){ out.push(Array.prototype.map.call(arguments,String).join(' ')); };
 try{ var r=eval(code); if(r!==undefined && out.length==0) out.push(String(r)); }catch(e){ out.push(String(e)); }
 console.log=log; NaoRun.done(id, out.join('\n')); }
</script></body></html>"""

    private fun ensureRunner(): android.webkit.WebView {
        runner?.let { return it }
        val wv = android.webkit.WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            addJavascriptInterface(RunBridge(), "NaoRun")
            webViewClient = object : android.webkit.WebViewClient() {
                override fun onPageFinished(view: android.webkit.WebView?, url: String?) {
                    runnerLoaded = true
                    runQueue.forEach { view?.evaluateJavascript(it, null) }
                    runQueue.clear()
                }
            }
            loadDataWithBaseURL("https://nao.local/", runnerHtml, "text/html", "utf-8", null)
        }
        frame.addView(wv, FrameLayout.LayoutParams(1, 1))
        wv.visibility = View.INVISIBLE
        runnerLoaded = false
        runner = wv
        return wv
    }

    private fun runCode(kind: String, code: String, result: TextView) {
        result.visibility = View.VISIBLE
        result.text = if (kind == "py" && !pyReady) "실행 준비 중… (처음 한 번은 파이썬을 받느라 조금 걸려)" else "실행 중…"
        val wv = ensureRunner()
        val id = ++runSeq
        runWait[id] = { out ->
            result.text = "실행 결과\n" + out.trimEnd().ifEmpty { "(출력 없음)" }.take(4000)
            try { getSharedPreferences("nao_runs", MODE_PRIVATE).edit().putString(code.hashCode().toString(), result.text.toString()).apply() } catch (_: Throwable) {}
        }
        val call = (if (kind == "py") "runPy" else "runJs") + "($id, " + org.json.JSONObject.quote(code) + ")"
        // 실행기 페이지가 다 열린 뒤에 부른다
        if (runnerLoaded) wv.evaluateJavascript(call, null) else runQueue.add(call)
        ui.postDelayed({
            if (runWait.remove(id) != null) {
                result.text = "실행 결과\n시간이 너무 오래 걸려서 멈췄어. (무한 반복이거나 인터넷이 느릴 수 있어)"
                runner?.let { frame.removeView(it); it.destroy() }
                runner = null; runnerLoaded = false; pyReady = false; runQueue.clear()
            }
        }, if (kind == "py" && !pyReady) 90_000 else 20_000)
    }

    private fun htmlPreview(code: String) {
        sheet("미리 보기") { box, _ ->
            box.addView(android.webkit.WebView(this).apply {
                settings.javaScriptEnabled = true
                loadDataWithBaseURL("https://nao.local/", code, "text/html", "utf-8", null)
            }, LinearLayout.LayoutParams(MATCH_PARENT, (resources.displayMetrics.heightPixels * 0.6).toInt()))
        }
    }

    // ═════════════════════════ 답 더 보기: 공유, 파일로 만들기 ═════════════════════════

    private fun answerMenu(raw: String, wrap: LinearLayout) {
        sheet("이 답으로") { box, d ->
            box.addView(sheetRow("이 답에 이어서 묻기", "메신저 답장처럼 이 답을 가리키고 물어요", R.drawable.ic_refresh) { d.dismiss(); setQuote(raw) })
            box.addView(sheetRow("복사", null, R.drawable.ic_copy) { d.dismiss(); copy(raw) })
            box.addView(sheetRow("읽어 주기", null, R.drawable.ic_speaker) { d.dismiss(); speak(raw) })
            box.addView(sheetRow("다시 답하기", "마지막 답만 다시 받을 수 있어요", R.drawable.ic_refresh) { d.dismiss(); regenerate(wrap) })
            box.addView(sheetRow("공유", "카톡·메일 등으로 보내기", R.drawable.ic_export) {
                d.dismiss()
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, raw), "나오 답 공유"))
            })
            box.addView(sheetRow("PDF로 만들기", null, R.drawable.ic_file) { d.dismiss(); saveAnswer("pdf", raw, wrap) })
            box.addView(sheetRow("워드(.docx)로 만들기", null, R.drawable.ic_file) { d.dismiss(); saveAnswer("docx", raw, wrap) })
            if (Files.table(raw).isNotEmpty()) box.addView(sheetRow("표를 엑셀(.xlsx)로", null, R.drawable.ic_file) { d.dismiss(); saveAnswer("xlsx", raw, wrap) })
            box.addView(sheetRow("텍스트(.txt)로 만들기", null, R.drawable.ic_file) { d.dismiss(); saveAnswer("txt", raw, wrap) })
            box.addView(sheetRow("마크다운(.md)으로 만들기", null, R.drawable.ic_file) { d.dismiss(); saveAnswer("md", raw, wrap) })
        }
    }

    /** 답을 파일로 만들어 다운로드/나오 폴더에 저장하고, 답 아래에 열기·공유 카드 */
    private fun saveAnswer(format: String, raw: String, box: LinearLayout?) {
        // 파일 이름: 제목(##)이 있으면 제목, 없으면 첫 줄 ('~해 줄게' 같은 말끝은 뺌)
        val first = (raw.lines().firstOrNull { it.trim().startsWith("#") } ?: raw.lines().firstOrNull { it.isNotBlank() && !it.trim().startsWith("|") })
            ?.replace(Regex("[#*`|]"), "")?.replace(Regex("\\s*(을|를)?\\s*(정리해|만들어|보여|써|알려)?\\s*(줄게|줄께|볼게|드릴게요?)[.!]?\\s*$"), "")?.trim()?.ifEmpty { null } ?: "나오"
        val title = safeName(first.take(24)).ifEmpty { "나오" }
        val stamp = java.text.SimpleDateFormat("MMdd-HHmm", java.util.Locale.KOREA).format(java.util.Date())
        val name = "$title-$stamp.$format"
        val (bytes, mime) = Files.bytesFor(format, first.take(60), raw, fRegular, fBold)
        val uri = try { Files.saveToDownloads(this, name, mime, bytes) } catch (_: Throwable) { null }
        if (uri == null) { toast("파일을 저장하지 못했어요"); return }
        val open = {
            try { startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "열기")) }
            catch (_: Throwable) { toast("열 수 있는 앱이 없어요") }
        }
        val share = { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "공유")) }
        val extra = box?.findViewWithTag<LinearLayout>("extra")
        if (extra == null) { toast("다운로드/나오/$name 에 저장했어요"); open(); return }
        extra.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(CARD, 14, LINE)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(icon(R.drawable.ic_file, BLUE, 20))
                addView(text(name, 14f, TEXT, fSemi).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE },
                    LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = dp(8) })
            })
            addView(text("다운로드/나오 폴더에 저장했어", 12f, SUB), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(4) })
            addView(buttonsRow(pill("공유", false) { share() }, pill("열기", true) { open() }),
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        scrollToBottom()
    }

    // ═════════════════════════ 내 말 고치기 ═════════════════════════

    private fun userMenu(t: String) {
        sheet(null) { box, d ->
            box.addView(sheetRow("복사", null, R.drawable.ic_copy) { d.dismiss(); copy(t) })
            val msgs = store.current.messages
            val lastUser = msgs.lastOrNull { it.fromUser }
            if (lastUser != null && lastUser.text == t)
                box.addView(sheetRow("고쳐서 다시 보내기", "이 말과 나오의 답을 지우고 입력창에 다시 넣어요", R.drawable.ic_refresh) { d.dismiss(); editLast() })
        }
    }

    private fun editLast() {
        if (!isIdle()) return
        val room = store.current
        val idx = room.messages.indexOfLast { it.fromUser }
        if (idx < 0) return
        val msg = room.messages[idx]
        while (room.messages.size > idx) room.messages.removeAt(room.messages.size - 1)
        store.saveRoom(room)
        NaoBrain.forgetConversation()
        renderRoom()
        if (msg.image != null && File(msg.image).exists()) setImage(msg.image)
        input.setText(msg.text.replace(Regex("\\n\\(파일: .*\\)$"), ""))
        input.setSelection(input.text.length)
        input.requestFocus()
        (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showSoftInput(input, 0)
    }

    // ═════════════════════════ 음성 대화 ═════════════════════════

    private var afterSpeak: (() -> Unit)? = null

    private fun toggleVoiceMode() {
        voiceMode = !voiceMode
        refreshMic()
        if (voiceMode) { toast("음성 대화: 내가 답을 읽어 주고 다시 들을게요. 끝내려면 듣는 창을 닫아 줘요."); startVoice() }
        else { tts?.stop(); toast("음성 대화를 끝냈어요") }
    }

    private fun refreshMic() {
        if (::micIcon.isInitialized) micIcon.setImageDrawable(getDrawable(R.drawable.ic_mic)!!.mutate().apply { setTint(if (voiceMode) BLUE else TEXT) })
    }

    private fun speakIfVoice(text: String) {
        if (!voiceMode) return
        speak(text) { if (voiceMode) startVoice() }
    }

    // ═════════════════════════ 예전 대화, 링크, 심층 조사, 브리핑 ═════════════════════════

    private fun pastChatThenAsk(t: String, toBrain: String, box: LinearLayout) {
        val proc = procOf(box)
        val keys = Router.keywords(t)
        proc.add("찾을 낱말: " + keys.joinToString(", ").ifEmpty { "(없음)" })
        val hits = mutableListOf<Triple<Int, Store.Room, Store.Msg>>()
        store.rooms.forEach { r ->
            r.messages.forEach { mm ->
                if (mm === store.current.messages.lastOrNull()) return@forEach
                val score = keys.count { k -> mm.text.contains(k, ignoreCase = true) }
                if (score > 0) hits.add(Triple(score, r, mm))
            }
        }
        val top = hits.sortedWith(compareByDescending<Triple<Int, Store.Room, Store.Msg>> { it.first }.thenByDescending { it.third.time }).take(6)
        proc.add(if (top.isEmpty()) "예전 대화에서 못 찾음" else "예전 대화 ${top.size}곳 찾음")
        top.forEach { proc.add("· ${it.second.title} (${Store.fmt(it.third.time)})") }
        val prompt = if (top.isEmpty()) "$toBrain\n\n(예전 대화에서 관련 내용을 못 찾았어. 솔직하게 못 찾았다고 말해.)"
        else buildString {
            append("[예전 대화에서 찾은 내용]\n")
            top.forEach { (_, r, mm) -> append("- (").append(Store.fmt(mm.time)).append(", '").append(r.title).append("' 방) ")
                .append(if (mm.fromUser) "사용자: " else "나오: ").append(mm.text.replace('\n', ' ').take(300)).append('\n') }
            append("\n[질문]\n").append(toBrain).append("\n위 내용을 바탕으로 답해. 이번엔 [검색]이나 [브라우저] 표시를 쓰지 마.")
        }
        ask(prompt, box, null, emptyList(), depth = 1)
    }

    private fun fetchThenAsk(url: String, toBrain: String, box: LinearLayout) {
        val proc = procOf(box)
        NaoBrain.markBusy(true); refreshButtons()
        proc.status("링크 읽는 중")
        proc.add("링크 읽기: $url")
        Thread {
            val src = WebSearch.Source(url, url, "")
            try { WebSearch.readPages(listOf(src), 5000) {} } catch (_: Throwable) {}
            ui.post {
                NaoBrain.markBusy(false)
                proc.add(if (src.text.isBlank()) "읽지 못함" else "${src.text.length}자 읽음")
                val prompt = if (src.text.isBlank()) "$toBrain\n\n(앱이 이 링크를 열었지만 내용을 못 읽었어. 그렇다고 솔직하게 말해.)"
                else "[링크 내용: $url]\n${src.text}\n\n[요청]\n$toBrain\n위 내용을 바탕으로 한국어로 답해. 이번엔 [검색]이나 [브라우저] 표시를 쓰지 마."
                withRoomConversation { ask(prompt, box, null, listOf(src), depth = 1) }
            }
        }.start()
    }

    private fun researchThenAsk(t: String, toBrain: String, box: LinearLayout) {
        val proc = procOf(box)
        proc.status("조사 계획 세우는 중")
        val sys = "너는 검색어를 만드는 도우미다. 사용자 요청을 조사하기 좋은 짧은 한국어 검색어 3개를 한 줄에 하나씩만 써라. 번호, 따옴표, 다른 말은 쓰지 마."
        NaoBrain.oneShot(sys, t) { out ->
            val qs = (out ?: "").lines().map { it.trim().trim('-', '*', '"', '\'', ' ').replace(Regex("^\\d+[.)]\\s*"), "") }
                .filter { it.length in 2..40 }.distinct().take(3)
                .ifEmpty { listOf(Router.searchQuery(t), Router.searchQuery(t) + " 장단점", Router.searchQuery(t) + " 비교") }
            ui.post {
                qs.forEach { proc.add("검색어: $it") }
                proc.status("여러 자료 모으는 중")
                NaoBrain.markBusy(true); refreshButtons()
            }
            Thread {
                val picked = LinkedHashMap<String, WebSearch.Source>()
                qs.forEach { q -> try { WebSearch.search(q, 4).take(2).forEach { s -> if (picked.size < 5) picked.putIfAbsent(s.url, s) } } catch (_: Throwable) {} }
                val list = picked.values.toList()
                try { WebSearch.readPages(list, 1000) { n -> proc.add("읽음: ${list[n - 1].title}\n   ${list[n - 1].url}") } } catch (_: Throwable) {}
                val prompt = buildString {
                    append("[조사 자료]\n")
                    list.forEachIndexed { i, s -> append("자료 ").append(i + 1).append(": ").append(s.title).append('\n').append(s.text.ifBlank { s.snippet }).append("\n\n") }
                    append("[요청]\n").append(toBrain).append("\n\n")
                    append("위 자료로 조사 보고서를 써. ## 소제목으로 나누고, 비교할 게 있으면 마크다운 표로 정리하고, 마지막에 ## 한 줄 결론을 써. ")
                    append("자료에 없는 건 지어내지 마. 자료 번호, 출처, 주소는 쓰지 마. 이번엔 [검색]이나 [브라우저] 표시를 쓰지 마.")
                }
                ui.post {
                    NaoBrain.markBusy(false)
                    proc.add("자료 ${list.size}개로 보고서 쓰는 중")
                    withRoomConversation { ask(prompt, box, null, list, depth = 1) }
                }
            }.start()
        }
    }

    private fun briefingNow(toBrain: String, box: LinearLayout) {
        val proc = procOf(box)
        if (checkSelfPermission(android.Manifest.permission.READ_CALENDAR) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(android.Manifest.permission.READ_CALENDAR, android.Manifest.permission.WRITE_CALENDAR), 31)
        NaoBrain.markBusy(true); refreshButtons()
        proc.status("브리핑 자료 모으는 중")
        Thread {
            val today = java.time.LocalDate.now()
            val ev = PhoneTools.events(this, today, today.plusDays(1))
            val end = today.plusDays(1).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            val rs = Reminders.all(this).filter { it.at in System.currentTimeMillis()..end }
            val todos = Todo.open(this)
            // 0.4.0: 날씨는 검색 글이 아니라 기상 수치로 (0.3.0에서 '날씨 자료를 찾지 못했어'가 나온 문제)
            val place = Weather.findPlace(this, prefs.getString("briefCity", "") ?: "")
            val w = place?.let { Weather.fetch(it) }
            ui.post {
                NaoBrain.markBusy(false)
                proc.add("일정 ${ev.size}개, 알림 ${rs.size}개, 할 일 ${todos.size}개, 날씨 ${if (w != null) "받음" else "못 받음"}")
                if (w != null) weatherCard(box, w)
                // 브리핑은 숫자를 틀리면 안 되니 앱이 바로 쓴다
                val sb = StringBuilder()
                val hour = java.time.LocalTime.now().hour
                sb.append(if (hour < 11) "좋은 아침! " else "").append("오늘 ${today.monthValue}월 ${today.dayOfMonth}일 ")
                    .append(today.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.KOREAN)).append(" 브리핑이야.\n\n")
                sb.append("## 날씨\n").append(if (w != null) Weather.sentence(w, 0) else "날씨를 받아 오지 못했어. 인터넷 연결을 확인해 줘.").append("\n\n")
                sb.append("## 일정\n").append(if (ev.isEmpty()) "오늘 일정은 없어." else ev.joinToString("\n") { "- $it" }).append("\n\n")
                sb.append("## 알림\n").append(if (rs.isEmpty()) "오늘 남은 알림 예약은 없어." else rs.joinToString("\n") {
                    "- " + Reminders.pretty(java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(it.at), java.time.ZoneId.systemDefault())) + " " + it.msg }).append("\n\n")
                sb.append("## 할 일\n").append(if (todos.isEmpty()) "남은 할 일은 없어." else todos.take(8).joinToString("\n") { "- " + it.text })
                if (todos.size > 8) sb.append("\n- 외 ${todos.size - 8}개")
                // 0.4.7: 수업, 어제 쓴 돈, 다음 공휴일
                val cls = try { Life.todayClasses(this) } catch (_: Throwable) { emptyList() }
                if (cls.isNotEmpty()) sb.append("\n\n## 오늘 수업\n").append(cls.joinToString("\n") { "- $it" })
                try {
                    val led = Life.ledger(this)
                    if (led.isNotEmpty()) sb.append("\n\n## 가계부\n").append(Life.summary(this, "어제", today, table = false).lines().first())
                } catch (_: Throwable) {}
                try { Life.soonDdays(this).takeIf { it.isNotEmpty() }?.let { sb.append("\n\n## 다가오는 디데이\n").append(it.take(5).joinToString("\n") { d -> "- $d" }) } } catch (_: Throwable) {}
                try { Kit.holidayReply("다음 공휴일 언제야")?.let { h -> val i = h.indexOf(")."); sb.append("\n\n## 다음 공휴일\n").append(if (i > 0) h.substring(0, i + 2) else h) } } catch (_: Throwable) {}
                endAnswer(box, sb.toString().trim())
                quickReplies(box, listOf("할 일 보여줘", "이번 주 날씨", "오늘 일정 뭐야"))
            }
        }.start()
    }

    /** 앱이 꺼져 있을 때 한 예약 작업 결과를 '예약 작업' 대화방으로 옮긴다 */
    private fun importTaskResults() {
        val p = getSharedPreferences("nao_tasks", MODE_PRIVATE)
        val arr = try { org.json.JSONArray(p.getString("results", "[]")) } catch (_: Throwable) { return }
        if (arr.length() == 0) return
        p.edit().putString("results", "[]").apply()
        val keep = store.currentId
        val room = store.rooms.firstOrNull { it.title == "예약 작업" } ?: store.newRoom().also { it.title = "예약 작업"; store.currentId = keep }
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val tm = o.optLong("time", System.currentTimeMillis())
            room.messages.add(Store.Msg(true, "[예약] " + o.optString("prompt"), tm))
            room.messages.add(Store.Msg(false, o.optString("text"), tm + 1))
            room.updated = tm + 1
        }
        store.saveRoom(room)
        if (store.currentId == room.id) renderRoom()
        refreshPanel()
    }

    // ═════════════════════════ 설정 더보기 ═════════════════════════

    private fun styleSheet() {
        sheet("말투") { box, d ->
            listOf("" to "기본 · 편한 반말, 짧게", "짧게" to "핵심만 1~3문장", "자세히" to "이유와 예시까지, 소제목·목록", "다정하게" to "공감 먼저, 따뜻하게", "공손하게" to "존댓말로").forEach { (k, desc) ->
                val now = (prefs.getString("style", "") ?: "") == k
                box.addView(sheetRow((if (k.isEmpty()) "기본" else k) + if (now) "  ✓" else "", desc, R.drawable.ic_skill) {
                    prefs.edit().putString("style", k).apply()
                    NaoBrain.forgetConversation()
                    d.dismiss(); toast("말투를 바꿨어요")
                })
            }
        }
    }

    private fun voiceSheet() {
        sheet("목소리") { box, d ->
            val rates = listOf(0.8f, 1.0f, 1.2f, 1.4f)
            val pitches = listOf(0.85f, 1.0f, 1.15f)
            val r = prefs.getFloat("ttsRate", 1.0f); val p = prefs.getFloat("ttsPitch", 1.0f)
            box.addView(sheetRow("빠르기", "지금 ${"%.1f".format(r)}배 · 누르면 바뀌어요", R.drawable.ic_speaker) {
                prefs.edit().putFloat("ttsRate", rates[(rates.indexOf(r).coerceAtLeast(0) + 1) % rates.size]).apply(); d.dismiss(); voiceSheet(); speak("안녕, 나는 나오야.")
            })
            box.addView(sheetRow("높낮이", (if (p < 1f) "낮게" else if (p > 1f) "높게" else "보통") + " · 누르면 바뀌어요", R.drawable.ic_speaker) {
                prefs.edit().putFloat("ttsPitch", pitches[(pitches.indexOf(p).coerceAtLeast(0) + 1) % pitches.size]).apply(); d.dismiss(); voiceSheet(); speak("안녕, 나는 나오야.")
            })
            box.addView(text("음성 대화: 입력창의 마이크를 길게 누르면 켜지고 꺼져요. 켜 두면 내가 답을 읽어 준 뒤 바로 다시 들어요.", 13f, SUB, line = 1.4f).apply { setPadding(dp(4), dp(12), 0, 0) })
        }
    }

    private fun briefSheet() {
        sheet("아침 브리핑") { box, d ->
            val id = prefs.getInt("briefId", 0)
            val on = id != 0 && Reminders.get(this, id) != null
            val hour = prefs.getInt("briefHour", 8)
            val city = prefs.getString("briefCity", "서울") ?: "서울"
            box.addView(text("매일 정한 시간에 날씨·오늘 일정·알림을 정리해서 알림으로 보내 줘요. 앱이 꺼져 있어도 돼요.", 14f, SUB, line = 1.4f))
            box.addView(sheetRow(if (on) "켜짐 · 끄기" else "꺼짐 · 켜기", "매일 오전 ${hour}시", R.drawable.ic_bell) {
                if (on) { Reminders.remove(this, id); prefs.edit().putInt("briefId", 0).apply() } else setBriefing(hour)
                d.dismiss(); briefSheet()
            })
            box.addView(sheetRow("시간 바꾸기", "6시 → 7시 → 8시 → 9시", R.drawable.ic_bell) {
                val nh = listOf(6, 7, 8, 9).let { it[(it.indexOf(hour).coerceAtLeast(0) + 1) % it.size] }
                prefs.edit().putInt("briefHour", nh).apply()
                if (on) { Reminders.remove(this, id); setBriefing(nh) }
                d.dismiss(); briefSheet()
            })
            val f = field(city, "날씨 볼 지역 (예: 서울, 청주)")
            box.addView(f, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
            box.addView(buttonsRow(pill("지금 받아 보기", false) { d.dismiss(); input.setText("오늘 브리핑 해줘"); onSendOrStop() },
                pill("지역 저장", true) { prefs.edit().putString("briefCity", f.text.toString().trim().ifEmpty { "서울" }).apply(); toast("저장했어요") }),
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })
        }
    }

    private fun setBriefing(hour: Int) {
        askNotiPermission(); keepAwake()
        if (checkSelfPermission(android.Manifest.permission.READ_CALENDAR) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(android.Manifest.permission.READ_CALENDAR, android.Manifest.permission.WRITE_CALENDAR), 31)
        var at = java.time.LocalDate.now().atTime(hour, 0)
        if (!at.isAfter(java.time.LocalDateTime.now())) at = at.plusDays(1)
        val r = Reminders.add(this, at, "아침 브리핑", kind = "brief", repeat = "daily")
        prefs.edit().putInt("briefId", r.id).apply()
        toast("매일 오전 ${hour}시에 브리핑할게요")
    }

    private fun vaultSheet() {
        sheet("금고") { box, d ->
            box.addView(text("로그인 카드에서 '금고에 저장'을 켜면 여기 생겨요. 아이디·비밀번호는 이 폰 안에서만 암호화돼서 보관되고, 꺼낼 때 지문이나 화면 잠금으로 확인해요. 나오 두뇌에게는 절대 보내지 않아요.", 14f, SUB, line = 1.4f))
            val list = Vault.sites(this)
            if (list.isEmpty()) box.addView(text("저장된 로그인 정보가 없어요.", 15f, SUB).apply { setPadding(0, dp(14), 0, dp(4)) })
            list.forEach { (site, hint) ->
                box.addView(sheetRow(site, "아이디 $hint · 누르면 지우기", R.drawable.ic_lock) {
                    d.dismiss()
                    confirmSheet("금고에서 지우기", "$site 로그인 정보를 지울까요?", "지우기") { Vault.remove(this, site); toast("지웠어요") }
                })
            }
        }
    }

    private fun permissionSheet() {
        sheet("권한") { box, d ->
            fun row(label: String, desc: String, vararg ps: String) {
                val ok = ps.all { checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED }
                box.addView(sheetRow(label + if (ok) "  ✓" else "", if (ok) "허용됨" else desc, R.drawable.ic_settings) {
                    d.dismiss(); if (!ok) requestPermissions(ps.toList().toTypedArray(), 31)
                })
            }
            row("캘린더", "일정 보기·넣기, 아침 브리핑", android.Manifest.permission.READ_CALENDAR, android.Manifest.permission.WRITE_CALENDAR)
            row("연락처", "이름으로 전화·문자", android.Manifest.permission.READ_CONTACTS)
            row("전화 걸기", "확인 후 바로 전화 (없으면 전화 앱에 번호만 넣음)", android.Manifest.permission.CALL_PHONE)
            row("위치", "지금 있는 곳 날씨, 근처 찾기, 내 위치", android.Manifest.permission.ACCESS_COARSE_LOCATION, android.Manifest.permission.ACCESS_FINE_LOCATION)
            // 특별 권한 (설정 화면에서 켬)
            val nm = getSystemService(android.app.NotificationManager::class.java)
            val dndOk = nm.isNotificationPolicyAccessGranted
            box.addView(sheetRow("방해 금지 권한" + if (dndOk) "  ✓" else "", if (dndOk) "허용됨" else "무음 모드·방해 금지 켜고 끄기", R.drawable.ic_settings) {
                d.dismiss(); try { startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) } catch (_: Throwable) {}
            })
            val wsOk = android.provider.Settings.System.canWrite(this)
            box.addView(sheetRow("시스템 설정 변경" + if (wsOk) "  ✓" else "", if (wsOk) "허용됨" else "화면 밝기 바꾸기", R.drawable.ic_settings) {
                d.dismiss(); try { startActivity(Intent(android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName"))) } catch (_: Throwable) {}
            })
            val nlOk = NotiListener.enabled(this)
            box.addView(sheetRow("알림 접근" + if (nlOk) "  ✓" else "", if (nlOk) "허용됨" else "받은 알림 정리 ('카톡 뭐 왔어')", R.drawable.ic_bell) {
                d.dismiss(); try { startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } catch (_: Throwable) {}
            })
            if (Build.VERSION.SDK_INT >= 33) row("알림", "알림 예약, 끝나면 알림, 브리핑", android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // ═════════════════════════ 말로 하기, 읽어 주기, 다시 답하기, 알림 ═════════════════════════

    private fun startVoice() {
        val i = Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
            putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "나오에게 말해 줘")
        }
        try { startActivityForResult(i, REQ_VOICE) } catch (_: Throwable) { toast("이 폰에서 음성 입력 앱을 찾지 못했어요") }
    }

    private var tts: android.speech.tts.TextToSpeech? = null
    private var ttsReady = false
    private var speakingText: String? = null

    /** 답을 소리 내어 읽기 (폰 안의 음성 엔진). 읽는 중에 다시 누르면 멈춤. then: 다 읽은 뒤 할 일 */
    private fun speak(raw: String, then: (() -> Unit)? = null) {
        val t = tts
        if (then == null && t != null && t.isSpeaking && speakingText == raw) { t.stop(); speakingText = null; return }
        // 코드 상자와 주소는 빼고 읽는다
        val plain = raw.split("```").filterIndexed { i, _ -> i % 2 == 0 }.joinToString(" 코드는 화면에서 봐 줘. ")
            .replace(Regex("https?://\\S+"), "").replace(Regex("[#*`>_|]"), " ").trim()
        if (plain.isEmpty()) { then?.invoke(); return }
        speakingText = raw
        afterSpeak = then
        fun say(e: android.speech.tts.TextToSpeech) {
            e.setSpeechRate(prefs.getFloat("ttsRate", 1.0f))
            e.setPitch(prefs.getFloat("ttsPitch", 1.0f))
            e.speak(plain, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "nao")
        }
        if (t == null) {
            tts = android.speech.tts.TextToSpeech(this) { st ->
                ttsReady = st == android.speech.tts.TextToSpeech.SUCCESS
                if (ttsReady) {
                    tts?.language = java.util.Locale.KOREAN
                    tts?.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                        override fun onStart(id: String?) {}
                        override fun onDone(id: String?) { ui.post { val f = afterSpeak; afterSpeak = null; f?.invoke() } }
                        @Deprecated("old") override fun onError(id: String?) { ui.post { val f = afterSpeak; afterSpeak = null; f?.invoke() } }
                    })
                    tts?.let { say(it) }
                } else ui.post { toast("음성으로 읽을 수 없어요 (음성 엔진 없음)"); then?.invoke() }
            }
        } else if (ttsReady) say(t) else then?.invoke()
    }

    override fun onDestroy() {
        try { tts?.shutdown() } catch (_: Throwable) {}
        super.onDestroy()
    }

    /** 마지막 답만 다시 받는다: 마지막 질문과 답을 지우고 같은 질문을 다시 보낸다 */
    private fun regenerate(box: LinearLayout) {
        if (!isIdle()) return
        val room = store.current
        val msgs = room.messages
        if (chatList.getChildAt(chatList.childCount - 1) !== box || msgs.size < 2 || msgs.last().fromUser) {
            toast("마지막 답만 다시 받을 수 있어요"); return
        }
        val q = msgs[msgs.size - 2]
        if (!q.fromUser) { toast("마지막 답만 다시 받을 수 있어요"); return }
        msgs.removeAt(msgs.size - 1); msgs.removeAt(msgs.size - 1)
        store.saveRoom(room)
        chatList.removeView(box)
        if (chatList.childCount > 0) chatList.removeViewAt(chatList.childCount - 1)  // 내 말풍선
        // 대화 기록이 바뀌었으니 두뇌의 대화도 새로 연다
        NaoBrain.forgetConversation()
        if (q.image != null && java.io.File(q.image).exists()) setImage(q.image)
        input.setText(q.text)
        onSendOrStop()
    }

    private fun askNotiPermission() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 21)
    }

    /** 앱 밖에 있을 때 일이 끝나면 알림으로 알려 준다 */
    private fun notifyIfAway(title: String, body: String) {
        if (prefs.getBoolean("inFront", true) || !prefs.getBoolean("notifyDone", true)) return
        val one = body.split("```").first().trim().take(300).ifEmpty { "앱에서 확인해 줘" }
        Reminders.notify(this, Reminders.CHANNEL_DONE, 1001, title, one)
    }

    /** 예약한 알림 목록 */
    private fun reminderSheet() {
        sheet("알림 예약") { box, d ->
            val list = Reminders.all(this).filter { it.at > System.currentTimeMillis() }
            box.addView(text("나오에게 \"10분 뒤에 알려줘\", \"내일 아침 8시에 깨워줘\"처럼 말하면 여기 생겨요. 누르면 지울 수 있어요.", 14f, SUB, line = 1.4f))
            if (list.isEmpty()) box.addView(text("예약된 알림이 없어요.", 15f, SUB).apply { setPadding(0, dp(14), 0, dp(4)) })
            list.forEach { r ->
                val at = java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(r.at), java.time.ZoneId.systemDefault())
                box.addView(sheetRow(r.msg, Reminders.pretty(at), R.drawable.ic_bell) {
                    d.dismiss()
                    confirmSheet("알림 지우기", "'${r.msg}' 알림을 지울까요?", "지우기") { Reminders.remove(this, r.id); toast("지웠어요"); reminderSheet() }
                })
            }
        }
    }

    /** 설정 */
    private fun settingsSheet() {
        sheet("설정") { box, d ->
            val ver = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (_: Throwable) { "?" }
            box.addView(sheetRow("두뇌", "Gemma 4 E4B · ${if (prefs.getBoolean("cpuOnly", false)) "CPU" else "GPU"}", R.drawable.ic_logo) { d.dismiss(); brainPicker() })
            val awake = prefs.getBoolean("keepAwake", true)
            box.addView(sheetRow("앱 나가도 깨어 있기", if (awake) "켜짐 · 알림이 떠 있는 동안 두뇌가 안 꺼져요" else "꺼짐 · 앱을 나가면 두뇌가 꺼질 수 있어요", R.drawable.ic_settings) {
                prefs.edit().putBoolean("keepAwake", !awake).apply()
                if (awake) try { startService(Intent(this, NaoService::class.java).setAction(NaoService.ACTION_QUIET)) } catch (_: Throwable) {}
                else keepAwake()
                d.dismiss(); settingsSheet()
            })
            val noti = prefs.getBoolean("notifyDone", true)
            box.addView(sheetRow("끝나면 알림 받기", if (noti) "켜짐 · 앱 밖에 있을 때 나오가 끝내면 알려 줘요" else "꺼짐", R.drawable.ic_bell) {
                prefs.edit().putBoolean("notifyDone", !noti).apply()
                if (!noti) askNotiPermission()
                d.dismiss(); settingsSheet()
            })
            box.addView(sheetRow("알림 예약", "${Reminders.all(this).count { it.at > System.currentTimeMillis() }}개", R.drawable.ic_bell) { d.dismiss(); reminderSheet() })
            box.addView(sheetRow("아침 브리핑", if (prefs.getInt("briefId", 0) != 0) "켜짐 · 매일 오전 ${prefs.getInt("briefHour", 8)}시" else "꺼짐", R.drawable.ic_bell) { d.dismiss(); briefSheet() })
            box.addView(sheetRow("말투", (prefs.getString("style", "") ?: "").ifEmpty { "기본" }, R.drawable.ic_skill) { d.dismiss(); styleSheet() })
            box.addView(sheetRow("목소리", "읽어 주기 빠르기·높낮이, 음성 대화", R.drawable.ic_speaker) { d.dismiss(); voiceSheet() })
            val fast = prefs.getBoolean("fastMtp", false)
            box.addView(sheetRow("빠른 답 (실험)", if (fast) "켜짐 · 여러 글자를 미리 짐작해서 더 빨리 답해요 (두뇌를 다시 깨움)" else "꺼짐 · 켜면 답이 더 빨라질 수 있어요. 문제 생기면 다시 끄면 돼요", R.drawable.ic_logo) {
                d.dismiss()
                if (NaoBrain.busy || agentRunning || NaoBrain.state == NaoBrain.State.LOADING) { toast("지금 하는 일이 끝난 뒤에 바꿀 수 있어요"); return@sheetRow }
                prefs.edit().putBoolean("fastMtp", !fast).apply()
                status.text = "다시 깨우는 중"
                NaoBrain.unload { ui.post { startBrain() } }
            })
            val autoLed = Life.autoLedgerOn(this)
            box.addView(sheetRow("카드 결제 알림 → 가계부", if (autoLed) "켜짐 · 카드·은행 결제 알림이 오면 가계부에 자동으로 적어요" else "꺼짐 · 켜면 결제 알림의 금액·가게를 가계부에 적어요 (알림 접근 필요)", R.drawable.ic_file) {
                Life.setAutoLedger(this, !autoLed)
                if (!autoLed && !NotiListener.enabled(this)) toast("알림 접근도 켜 주세요 (권한 화면)")
                d.dismiss(); settingsSheet()
            })
            val auto = prefs.getBoolean("autoRun", true)
            box.addView(sheetRow("파이썬 코드 바로 실행", if (auto) "켜짐 · 답의 파이썬 코드를 돌려서 결과까지 보여 줘요" else "꺼짐 · '실행'을 눌러야 돌려요", R.drawable.ic_refresh) {
                prefs.edit().putBoolean("autoRun", !auto).apply(); d.dismiss(); settingsSheet()
            })
            box.addView(sheetRow("금고", "${Vault.sites(this).size}개 사이트 · 로그인 정보 보관", R.drawable.ic_lock) { d.dismiss(); vaultSheet() })
            box.addView(sheetRow("글자 크기", when { textScale < 0.95f -> "작게"; textScale < 1.05f -> "보통"; textScale < 1.2f -> "크게"; else -> "아주 크게" }, R.drawable.ic_settings) { d.dismiss(); textSizeSheet() })
            box.addView(sheetRow("받은 알림 정리", if (NotiListener.enabled(this)) "켜짐 · '알림 요약해줘'라고 말해 봐요" else "꺼짐 · 누르면 '알림 접근' 설정이 열려요", R.drawable.ic_bell) {
                d.dismiss()
                if (NotiListener.enabled(this)) confirmSheet("받은 알림 정리", "모아 둔 알림 기록을 지울까요? (알림 접근을 끄려면 폰 설정에서)", "기록 지우기") { NotiListener.clear(this); toast("지웠어요") }
                else try { startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } catch (_: Throwable) { toast("설정을 열 수 없어요") }
            })
            box.addView(sheetRow("홈 화면 위젯 · 빠른 설정", "홈 화면을 길게 눌러 '나오' 위젯을 놓거나, 위에서 내리는 빠른 설정에 '나오에게 말하기'를 추가해요", R.drawable.ic_mic) { d.dismiss() })
            box.addView(sheetRow("권한", "캘린더 · 연락처 · 전화 · 알림", R.drawable.ic_settings) { d.dismiss(); permissionSheet() })
            box.addView(sheetRow("브라우저 로그인 정보 지우기", "나오 브라우저에서 로그인한 사이트가 모두 로그아웃돼요", R.drawable.ic_globe, danger = true) {
                d.dismiss()
                confirmSheet("로그인 정보 지우기", "나오 브라우저의 쿠키와 사이트 저장 정보를 모두 지울까요?", "지우기") {
                    android.webkit.CookieManager.getInstance().removeAllCookies(null)
                    android.webkit.CookieManager.getInstance().flush()
                    android.webkit.WebStorage.getInstance().deleteAllData()
                    webView?.clearCache(true)
                    toast("지웠어요")
                }
            })
            box.addView(text("나오 $ver · 인터넷 없이 폰 안에서 생각해요", 12f, SUB).apply { setPadding(dp(4), dp(14), 0, 0) })
        }
    }

    // ═════════════════════════ 사진 ═════════════════════════

    private fun pickImage() {
        val i = if (Build.VERSION.SDK_INT >= 33) Intent(android.provider.MediaStore.ACTION_PICK_IMAGES)
        else Intent(Intent.ACTION_GET_CONTENT).apply { type = "image/*"; addCategory(Intent.CATEGORY_OPENABLE) }
        try { startActivityForResult(i, REQ_PICK_IMAGE) } catch (_: Throwable) { toast("사진 고르는 화면을 열 수 없어요") }
    }

    private fun setImage(path: String?) {
        pickedImage = path
        if (path == null) { attachRow.visibility = View.GONE; attachThumb.setImageDrawable(null) }
        else {
            pickedFile = null
            fileChip.visibility = View.GONE
            attachThumb.visibility = View.VISIBLE
            attachRow.getChildAt(1)?.visibility = View.VISIBLE
            attachThumb.setImageBitmap(android.graphics.BitmapFactory.decodeFile(path, android.graphics.BitmapFactory.Options().apply { inSampleSize = 4 }))
            attachRow.visibility = View.VISIBLE
        }
        refreshButtons()
    }

    /** 고른 사진을 1024픽셀 이하로 줄여서 앱 폴더에 저장한다 (두뇌가 읽기 좋게) */
    private fun importImage(uri: Uri) {
        Thread {
            val path = try {
                val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, opts) }
                var sample = 1
                while (maxOf(opts.outWidth, opts.outHeight) / sample > 2048) sample *= 2
                val bmp0 = contentResolver.openInputStream(uri)?.use {
                    android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
                } ?: throw RuntimeException("사진을 열 수 없음")
                val scale = minOf(1f, 1024f / maxOf(bmp0.width, bmp0.height))
                val bmp = if (scale < 1f) android.graphics.Bitmap.createScaledBitmap(bmp0, (bmp0.width * scale).toInt(), (bmp0.height * scale).toInt(), true) else bmp0
                val dir = File(filesDir, "images").apply { mkdirs() }
                val f = File(dir, "img-${System.currentTimeMillis()}.jpg")
                f.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, it) }
                f.path
            } catch (e: Throwable) { ui.post { toast("사진을 못 넣었어요: ${e.message}") }; null }
            if (path != null) ui.post { setImage(path) }
        }.start()
    }

    // ═════════════════════════ 아래에서 올라오는 시트 (애플 느낌) ═════════════════════════

    /** 둥근 시트를 띄운다. build 안에서 내용(box)을 채운다. */
    private fun sheet(title: String?, build: (LinearLayout, Dialog) -> Unit): Dialog {
        val d = Dialog(this)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(BG)
                val r = dp(26).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            setPadding(dp(20), dp(10), dp(20), dp(24))
        }
        // 손잡이
        box.addView(View(this).apply { background = rounded(DISABLED, 3) },
            LinearLayout.LayoutParams(dp(38), dp(5)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(14) })
        if (title != null) box.addView(text(title, 18f, TEXT, fBold), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(12) })
        build(box, d)
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(box) }
        d.setContentView(scroll)
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(MATCH_PARENT, WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            setWindowAnimations(android.R.style.Animation_InputMethod)
            setDimAmount(0.35f)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        d.show()
        return d
    }

    /** 시트 안의 한 줄 (아이콘 + 글) */
    private fun sheetRow(label: String, sub: String? = null, iconRes: Int? = null, danger: Boolean = false, onClick: () -> Unit) =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = rounded(SURFACE, 14)
            if (iconRes != null) addView(icon(iconRes, if (danger) RED else TEXT, 20).apply {
                (layoutParams as LinearLayout.LayoutParams).rightMargin = dp(12)
            })
            val col = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
            col.addView(text(label, 16f, if (danger) RED else TEXT, fSemi).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
            if (sub != null) col.addView(text(sub, 13f, SUB, line = 1.3f).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END },
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(3) })
            addView(col, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            pressable(onClick)
        }

    private fun LinearLayout.addRow(v: View) = addView(v, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })

    private fun field(value: String, hintText: String, lines: Int = 1) = EditText(this).apply {
        setText(value)
        hint = hintText
        setHintTextColor(SUB)
        setTextColor(TEXT)
        typeface = fRegular
        textSize = 16f
        background = rounded(SURFACE, 14)
        setPadding(dp(14), dp(13), dp(14), dp(13))
        if (Build.VERSION.SDK_INT >= 29) textCursorDrawable = rounded(BLUE, 1).apply { setSize(dp(2), dp(20)) }
        if (lines > 1) {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = lines
            gravity = Gravity.TOP or Gravity.START
        } else inputType = InputType.TYPE_CLASS_TEXT
    }

    private fun buttonsRow(vararg buttons: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        buttons.forEachIndexed { i, b ->
            addView(b, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (i > 0) leftMargin = dp(10) })
        }
    }

    private fun confirmSheet(title: String, msg: String, okText: String, onOk: () -> Unit) {
        sheet(title) { box, d ->
            box.addView(text(msg, 15f, SUB, line = 1.4f))
            box.addView(buttonsRow(
                pill("취소", false) { d.dismiss() },
                pill(okText, true) { d.dismiss(); onOk() }.apply { background = rounded(RED, 16) },
            ), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(20) })
        }
    }

    // ═════════════════════════ 대화방 ═════════════════════════

    private fun onNewRoom() {
        if (!isIdle()) return
        // 지금 방이 비어 있으면 새로 만들지 않고 그대로 쓴다
        if (store.current.messages.isNotEmpty()) store.newRoom()
        hideKeyboard()
        closePanel()
        renderRoom()
        input.setText("")
    }

    private fun openRoom(room: Store.Room) {
        if (room.id == store.currentId) { closePanel(); return }
        if (!isIdle()) return
        store.currentId = room.id
        closePanel()
        renderRoom()
    }

    private fun roomMenu(room: Store.Room = store.current) {
        hideKeyboard()
        sheet(room.title) { box, d ->
            box.addView(sheetRow("이름 바꾸기", iconRes = R.drawable.ic_new_chat) { d.dismiss(); renameRoom(room) })
            box.addView(sheetRow("공유하기", "카톡, 메모 등으로 보내기", R.drawable.ic_export) { d.dismiss(); shareText(store.exportRoom(room), room.title) })
            box.addView(sheetRow("파일로 저장", ".md 파일로 저장 위치 고르기", R.drawable.ic_copy) {
                d.dismiss(); exportTarget = room; saveFile("나오-${safeName(room.title)}.md", REQ_SAVE_ROOM)
            })
            box.addView(sheetRow("이 대화 지우기", danger = true, iconRes = R.drawable.ic_stop) { d.dismiss(); confirmDelete(room) })
        }
    }

    private fun renameRoom(room: Store.Room) {
        sheet("이름 바꾸기") { box, d ->
            val e = field(room.title, "대화 이름")
            box.addView(e)
            box.addView(pill("저장", true) {
                val t = e.text.toString().trim()
                if (t.isNotEmpty()) { room.title = t; store.saveRoom(room); updateStatus(); refreshPanel() }
                d.dismiss()
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(16) })
        }
    }

    private fun confirmDelete(room: Store.Room) {
        if (room.id == store.currentId && !isIdle()) return
        confirmSheet("이 대화를 지울까요?", "'${room.title}' 대화가 완전히 지워져요. 되돌릴 수 없어요.", "지우기") {
            val wasCurrent = room.id == store.currentId
            store.deleteRoom(room)
            if (wasCurrent) renderRoom()
            refreshPanel()
        }
    }

    // ═════════════════════════ 내보내기 ═════════════════════════

    private var exportTarget: Store.Room? = null

    private fun safeName(t: String) = t.replace(Regex("[^0-9A-Za-z가-힣 _-]"), "").trim().take(30).ifEmpty { "대화" }

    private fun shareText(t: String, title: String) {
        val i = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "나오 대화: $title")
            putExtra(Intent.EXTRA_TEXT, t)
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
        if (requestCode == REQ_VOICE) {
            val said = data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (resultCode == RESULT_OK && !said.isNullOrBlank()) {
                input.setText(said)
                onSendOrStop()   // 말한 걸 바로 보낸다 (일하는 중이면 중간에 말 걸기)
            } else if (voiceMode) { voiceMode = false; refreshMic(); toast("음성 대화를 끝냈어요") }
            return
        }
        if (requestCode == REQ_CAMERA) {
            val u = photoUri ?: return
            photoUri = null
            if (resultCode == RESULT_OK) importImage(u) else try { contentResolver.delete(u, null, null) } catch (_: Throwable) {}
            return
        }
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        if (requestCode == REQ_PICK_IMAGE) { importImage(uri); return }
        if (requestCode == REQ_PICK_FILE) {
            toast("파일 읽는 중…")
            Thread {
                val doc = try { Files.read(this, uri) } catch (e: Throwable) { Files.Doc(Files.nameOf(this, uri), "(파일을 읽지 못했어: ${e.message})") }
                ui.post { setFile(doc) }
            }.start()
            return
        }
        val t = when (requestCode) {
            REQ_SAVE_ROOM -> exportTarget?.let { store.exportRoom(it) }
            REQ_SAVE_ALL -> store.exportAll()
            else -> null
        } ?: return
        try {
            contentResolver.openOutputStream(uri)?.use { it.write(t.toByteArray()) }
            toast("저장했어요")
        } catch (e: Throwable) { toast("저장 실패: ${e.message}") }
    }

    // ═════════════════════════ 기억 관리 ═════════════════════════

    private val folderInfo = linkedMapOf(
        "나" to "나에 대한 것 (학교, 하는 일, 계획)",
        "취향" to "좋아하는 것, 습관",
        "나오에게" to "나오가 이렇게 해 줬으면 하는 것",
        "사람" to "주변 사람마다 따로",
        "하는 일" to "프로젝트나 맡은 일마다 따로",
        "기타" to "분류하기 애매한 것",
    )

    /** 기억 첫 화면: 폴더 목록 (클로드처럼 나눠서 저장) */
    private fun memoryManager() {
        sheet("기억") { box, d ->
            box.addView(text("나오가 모든 대화에서 알고 있는 것들이에요. 대화하면서 나오가 스스로 폴더에 나눠 저장해요.", 14f, SUB, line = 1.4f))
            folderInfo.forEach { (folder, desc) ->
                val paths = store.memory.keys.filter { it == folder || it.startsWith("$folder/") }
                val count = paths.sumOf { store.memory[it]?.size ?: 0 }
                val sub = if (folder == "사람" || folder == "하는 일") {
                    val names = paths.map { it.substringAfter('/') }
                    if (names.isEmpty()) desc else names.joinToString(", ")
                } else desc
                box.addView(sheetRow("$folder  ·  $count", sub, R.drawable.ic_memory) { d.dismiss(); folderSheet(folder) })
            }
        }
    }

    /** 폴더 하나: 사람/하는 일은 이름별로 묶어서, 나머지는 사실 목록 */
    private fun folderSheet(folder: String) {
        val hasSub = folder == "사람" || folder == "하는 일"
        sheet(folder) { box, d ->
            box.addView(text(folderInfo[folder] ?: "", 14f, SUB))
            val paths = store.memory.keys.filter { it == folder || it.startsWith("$folder/") }.sorted()
            if (paths.isEmpty()) box.addView(text("아직 비어 있어요.", 15f, SUB).apply { setPadding(0, dp(12), 0, dp(4)) })
            paths.forEach { p ->
                val list = store.memory[p] ?: return@forEach
                if (hasSub) box.addView(text(p.substringAfter('/'), 14f, TEXT, fBold),
                    LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(14) })
                list.forEachIndexed { i, f -> box.addView(sheetRow(f) { d.dismiss(); editMemory(p, i) }) }
            }
            box.addView(buttonsRow(
                pill("뒤로", false) { d.dismiss(); memoryManager() },
                pill("추가", true) { d.dismiss(); editMemory(if (hasSub) "$folder/" else folder, -1) },
            ), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(18) })
        }
    }

    private fun editMemory(path: String, index: Int) {
        val folder = path.substringBefore('/')
        val hasSub = folder == "사람" || folder == "하는 일"
        val list = store.memory[path]
        sheet(if (index >= 0) "기억 고치기" else "기억 추가") { box, d ->
            val nameField = if (hasSub) field(path.substringAfter('/', ""),
                if (folder == "사람") "누구 (예: 친구)" else "어떤 일 (예: 동아리 발표)") else null
            if (nameField != null) box.addView(nameField)
            val e = field(if (index >= 0 && list != null) list[index] else "", "예: 고양이 두 마리를 키움", 2)
            box.addView(e, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
            val save = pill("저장", true) {
                val t = e.text.toString().trim()
                val target = if (nameField != null) "$folder/" + nameField.text.toString().trim().ifEmpty { "기타" } else folder
                if (t.isNotEmpty()) {
                    if (index >= 0 && list != null) list.removeAt(index)
                    store.memory.getOrPut(target) { mutableListOf() }.add(t)
                    store.saveMemory(); updateStatus()
                }
                d.dismiss(); folderSheet(folder)
            }
            val row = if (index >= 0 && list != null) buttonsRow(
                pill("지우기", false) { list.removeAt(index); store.saveMemory(); updateStatus(); d.dismiss(); folderSheet(folder) }
                    .apply { setTextColor(RED) },
                save,
            ) else buttonsRow(save)
            box.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(16) })
        }
    }

    // ═════════════════════════ 스킬 관리 ═════════════════════════

    private fun skillManager() {
        sheet("스킬") { box, d ->
            box.addView(text("정해 둔 방식대로 나오가 일하게 해요.\n채팅에 /이름 으로 한 번 쓰거나, 대화방 메뉴에서 계속 켜 둘 수 있어요.", 14f, SUB, line = 1.4f))
            if (store.skills.isEmpty()) box.addView(text("아직 스킬이 없어요.", 15f, SUB).apply { setPadding(0, dp(12), 0, dp(4)) })
            store.skills.forEachIndexed { i, s ->
                box.addView(sheetRow("/" + s.name.replace(" ", ""), s.whenToUse.ifEmpty { null }, R.drawable.ic_skill) { d.dismiss(); editSkill(i) })
            }
            box.addView(pill("스킬 만들기", true) { d.dismiss(); editSkill(-1) },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(18) })
        }
    }

    private fun editSkill(index: Int) {
        val sk = if (index >= 0) store.skills[index] else null
        sheet(if (sk != null) "스킬 고치기" else "스킬 만들기") { box, d ->
            val name = field(sk?.name ?: "", "이름 (예: 요약)")
            val whenUse = field(sk?.whenToUse ?: "", "언제 쓰는지 (예: 긴 글을 정리할 때)")
            val ins = field(sk?.instructions ?: "", "나오가 따를 지시문", 5)
            listOf(
                "이름" to name, "언제 쓰는지" to whenUse, "지시문" to ins,
            ).forEach { (label, v) ->
                box.addView(text(label, 13f, SUB, fSemi), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(10); bottomMargin = dp(6) })
                box.addView(v, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
            val save = pill("저장", true) {
                val n = name.text.toString().trim()
                val i = ins.text.toString().trim()
                if (n.isEmpty() || i.isEmpty()) { toast("이름과 지시문은 꼭 써 주세요"); return@pill }
                if (sk != null) { sk.name = n; sk.whenToUse = whenUse.text.toString().trim(); sk.instructions = i }
                else store.skills.add(Store.Skill(store.newSkillId(), n, whenUse.text.toString().trim(), i))
                store.saveSkills(); updateStatus(); d.dismiss(); skillManager()
            }
            val row = if (sk != null) buttonsRow(
                pill("지우기", false) {
                    store.skills.removeAt(index); store.saveSkills()
                    store.rooms.forEach { r -> if (r.skills.remove(sk.id)) store.saveRoom(r) }
                    updateStatus(); d.dismiss(); skillManager()
                }.apply { setTextColor(RED) },
                save,
            ) else buttonsRow(save)
            box.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(18) })
        }
    }

    // ═════════════════════════ 왼쪽 대화 목록 ═════════════════════════

    private fun openPanel() {
        if (panel != null) return
        hideKeyboard()
        val scrim = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#59000000"))
            setOnClickListener { closePanel() }
        }
        val w = (resources.displayMetrics.widthPixels * 0.82).toInt().coerceAtMost(dp(380))
        val side = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(SURFACE)
                val r = dp(26).toFloat()
                cornerRadii = floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f)
            }
            isClickable = true
            elevation = dp(16).toFloat()
            // 패널은 위 여백(상태바)을 직접 챙긴다
            setPadding(dp(12), dp(16), dp(12), dp(12))
        }
        scrim.addView(side, FrameLayout.LayoutParams(w, MATCH_PARENT))
        frame.addView(scrim, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        panel = scrim
        fillPanel(side)
        // 왼쪽에서 미끄러져 들어오기
        scrim.alpha = 0f
        scrim.animate().alpha(1f).setDuration(180).start()
        side.translationX = -w.toFloat()
        side.animate().translationX(0f).setDuration(260).setInterpolator(DecelerateInterpolator(1.6f)).start()
        if (Build.VERSION.SDK_INT >= 33) {
            backCallback = OnBackInvokedCallback { closePanel() }.also {
                onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, it)
            }
        }
    }

    private fun closePanel() {
        val p = panel ?: return
        panel = null
        val side = p.getChildAt(0)
        side.animate().translationX(-side.width.toFloat()).setDuration(200).start()
        p.animate().alpha(0f).setDuration(200).withEndAction { frame.removeView(p) }.start()
        if (Build.VERSION.SDK_INT >= 33) backCallback?.let { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) }
        backCallback = null
    }

    private fun refreshPanel() {
        val p = panel ?: return
        val side = p.getChildAt(0) as LinearLayout
        side.removeAllViews()
        fillPanel(side)
    }

    private fun fillPanel(side: LinearLayout) {
        // 머리: 로고 + 나오
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(4), dp(8), dp(16))
        }
        head.addView(logo(dp(30)))
        head.addView(text("나오", 22f, TEXT, fBold), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = dp(10) })
        side.addView(head)

        // 새 대화 버튼 (흰 카드)
        side.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = rounded(BG, 16)
            setPadding(dp(14), dp(13), dp(14), dp(13))
            addView(icon(R.drawable.ic_new_chat, BLUE, 20))
            addView(text("새 대화", 16f, BLUE, fSemi), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = dp(10) })
            pressable { onNewRoom() }
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val search = field("", "대화 찾기").apply { setSingleLine(true); textSize = 14f }
        side.addView(search, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        side.addView(text("최근 대화", 12f, SUB, fSemi).apply { setPadding(dp(8), dp(16), 0, dp(6)) })
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun fillRooms(q: String) {
        list.removeAllViews()
        store.sortedRooms().filter { r -> q.isBlank() || r.title.contains(q, true) || r.messages.any { it.text.contains(q, true) } }.forEach { r ->
            val active = r.id == store.currentId
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(11), dp(12), dp(11))
                if (active) background = rounded(BG, 14)
                addView(text(r.title, 15f, if (active) BLUE else TEXT, if (active) fSemi else fRegular).apply {
                    maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                })
                addView(text(Store.fmt(r.updated) + " · " + r.messages.size + "개", 11f, SUB),
                    LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(3) })
                pressable { openRoom(r) }
                setOnLongClickListener { roomMenu(r); true }
            }
            list.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(2) })
        }
        if (list.childCount == 0) list.addView(text("찾는 대화가 없어요", 13f, SUB).apply { setPadding(dp(12), dp(10), 0, 0) })
        }
        fillRooms("")
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { fillRooms(s?.toString() ?: "") }
        })
        side.addView(ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(list) },
            LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        // 아래: 기억, 스킬, 모두 저장
        val foot = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(10), 0, 0) }
        fun footRow(res: Int, label: String, count: String?, onClick: () -> Unit) = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            addView(icon(res, TEXT, 20))
            addView(text(label, 15f, TEXT, fSemi), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = dp(12) })
            if (count != null) addView(text(count, 13f, SUB))
            pressable(onClick)
        }
        foot.addView(footRow(R.drawable.ic_check, "할 일", Todo.open(this).size.toString()) { closePanel(); todoSheet("todo") })
        foot.addView(footRow(R.drawable.ic_file, "메모", Todo.list(this, "note").size.toString()) { closePanel(); todoSheet("note") })
        val spent = try { Life.ledger(this).filter { !it.optBoolean("inc") }.filter { val d = java.time.Instant.ofEpochMilli(it.getLong("at")).atZone(java.time.ZoneId.systemDefault()).toLocalDate(); d.year == java.time.LocalDate.now().year && d.monthValue == java.time.LocalDate.now().monthValue }.sumOf { it.getLong("amt") } } catch (_: Throwable) { 0L }
        val working = try { Life.shifts(this).any { it.optLong("end") == 0L } } catch (_: Throwable) { false }
        // 생활 기록 바로가기 (0.4.7): 목록이 길어지지 않게 한 줄 단추로
        val lifeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(8), dp(4), dp(8), dp(8)) }
        listOf(
            (if (spent > 0) "가계부 " + Kit.n(spent) + "원" else "가계부") to "이번 달 가계부 보여줘",
            (if (working) "근무 · 출근 중" else "근무") to "이번 달 근무 기록 보여줘",
            "시간표" to "시간표 보여줘", "디데이" to "디데이 보여줘", "하루 정리" to "오늘 하루 정리해줘", "도움말" to "도움말",
        ).forEach { (label, say) ->
            lifeRow.addView(text(label, 13f, BLUE, fSemi).apply {
                background = rounded(CARD, 16, Color.parseColor("#BFDFFF"))
                setPadding(dp(12), dp(7), dp(12), dp(7))
                pressable { closePanel(); input.setText(say); onSendOrStop() }
            }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { rightMargin = dp(6) })
        }
        foot.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(lifeRow) })
        foot.addView(footRow(R.drawable.ic_globe, "브라우저 (로그인해 두기)", null) { closePanel(); openBrowser() })
        foot.addView(footRow(R.drawable.ic_memory, "기억", store.memoryCount().toString()) { memoryManager() })
        foot.addView(footRow(R.drawable.ic_skill, "스킬", store.skills.size.toString()) { skillManager() })
        foot.addView(footRow(R.drawable.ic_bell, "알림 예약", Reminders.all(this).count { it.at > System.currentTimeMillis() }.toString()) { closePanel(); reminderSheet() })
        foot.addView(footRow(R.drawable.ic_export, "모든 대화 파일로 저장", null) { saveFile("나오-전체대화.md", REQ_SAVE_ALL) })
        foot.addView(footRow(R.drawable.ic_settings, "설정", null) { closePanel(); settingsSheet() })
        foot.addView(text("대화를 길게 누르면 이름 바꾸기, 내보내기, 지우기", 11f, SUB).apply { setPadding(dp(12), dp(6), dp(12), 0) })
        side.addView(foot)
    }
}

/** 최대 폭이 있는 LinearLayout (메신저 말풍선) */
class MaxLinear(ctx: Context, private val maxW: Int) : LinearLayout(ctx) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = View.MeasureSpec.getSize(widthMeasureSpec)
        // 폭을 꽉 채우라는 말(EXACTLY)이면 최대 폭까지 '정확히', 아니면 최대 폭 '이하로'
        val spec = when (View.MeasureSpec.getMode(widthMeasureSpec)) {
            View.MeasureSpec.EXACTLY -> View.MeasureSpec.makeMeasureSpec(minOf(w, maxW), View.MeasureSpec.EXACTLY)
            View.MeasureSpec.AT_MOST -> View.MeasureSpec.makeMeasureSpec(minOf(w, maxW), View.MeasureSpec.AT_MOST)
            else -> View.MeasureSpec.makeMeasureSpec(maxW, View.MeasureSpec.AT_MOST)
        }
        super.onMeasure(spec, heightMeasureSpec)
    }
}
