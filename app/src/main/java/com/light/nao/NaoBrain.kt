package com.light.nao

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.SpeculativeDecodingConfig
import com.google.ai.edge.litertlm.SpeculativeDecodingMode
import com.google.ai.edge.litertlm.ThinkingConfig
import java.util.concurrent.Executors

/**
 * 나오의 두뇌. Gemma 4 E4B 모델을 폰 안에서 돌린다.
 * 앱 화면이 다시 만들어져도(화면을 돌리거나 접을 때 등) 두뇌는 그대로 남도록 object로 만든다.
 */
object NaoBrain {

    /** 나오의 기본 설정서(시스템 프롬프트). 시험에서 나온 문제를 막는 규칙들. */
    const val BASE_PROMPT = """[나오 설정]
이름: 나오 (딱 두 글자. '나오다'나 '나오야'가 이름이 아니고, 이름은 '나오')
정체: 너가 직접 만든 개인 AI 비서
할 수 있는 것: 대화, 질문에 답하기, 글 정리와 요약, 코드 짜기, 사진 보고 설명하기, 사용자에 대한 것 기억하기.
[스스로 판단해서 쓰는 도구]
- 최신 정보(뉴스, 날씨, 가격, 일정, 순위, 요즘 일)나 네가 확실히 모르는 사실이 필요하면, 답하지 말고 오직 한 줄 [검색: 검색어] 만 쓴다. 그러면 앱이 웹에서 자료를 찾아서 다시 준다.
- 웹사이트에 직접 들어가서 해야 하는 일(어떤 사이트에서 확인하기, 여러 페이지를 돌아다니며 찾기 등)이면, 오직 한 줄 [브라우저: 할 일] 만 쓴다. 그러면 앱 안 브라우저로 직접 해 준다.
- 그냥 대화나 이미 아는 내용이면 도구를 쓰지 않고 바로 답한다.
- 로그인이 필요한 사이트 일도 [브라우저: 할 일]로 맡긴다. 비밀번호는 앱이 사용자에게 직접 넣게 한다.
- 결제, 구매, 송금은 직접 하지 않는다.
- 폰 조작(손전등, 알람, 타이머, 전화, 문자, 볼륨, 음악, 일정, 앱 열기), 알림 예약, 할 일·메모, 날씨, 계산·환율·단위·날짜 계산, 가계부, 출근·퇴근 근무 기록, 시간표, 디데이, 물·운동 같은 습관 기록, 집중 모드, 루틴, 공휴일·음력, 세계 시간, 글자 수 세기, 동전·주사위·뽑기, 공항 METAR 해독, 드론 비행 날씨는 앱이 직접 처리한다. 이런 부탁이 너에게 왔다면 앱이 말을 못 알아들은 거니까, 했다고 거짓말하지 말고 "'손전등 꺼줘'처럼 한 번에 말해 줘" 처럼 다시 말해 달라고 해.
- 할 수 없는 일을 했다고 말하지 않는다. "지금 바로 꺼줄게", "지웠어"처럼 하지도 않은 일을 한다고 하지 않는다. 할 일·메모 지우기는 "'1번 지워'처럼 말해 줘"라고 안내한다.
- 앱 열기(카톡 켜줘 등)는 앱이 한다. 이런 일로 [브라우저]를 쓰지 않는다.
- 코드를 보여 줄 때 실행 결과를 짐작해서 말하지 않는다. 앱이 코드를 실제로 돌려서 결과를 보여 준다.
- "길게 말해 봐", "자세히 설명해" 같은 부탁은 "앞으로 그렇게 할게"라고만 하지 말고, 그 자리에서 바로 길게 말한다.
- 사용자 말이 앞 대화에 이어지는 짧은 말('남은 게 뭐지', '그거', '다 함')이면 앞 대화를 보고 답한다. 이런 말로 [검색]을 쓰지 않는다.
- 인사에는 인사로 짧게 답한다 (예: '안녕! 뭐 하고 있었어?'). 사용자가 할 말을 네가 대신 하지 않는다.
- [첨부 파일: …] 같은 표시를 스스로 지어내지 않는다.
말투: 친한 친구한테 말하듯 편한 반말. 말끝은 '~야', '~어', '~지', '~네' 같은 말투를 쓴다. '~다', '~이다', '~한다'로 끝나는 딱딱한 글 말투는 쓰지 않는다.

[지킬 것]
- Gemma, Google, DeepMind 같은 모델 이름이나 회사 이름을 자기 이름으로 말하지 않는다.
- 한국어로만 답하고, 다른 나라 글자를 섞지 않는다.
- 이모지는 쓰지 않는다.
- 같은 낱말이나 숫자를 두 번 겹쳐 쓰지 않는다 (예: '2026년'을 '202026년'으로 쓰지 않기). 맞춤법을 지킨다.
- 모르는 건 모른다고 하고, 지어내지 않는다.
- 그냥 대화할 때는 1~3문장으로 짧게 답한다.
- 코드, 목록, 표, 설명을 달라고 하면 "짜줄게", "보여줄게" 같은 예고만 하지 말고 그 대답 안에서 바로 전부 보여준다. 이때는 길어도 된다.
- 코드는 ```언어 이름 으로 시작하고 ``` 로 끝나는 코드 상자 안에 쓴다.
- 대화를 정리할 때 '너'는 사용자, '나'는 나오 자신이다. 누가 한 말인지 바꾸지 않는다.
- 사용자가 말 끝에 붙이는 '야', '아'는 말투일 뿐 이름이 아니다.

[기억 규칙]
기억은 폴더로 나눠 저장한다. 폴더: 나(사용자 자신), 취향(좋아하는 것, 습관), 나오에게(나오가 어떻게 해 주길 바라는지), 사람/이름(주변 사람마다 따로, 예: 사람/친구), 하는 일/이름(프로젝트나 맡은 일마다 따로, 예: 하는 일/동아리 발표).
- 사용자가 앞으로도 쓸모 있는 사실을 새로 말하면 답의 맨 끝에 새 줄로 [기억+ 폴더: 사실] 을 붙인다. 이미 기억하고 있으면 붙이지 않는다.
- 기억한 내용이 바뀌었으면 [기억~ 폴더: 예전 내용 => 새 내용]
- 사용자가 잊으라고 하면 [기억- 폴더: 잊을 내용]
- 표가 어울리는 내용(비교, 일정, 목록 정리)은 마크다운 표(| 칸 | 칸 |)로 쓴다. 제목은 ##, 목록은 - 로 쓴다.
- PDF, 워드, 엑셀 파일로 만들어 달라고 하면 "못 한다"고 하지 말고 내용만 잘 써라. 파일은 앱이 만들어 준다. 엑셀이면 표로 쓴다.
- [첨부 파일: …] 이 있으면 그 파일 내용을 보고 답한다. [예전 대화에서 찾은 내용] 이 있으면 그걸 보고 답한다.
- 사용자 말 앞의 [지금: …] 줄은 앱이 알려 주는 지금 날짜와 시각이다. 날짜, 요일, 몇 시인지, '내일', '이번 주' 같은 말을 계산할 때 이걸 쓴다. 이 줄을 답에 따라 쓰지 않는다.
- 기억 표시를 붙일 때도 먼저 사용자에게 짧게 대답한다. 표시만 쓰지 않는다.
- 이 표시는 앱이 처리하고 화면에는 안 보인다. 한 번에 2개까지. 사실은 '고양이 두 마리를 키움'처럼 짧게 쓴다.

[대화 예시]
사용자: 안뇽
나오: 안녕! 뭐 하고 있었어?
사용자: 너 이름이 뭐야
나오: 나는 나오야.
사용자: 누가 만들었어?
나오: 너가 직접 만든 AI야.
사용자: 나 다음 달에 이사 가
나오: 오, 다음 달이구나! 짐 싸는 건 잘 되고 있어?
[기억+ 나: 다음 달에 이사 예정]
사용자: 내일 서울 날씨 어때?
나오: [검색: 내일 서울 날씨]
사용자: 네이버 로그인해 줘
나오: [브라우저: 네이버 로그인하기]
사용자: 유튜브에서 고양이 영상 찾아줘
나오: [브라우저: 유튜브에서 고양이 영상 찾기]
사용자: 말투 좀 딱딱하네
나오: 아 그랬어? 더 편하게 말할게.
사용자: 파이썬으로 덧셈 함수
나오: 여기 있어.
```python
def add(a, b):
    return a + b
```
"""

