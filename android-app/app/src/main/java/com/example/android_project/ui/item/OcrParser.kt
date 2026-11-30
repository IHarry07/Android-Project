package com.example.android_project.ui.item

import java.time.LocalDate

/**
 * 포장지 사진에서 읽은 글자(OCR 결과)에서 유통기한 날짜와 상품명 후보를 찾는다.
 * 카메라·ML Kit 와 떨어뜨려 두어서 단위 테스트로 확인할 수 있다.
 */
object OcrParser {

    /** 한 줄의 글자와 그 줄의 글자 높이(화면 픽셀). 큰 글자일수록 상품명일 가능성이 크다. */
    data class Line(val text: String, val height: Int = 0)

    // 유통기한·소비기한을 가리키는 말. 이 말이 있는 줄(또는 바로 앞 줄)의 날짜를 먼저 고른다.
    private val EXPIRY_WORDS = Regex("유통\\s*기한|소비\\s*기한|까지|EXP|BEST\\s*BEFORE|USE\\s*BY", RegexOption.IGNORE_CASE)
    // 제조일자는 유통기한이 아니다.
    private val MAKE_WORDS = Regex("제조|생산|MFG|MFD|PROD", RegexOption.IGNORE_CASE)

    // 2026.12.31 / 2026-12-31 / 2026/12/31 / 2026년 12월 31일
    private val FULL = Regex("(?<!\\d)(20\\d{2})\\s*[.\\-/년]\\s*(\\d{1,2})\\s*[.\\-/월]\\s*(\\d{1,2})(?!\\d)")
    // 26.12.31 / 26-12-31 / 26/12/31
    private val SHORT = Regex("(?<!\\d)(\\d{2})[.\\-/](\\d{1,2})[.\\-/](\\d{1,2})(?!\\d)")
    // 20261231
    private val COMPACT = Regex("(?<!\\d)(20\\d{2})(\\d{2})(\\d{2})(?!\\d)")

    /**
     * 유통기한으로 보이는 날짜를 가장 그럴듯한 것부터 돌려준다.
     *  1) 유통기한·소비기한·까지 같은 말 근처의 날짜
     *  2) 제조일자 줄이 아닌 날짜
     *  3) 같은 조건이면 더 늦은 날짜 (제조일보다 유통기한이 뒤다)
     * 오늘보다 1년 넘게 지났거나 10년 넘게 남은 날짜는 버린다.
     */
    fun findExpiryDates(lines: List<String>, today: LocalDate = LocalDate.now()): List<LocalDate> {
        data class Hit(val date: LocalDate, val nearExpiryWord: Boolean, val onMakeLine: Boolean)

        val hits = mutableListOf<Hit>()
        lines.forEachIndexed { i, line ->
            val context = line + " " + (lines.getOrNull(i - 1) ?: "")
            for (date in datesIn(line)) {
                if (date.isBefore(today.minusYears(1)) || date.isAfter(today.plusYears(10))) continue
                hits += Hit(date, EXPIRY_WORDS.containsMatchIn(context), MAKE_WORDS.containsMatchIn(line) && !EXPIRY_WORDS.containsMatchIn(line))
            }
        }
        return hits
            .sortedWith(compareByDescending<Hit> { it.nearExpiryWord }.thenBy { it.onMakeLine }.thenByDescending { it.date })
            .map { it.date }
            .distinct()
    }

    /**
     * 사용자가 버튼을 누르지 않아도 자동으로 받아도 될 만큼 확실한 유통기한. 없으면 null.
     *  - "유통기한·소비기한·까지" 같은 말 근처의 날짜이거나
     *  - 제조일자 줄이 아니면서 오늘 이후(오늘 포함)인 날짜
     * 화면에 제조일자만 보일 때 그 날짜를 잘못 넣지 않으려는 규칙이다.
     */
    fun findConfidentExpiry(lines: List<String>, today: LocalDate = LocalDate.now()): LocalDate? {
        lines.forEachIndexed { i, line ->
            val context = line + " " + (lines.getOrNull(i - 1) ?: "")
            val nearWord = EXPIRY_WORDS.containsMatchIn(context)
            val makeLine = MAKE_WORDS.containsMatchIn(line) && !EXPIRY_WORDS.containsMatchIn(line)
            for (date in datesIn(line)) {
                if (date.isBefore(today.minusYears(1)) || date.isAfter(today.plusYears(10))) continue
                if (nearWord && !makeLine) return date
            }
        }
        // 표시가 없으면, 제조일자 줄이 아닌 오늘 이후 날짜 중 가장 늦은 것
        return lines.flatMap { line ->
            if (MAKE_WORDS.containsMatchIn(line)) emptyList() else datesIn(line)
        }.filter { !it.isBefore(today) && !it.isAfter(today.plusYears(10)) }.maxOrNull()
    }

    /** 한 줄에서 날짜를 모두 찾는다. (올바르지 않은 날짜는 버린다) */
    fun datesIn(line: String): List<LocalDate> {
        val found = mutableListOf<LocalDate>()
        val used = mutableListOf<IntRange>()
        fun add(m: MatchResult, year: Int) {
            if (used.any { it.first <= m.range.last && m.range.first <= it.last }) return
            val date = runCatching { LocalDate.of(year, m.groupValues[2].toInt(), m.groupValues[3].toInt()) }.getOrNull() ?: return
            found += date
            used += m.range
        }
        FULL.findAll(line).forEach { add(it, it.groupValues[1].toInt()) }
        COMPACT.findAll(line).forEach { add(it, it.groupValues[1].toInt()) }
        SHORT.findAll(line).forEach { add(it, 2000 + it.groupValues[1].toInt()) }
        return found
    }

    // 상품명이 아닌 줄에 흔히 있는 말
    private val NOT_NAME = Regex(
        "원재료|원료|영양|열량|kcal|나트륨|탄수화물|단백질|지방|당류|함량|알레르기|제조|생산|유통|소비기한|보관|냉장|냉동|" +
            "주소|고객|상담|전화|문의|반품|교환|품목|보고|번호|바코드|www|http|\\.com|㈜|\\(주\\)|주식회사|" +
            "판매원|제조원|수입|원산지|용량|중량|내용량|섭취|주의|부정|불량",
        RegexOption.IGNORE_CASE,
    )
    private val HANGUL = Regex("[가-힣]")

    /** 상품명 후보: 한글이 있고 짧으며, 성분·주소 같은 안내 문구가 아닌 줄. 큰 글자 순서로 최대 5개. */
    fun findNameCandidates(lines: List<Line>): List<String> =
        lines.asSequence()
            .map { it.copy(text = it.text.trim().replace(Regex("\\s+"), " ")) }
            .filter { it.text.length in 2..30 }
            .filter { HANGUL.containsMatchIn(it.text) }
            .filter { !NOT_NAME.containsMatchIn(it.text) }
            .filter { line -> line.text.count { it.isDigit() } * 2 < line.text.length } // 숫자가 절반 이상이면 제외
            .sortedByDescending { it.height }
            .map { it.text }
            .distinct()
            .take(5)
            .toList()
}
