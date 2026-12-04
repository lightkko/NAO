package com.light.nao

/**
 * 나오의 대답에서 이상한 글자를 걸러낸다.
 * 0단계 시험에서 E2B가 힌디어(पूछा) 같은 다른 나라 글자를 섞은 문제를 막기 위한 장치.
 * 남기는 글자: 한글, 영어/숫자/기본 기호, 자주 쓰는 문장 부호와 화살표.
 * 지우는 글자: 그 밖의 나라 글자, 이모지.
 */
object TextFilter {

    fun clean(input: String): String {
        val out = StringBuilder(input.length)
        var i = 0
        while (i < input.length) {
            val cp = input.codePointAt(i)
            if (keep(cp)) out.appendCodePoint(cp)
            i += Character.charCount(cp)
        }
        return out.toString()
    }

    private fun keep(cp: Int): Boolean = when (cp) {
        '\n'.code, '\t'.code -> true
        in 0x20..0x7E -> true            // 영어, 숫자, 기본 기호
        in 0xAC00..0xD7A3 -> true        // 한글 완성형
        in 0x1100..0x11FF -> true        // 한글 자모
        in 0x3130..0x318F -> true        // 한글 호환 자모 (ㄱ, ㅋ 등)
        in 0x2000..0x206F -> true        // 문장 부호 (…, “ ” 등)
        in 0x2190..0x21FF -> true        // 화살표
        in 0x3000..0x303F -> true        // 한중일 문장 부호 (「」 등)
        0x00B7, 0x00B0, 0x00D7, 0x00B1, 0x00A0 -> true // · ° × ± 공백
        in 0x2460..0x24FF -> true        // ① 같은 동그라미 숫자
        else -> false
    }
}