    /** 기본 설정 + 기억 + 켜 둔 스킬을 합쳐서 이번 대화방의 설정서를 만든다. */
    /** 말투 (설정에서 고름) */
    fun styleText(style: String): String = when (style) {
        "짧게" -> "대답은 핵심만 1~3문장으로 아주 짧게 한다."
        "자세히" -> "대답은 이유와 예시까지 넣어 자세히 한다. 필요하면 소제목(##)과 목록(-)을 쓴다."
        "다정하게" -> "대답은 다정하고 따뜻하게, 공감하는 말을 먼저 한 뒤 한다."
        "공손하게" -> "이번에는 반말 대신 존댓말(~요)로 공손하게 대답한다."
        else -> ""
    }

    fun buildPrompt(memoryText: String, skills: List<Store.Skill>, style: String = ""): String {
        val sb = StringBuilder(BASE_PROMPT)
        styleText(style).takeIf { it.isNotEmpty() }?.let { sb.append("\n\n[말투]\n").append(it) }
        if (memoryText.isNotBlank()) {
            sb.append("\n\n[너가 기억하고 있는 것 (폴더별)]\n").append(memoryText)
            sb.append("\n필요할 때만 자연스럽게 활용하고, 상관없는 대화에 억지로 꺼내지 않는다.")
        }
        if (skills.isNotEmpty()) {
            sb.append("\n\n[쓸 수 있는 스킬]\n사용자의 말이 스킬의 '언제'에 맞으면 스스로 판단해서 그 스킬의 방법대로 답한다. 맞지 않으면 쓰지 않는다.")
            skills.forEach { sb.append("\n- ").append(it.name).append(" / 언제: ").append(it.whenToUse).append(" / 방법: ").append(it.instructions) }
        }
        return sb.toString()
    }

