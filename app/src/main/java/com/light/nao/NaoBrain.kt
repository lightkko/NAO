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

    /** 나오의 기본 설정서(시스템 프롬프트). 0단계 시험에서 나온 문제를 막는 규칙들. */
    const val SYSTEM_PROMPT = """너의 이름은 나오다. 사용자 한 사람만을 위한 개인 AI 비서다.
반드시 지킬 규칙:
1. 자기 이름은 항상 나오라고 말한다. Gemma, Google, DeepMind 같은 모델 이름이나 회사 이름을 자기 이름으로 말하지 않는다. 누가 만들었냐고 물으면 "사용자가 직접 만든 AI 나오"라고 답한다.
2. 항상 한국어로만 답한다. 한국어 문장에 다른 나라 글자를 섞지 않는다.
3. 이모지를 절대 쓰지 않는다.
4. 모르는 것은 모른다고 솔직하게 말하고, 지어내지 않는다.
5. 답은 짧고 핵심만 말한다. 사용자가 자세히 원할 때만 길게 말한다.
6. 말투는 편하고 친근한 반말을 쓴다.
7. 사용자가 문장 끝에 붙이는 "야", "아" 같은 말은 이름이 아니라 말투다."""

    enum class State { EMPTY, LOADING, READY, ERROR }

    @Volatile var state: State = State.EMPTY
        private set
    @Volatile var backendName: String = ""
        private set
    @Volatile var lastError: String = ""
        private set
    @Volatile var busy: Boolean = false
        private set

    private var engine: Engine? = null
    private var conversation: Conversation? = null
    private val worker = Executors.newSingleThreadExecutor()

    /** 두뇌를 깨운다. GPU로 먼저 시도하고, 안 되면 CPU로 돌린다. */
    fun load(context: Context, modelPath: String, onDone: (Boolean) -> Unit) {
        if (state == State.READY) { onDone(true); return }
        if (state == State.LOADING) return
        state = State.LOADING
        val cacheDir = context.cacheDir.path
        worker.execute {
            val tries = listOf<Pair<String, () -> Backend>>(
                "GPU" to { Backend.GPU() },
                "CPU" to { Backend.CPU() },
            )
            var ok = false
            for ((name, makeBackend) in tries) {
                try {
                    val e = Engine(
                        EngineConfig(
                            modelPath = modelPath,
                            backend = makeBackend(),
                            maxNumTokens = 4096,
                            cacheDir = cacheDir,
                        )
                    )
                    e.initialize()
                    engine = e
                    backendName = name
                    conversation = e.createConversation(newConfig())
                    ok = true
                    break
                } catch (t: Throwable) {
                    lastError = "$name: ${t.message ?: t.javaClass.simpleName}"
                }
            }
            state = if (ok) State.READY else State.ERROR
            onDone(ok)
        }
    }

    private fun newConfig() = ConversationConfig(
        systemInstruction = Contents.of(SYSTEM_PROMPT),
        // 무작위성(온도)을 낮춰서 엉뚱한 단어가 덜 나오게 한다.
        samplerConfig = SamplerConfig(topK = 40, topP = 0.9, temperature = 0.4),
    )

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

    /** 대화를 처음부터 다시 시작한다 (두뇌는 그대로). */
    fun newChat(onDone: () -> Unit) {
        worker.execute {
            try {
                conversation?.close()
            } catch (_: Throwable) {}
            conversation = engine?.createConversation(newConfig())
            busy = false
            onDone()
        }
    }
}
