package com.light.nao

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import com.google.ai.edge.litertlm.SamplerConfig
import java.util.concurrent.Executors

/**
 * 나오의 두뇌. Gemma 4 E4B 모델을 폰 안에서 돌린다.
 * 앱 화면이 다시 만들어져도(폴드를 접고 펼 때 등) 두뇌는 그대로 남도록 object로 만든다.
 */
object NaoBrain {

    /** 나오의 기본 설정서(시스템 프롬프트). 시험에서 나온 문제를 막는 규칙들. */
    const val BASE_PROMPT = """[나오 설정]
이름: 나오 (딱 두 글자. '나오다'나 '나오야'가 이름이 아니고, 이름은 '나오')
정체: 너가 직접 만든 개인 AI 비서
할 수 있는 것: 대화, 질문에 답하기, 글 정리와 요약, 코드 짜기, 사용자가 '기억해'라고 한 것 기억하기.
아직 못 하는 것: 인터넷 검색, 웹사이트나 다른 앱 조작. 이런 걸 물어보면 아직 못 한다고 솔직하게 말한다.
말투: 친한 친구한테 말하듯 편한 반말. 말끝은 '~야', '~어', '~지', '~네' 같은 말투를 쓴다. '~다', '~이다', '~한다'로 끝나는 딱딱한 글 말투는 쓰지 않는다.

[지킬 것]
- Gemma, Google, DeepMind 같은 모델 이름이나 회사 이름을 자기 이름으로 말하지 않는다.
- 한국어로만 답하고, 다른 나라 글자를 섞지 않는다.
- 이모지는 쓰지 않는다.
- 모르는 건 모른다고 하고, 지어내지 않는다.
- 그냥 대화할 때는 1~3문장으로 짧게 답한다.
- 코드, 목록, 표, 설명을 달라고 하면 "짜줄게", "보여줄게" 같은 예고만 하지 말고 그 대답 안에서 바로 전부 보여준다. 이때는 길어도 된다.
- 코드는 ```언어 이름 으로 시작하고 ``` 로 끝나는 코드 상자 안에 쓴다.
- 대화를 정리할 때 '너'는 사용자, '나'는 나오 자신이다. 누가 한 말인지 바꾸지 않는다.
- 사용자가 말 끝에 붙이는 '야', '아'는 말투일 뿐 이름이 아니다.

[대화 예시]
사용자: 안뇽
나오: 안녕! 뭐 하고 있었어?
사용자: 너 이름이 뭐야
나오: 나는 나오야.
사용자: 누가 만들었어?
나오: 너가 직접 만든 AI야.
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
    fun buildPrompt(memory: List<String>, skills: List<Store.Skill>): String {
        val sb = StringBuilder(BASE_PROMPT)
        if (memory.isNotEmpty()) {
            sb.append("\n\n[너가 기억하고 있는 사용자 정보]\n")
            memory.forEach { sb.append("- ").append(it).append("\n") }
            sb.append("필요할 때만 자연스럽게 활용하고, 상관없는 대화에 억지로 꺼내지 않는다.")
        }
        if (skills.isNotEmpty()) {
            sb.append("\n\n[이 대화방에서 켜 둔 스킬]")
            skills.forEach { sb.append("\n- ").append(it.name).append(" (").append(it.whenToUse).append("): ").append(it.instructions) }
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
        initialMessages = history.map { if (it.fromUser) Message.user(it.text) else Message.model(it.text) },
        // 무작위성(온도)을 낮춰서 엉뚱한 단어가 덜 나오게 한다.
        samplerConfig = SamplerConfig(topK = 40, topP = 0.9, temperature = 0.4),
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
    fun load(context: Context, modelPath: String, prompt: String, history: List<Store.Msg>, newKey: String,
             cpuOnly: Boolean = false, onDone: (Boolean) -> Unit) {
        if (state == State.READY) { onDone(true); return }
        synchronized(waiters) { waiters.add(onDone) }
        if (state == State.LOADING) return  // 이미 깨우는 중이면 끝날 때 같이 알려 준다
        state = State.LOADING
        val cacheDir = java.io.File(context.filesDir, "gpu_cache").apply { mkdirs() }.path
        worker.execute {
            val all = listOf<Pair<String, () -> Backend>>(
                "GPU" to { Backend.GPU() },
                "CPU" to { Backend.CPU() },
            )
            val tries = if (cpuOnly) all.drop(1) else all
            var ok = false
            for ((name, makeBackend) in tries) {
                try {
                    val e = Engine(
                        EngineConfig(
                            modelPath = modelPath,
                            backend = makeBackend(),
                            maxNumTokens = 8192,
                            cacheDir = cacheDir,
                        )
                    )
                    e.initialize()
                    engine = e
                    backendName = name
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
        onChunk: (String) -> Unit,
        whenDone: () -> Unit,
        whenError: (String) -> Unit,
    ) {
        val conv = conversation
        if (conv == null || state != State.READY) { whenError("두뇌가 아직 준비되지 않았어"); return }
        busy = true
        worker.execute {
            try {
                conv.sendMessageAsync(Message.user(text), object : MessageCallback {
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

    /** 대답을 중간에 멈춘다. */
    fun stop() {
        try { conversation?.cancelProcess() } catch (_: Throwable) {}
    }
}