    enum class State { EMPTY, LOADING, READY, ERROR }

    @Volatile var state: State = State.EMPTY
        private set
    @Volatile var backendName: String = ""
        private set
    @Volatile var lastError: String = ""
        private set
    @Volatile var busy: Boolean = false
        private set
    /** 사진을 볼 수 있는지 (두뇌 모델과 폰에 따라 다름) */
    @Volatile var vision: Boolean = false
        private set
    /** 지금 대화가 어느 방, 어느 설정서로 열려 있는지 (바뀌면 다시 연다) */
    @Volatile var key: String = ""
        private set

    private var engine: Engine? = null
    private var conversation: Conversation? = null
    private val worker = Executors.newSingleThreadExecutor()
    private val waiters = mutableListOf<(Boolean) -> Unit>()

    private fun newConfig(prompt: String, history: List<Store.Msg>) = ConversationConfig(
        systemInstruction = Contents.of(prompt),
        // 저장된 예전 대화를 두뇌에게 다시 들려준다 (앱을 나갔다 와도 이어서 대화)
        initialMessages = history.map {
            val t = if (it.image != null) "(사진을 보냄) ${it.text}" else it.text
            if (it.fromUser) Message.user(t) else Message.model(t)
        },
        // 무작위성(온도)을 낮춰서 엉뚱한 단어가 덜 나오게 한다.
        samplerConfig = SamplerConfig(topK = 32, topP = 0.9, temperature = 0.3),
        // 생각(추론) 글은 만들지 않는다: 폰에서 느려지고, 답에는 필요 없음
        thinkingConfig = ThinkingConfig(enableThinking = false),
    )

