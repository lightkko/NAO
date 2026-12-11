package com.light.nao

/**
 * 사용자 말을 보고 '무엇을 할지' 앱이 먼저 판단하는 규칙 모음.
 * 작은 두뇌(E4B)는 도구 쓰기를 자주 놓쳐서, 확실한 경우는 앱이 바로 처리한다.
 * 순서와 규칙은 파이썬으로 먼저 만들어 문장 36개로 시험한 것을 옮겼다.
 */
object Router {

    fun has(p: String, t: String) = Regex(p, RegexOption.IGNORE_CASE).containsMatchIn(t)

    // ───────── 지금 시각 ─────────

    /** "[지금: 2026년 12월 11일 금요일 오전 9:55]" */
    fun nowLine(): String {
        val t = java.time.LocalDateTime.now()
        val wd = t.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.KOREAN)
        val ap = if (t.hour < 12) "오전" else "오후"
        val h = if (t.hour % 12 == 0) 12 else t.hour % 12
        return "[지금: ${t.year}년 ${t.monthValue}월 ${t.dayOfMonth}일 $wd $ap $h:${"%02d".format(t.minute)}]"
    }

    // ───────── 공통 낱말 ─────────

    const val LIVE = "날씨|기온|강수|미세먼지|환율|달러|엔화|주가|코스피|코스닥|나스닥|시세|비트코인|뉴스|속보|경기 결과|스코어|순위표|개봉|출시일|발매일|유가|기름값"
    const val NOT_SEARCH = "코드|파이썬|자바|프로그램|함수|만들어|짜 ?줘|번역|요약|계산해|기억해|잊어"
    const val REPEAT = "매일|날마다|아침마다|저녁마다|밤마다|평일|주중|매주\\s*[월화수목금토일]요일|[월화수목금토일]요일마다"
    const val TASK_VERBS = "확인해|찾아|검색해|요약해|정리해|알아봐|브리핑|체크해"
    const val CLOCK_OR_REL = "\\d{1,2}\\s*:\\s*\\d{2}|(\\d{1,2}|한|두|세|네|다섯|여섯|일곱|여덟|아홉|열한|열두|열)\\s*시|분\\s*(뒤|후)|시간\\s*(뒤|후)|초\\s*(뒤|후)"

    // ───────── 검색 ─────────

    fun needsSearch(t: String): Boolean {
        if (has(NOT_SEARCH, t)) return false
        if (has(LIVE, t)) return true
        return has("검색해|찾아 ?봐|찾아 ?줘|최신 정보|요즘 뜨는|최근 소식", t)
    }

    /** 검색어: 부탁하는 말끝은 떼고 짧게 */
    fun searchQuery(t: String): String =
        t.replace(Regex("[?？!.~]+"), " ")
            .replace(Regex("(좀\\s*)?(검색해|찾아\\s*봐|찾아\\s*줘|알려\\s*줘|어때|어떄|어떻게 돼|뭐야|궁금해|봐\\s*줘)(\\s*줘)?\\s*$"), "")
            .replace(Regex("\\s+"), " ").trim().ifEmpty { t }

    // ───────── 브라우저 ─────────

    private val siteWords = "네이버|구글|유튜브|다음에서|daum|카카오|쿠팡|인스타|페이스북|트위터|지메일|나무위키|위키백과|당근|배민|무신사|11번가|지마켓|옥션|넷플릭스|깃허브|코레일|정부24|naver|google|youtube|gmail|github|instagram|[a-z0-9-]+\\.(com|net|org|kr|co\\.kr|io)\\b"
    private const val siteActions = "에서|들어가|열어|접속|사이트|홈페이지|페이지|확인해|찾아|검색해|봐 ?줘|보여 ?줘|눌러|가입|주문|예약|메일|장바구니|예매"

    fun needsBrowser(t: String): Boolean {
        if (has("로그인|로그 인|sign ?in|log ?in", t)) return true
        if (has("https?://|www\\.", t)) return true
        return has(siteWords, t) && has(siteActions, t)
    }

    // ───────── 링크 읽기 ─────────

    fun urlIn(t: String): String? = Regex("https?://[^\\s<>\"]+").find(t)?.value?.trimEnd('.', ',', ')', ']')

    fun wantsFetch(t: String) = urlIn(t) != null && has("요약|정리|읽어|내용|뭐라고|설명|번역|알려|무슨 말", t)

    // ───────── 심층 조사 ─────────

    fun needsResearch(t: String) =
        has("조사해|리서치|자세히 알아봐|깊이 알아봐|비교해\\s*줘|비교 분석|보고서|장단점", t) && !has("코드|파이썬|자바|프로그램|함수|짜 ?줘|번역", t)

    // ───────── 예전 대화 찾기 ─────────

    fun wantsPastChat(t: String) = has("(전에|저번에|예전에|지난번에?|아까)\\s*.{0,25}(얘기|이야기|말했|말한|했던|물어본|대화|알려준)", t)

    /** 찾을 낱말 (2글자 이상, 흔한 말 빼고) */
    fun keywords(t: String): List<String> {
        val stop = setOf("전에", "저번에", "예전에", "지난번", "지난번에", "아까", "얘기", "얘기한", "이야기", "말했던", "말한", "했던", "물어본",
            "대화", "뭐였지", "뭐였어", "뭐야", "알려줘", "알려준", "그거", "그게", "내가", "너가", "우리", "나오", "기억나", "기억해")
        return t.replace(Regex("[^가-힣A-Za-z0-9 ]"), " ").split(" ")
            .map { it.trim().replace(Regex("(은|는|이|가|을|를|에|에서|랑|하고|이랑|으로|로|도|의|에게|한테)$"), "") }
            .filter { it.length >= 2 && it !in stop }
            .distinct()
    }

    // ───────── 브리핑 ─────────

    fun wantsBriefing(t: String) = has("브리핑", t) && !has(REPEAT, t) && !has(CLOCK_OR_REL, t)

    // ───────── 예약 작업 (정해진 시간에 나오가 일하기) ─────────

    fun isScheduledTask(t: String): Boolean =
        (has(REPEAT, t) || has(CLOCK_OR_REL, t)) && (has(LIVE, t) || has(TASK_VERBS, t)) && !has("라고", t)

    // ───────── 파일로 만들기 ─────────

    /** 답을 파일로 만들어 달라는 말이면 형식 (pdf, docx, xlsx, txt, md) */
    fun fileFormat(t: String): String? {
        if (!has("만들어|저장|뽑아|파일로|써\\s*줘|작성|내보내", t)) return null
        return when {
            has("pdf|피디에프", t) -> "pdf"
            has("워드|docx|word|문서 파일", t) -> "docx"
            has("엑셀|xlsx|excel|스프레드시트", t) -> "xlsx"
            has("csv", t) -> "csv"
            has("마크다운|\\.md", t) -> "md"
            has("텍스트 ?파일|메모장|txt", t) -> "txt"
            else -> null
        }
    }
}