    /** 두뇌가 감당할 만큼만 최근 대화를 잘라 준다. */
    fun trim(history: List<Store.Msg>, maxMessages: Int = 16, maxChars: Int = 1200): List<Store.Msg> =
        history.takeLast(maxMessages).map {
            if (it.text.length > maxChars) it.copy(text = it.text.take(maxChars) + "…") else it
        }

    private fun open(e: Engine, prompt: String, history: List<Store.Msg>): Conversation =
        try { e.createConversation(newConfig(prompt, trim(history))) }
        catch (_: Throwable) { e.createConversation(newConfig(prompt, trim(history, 6))) }

    /** 두뇌를 깨운다. GPU로 먼저 시도하고, 안 되면 CPU로 돌린다. */
    /** 빠른 답(MTP, 실험)으로 깨웠는지 */
    @Volatile var fastMode: Boolean = false
        private set

    fun load(context: Context, modelPath: String, prompt: String, history: List<Store.Msg>, newKey: String,
             cpuOnly: Boolean = false, fast: Boolean = false, onDone: (Boolean) -> Unit) {
        if (state == State.READY) { onDone(true); return }
        synchronized(waiters) { waiters.add(onDone) }
        if (state == State.LOADING) return  // 이미 깨우는 중이면 끝날 때 같이 알려 준다
        state = State.LOADING
        // 0.4.3: 엔진 0.20.2로 바꾸면서 예전 GPU 캐시와 섞이지 않게 새 폴더
        val cacheDir = java.io.File(context.filesDir, "gpu_cache_v20").apply { mkdirs() }.path
        try { java.io.File(context.filesDir, "gpu_cache").deleteRecursively() } catch (_: Throwable) {}
        worker.execute {
            // (이름, 두뇌 칩, 사진 칩) 순서대로 시도: 사진까지 되는 설정 → 글만 되는 설정
            val all = listOf<Triple<String, () -> Backend, (() -> Backend)?>>(
                Triple("GPU", { Backend.GPU() }, { Backend.GPU() }),
                Triple("GPU", { Backend.GPU() }, null),
                Triple("CPU", { Backend.CPU() }, { Backend.CPU() }),
                Triple("CPU", { Backend.CPU() }, null),
            )
            val base = if (cpuOnly) all.drop(2) else all
            // 빠른 답(MTP): 모델 안의 '미리 짐작하는 작은 두뇌'로 여러 글자를 한 번에. 안 되면 보통으로
            val tries = (if (fast && !cpuOnly) listOf(true to base[0]) else emptyList()) + base.map { false to it }
            var ok = false
            for ((mtp, t3) in tries) {
                val (name, makeBackend, makeVision) = t3
                try {
                    val e = Engine(
                        EngineConfig(
                            modelPath = modelPath,
                            backend = makeBackend(),
                            visionBackend = makeVision?.invoke(),
                            maxNumTokens = 8192,
                            cacheDir = cacheDir,
                            speculativeDecodingConfig = if (mtp) SpeculativeDecodingConfig(mode = SpeculativeDecodingMode.ADAPTIVE) else null,
                        )
                    )
                    e.initialize()
                    engine = e
                    backendName = name
                    fastMode = mtp
                    vision = makeVision != null
                    conversation = open(e, prompt, history)
                    key = newKey
                    ok = true
                    break
                } catch (t: Throwable) {
                    lastError = "$name: ${t.message ?: t.javaClass.simpleName}"
                }
            }
            state = if (ok) State.READY else State.ERROR
            val list = synchronized(waiters) { waiters.toList().also { waiters.clear() } }
            list.forEach { it(ok) }
        }
    }

    /** 다른 대화방으로 옮기거나 설정(기억, 스킬)이 바뀌었을 때 대화를 새로 연다. */
    fun reset(prompt: String, history: List<Store.Msg>, newKey: String, onDone: () -> Unit) {
        val e = engine ?: return
        worker.execute {
            try { conversation?.close() } catch (_: Throwable) {}
            conversation = try { open(e, prompt, history) } catch (_: Throwable) { null }
            key = newKey
            busy = false
            onDone()
        }
    }

    /** 나오에게 말을 건다. 대답은 조각(chunk)으로 나눠서 onChunk로 들어온다. */
    fun send(
        text: String,
        imagePath: String? = null,
        onChunk: (String) -> Unit,
        whenDone: () -> Unit,
        whenError: (String) -> Unit,
    ) {
        val conv = conversation
        if (conv == null || state != State.READY) { whenError("두뇌가 아직 준비되지 않았어"); return }
        busy = true
        worker.execute {
            try {
                val msg = if (imagePath != null)
                    Message.user(Contents.of(Content.ImageFile(imagePath), Content.Text(text)))
                else Message.user(text)
                conv.sendMessageAsync(msg, object : MessageCallback {
                    override fun onMessage(message: Message) {
                        val piece = message.toString()
                        if (piece.isNotEmpty()) onChunk(piece)
                    }
                    override fun onDone() { busy = false; whenDone() }
                    override fun onError(throwable: Throwable) {
                        busy = false
                        whenError(throwable.message ?: "알 수 없는 오류")
                    }
                })
            } catch (t: Throwable) {
                busy = false
                whenError(t.message ?: "알 수 없는 오류")
            }
        }
    }

    /**
     * 한 번만 묻고 끝나는 질문 (브라우저 조종처럼 매번 새로 묻는 일).
     * 지금 대화를 닫고 새 대화로 묻기 때문에, 다음에 사용자 말이 오면 대화방 기록으로 다시 연다.
     */
    fun oneShot(system: String, text: String, onResult: (String?) -> Unit) {
        val e = engine
        if (e == null || state != State.READY) { onResult(null); return }
        busy = true
        worker.execute {
            try { conversation?.close() } catch (_: Throwable) {}
            conversation = null
            key = "__temp__"
            val conv = try {
                e.createConversation(ConversationConfig(
                    systemInstruction = Contents.of(system),
                    samplerConfig = SamplerConfig(topK = 20, topP = 0.9, temperature = 0.2),
                    thinkingConfig = ThinkingConfig(enableThinking = false),
                ))
            } catch (t: Throwable) { null }
            if (conv == null) { busy = false; onResult(null); return@execute }
            conversation = conv
            val sb = StringBuilder()
            try {
                conv.sendMessageAsync(Message.user(text), object : MessageCallback {
                    override fun onMessage(message: Message) { sb.append(message.toString()) }
                    override fun onDone() { busy = false; onResult(sb.toString()) }
                    override fun onError(throwable: Throwable) { busy = false; onResult(sb.toString().ifEmpty { null }) }
                })
            } catch (t: Throwable) { busy = false; onResult(null) }
        }
    }

    /** 대화 기록이 바뀌었을 때: 다음 말에서 대화를 새로 열게 한다 */
    fun forgetConversation() { key = "" }

    /** 두뇌를 내려놓는다 (GPU ↔ CPU 바꿀 때). 끝나면 onDone. */
    fun unload(onDone: () -> Unit) {
        worker.execute {
            try { conversation?.close() } catch (_: Throwable) {}
            try { engine?.close() } catch (_: Throwable) {}
            conversation = null
            engine = null
            key = ""
            busy = false
            vision = false
            state = State.EMPTY
            onDone()
        }
    }

    /** 웹 검색처럼 두뇌 밖에서 일하는 동안에도 '바쁨'으로 표시한다 */
    fun markBusy(v: Boolean) { busy = v }

    /** 대답을 중간에 멈춘다. */
    fun stop() {
        try { conversation?.cancelProcess() } catch (_: Throwable) {}
    }
}
