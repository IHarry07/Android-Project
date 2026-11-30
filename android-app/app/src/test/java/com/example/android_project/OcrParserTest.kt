package com.example.android_project

import com.example.android_project.ui.item.OcrParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class OcrParserTest {

    private val today = LocalDate.of(2026, 11, 26)

    @Test
    fun 여러_날짜_모양을_읽는다() {
        assertEquals(listOf(LocalDate.of(2026, 12, 31)), OcrParser.datesIn("2026.12.31까지"))
        assertEquals(listOf(LocalDate.of(2026, 12, 31)), OcrParser.datesIn("2026-12-31"))
        assertEquals(listOf(LocalDate.of(2026, 12, 31)), OcrParser.datesIn("2026년 12월 31일"))
        assertEquals(listOf(LocalDate.of(2026, 12, 31)), OcrParser.datesIn("26.12.31"))
        assertEquals(listOf(LocalDate.of(2026, 12, 31)), OcrParser.datesIn("EXP 20261231"))
        assertEquals(listOf(LocalDate.of(2027, 1, 5)), OcrParser.datesIn("2027. 1. 5"))
    }

    @Test
    fun 없는_날짜와_전화번호는_날짜로_보지_않는다() {
        assertTrue(OcrParser.datesIn("2026.13.40").isEmpty())
        assertTrue(OcrParser.datesIn("고객센터 080-123-4567").isEmpty())
        assertTrue(OcrParser.datesIn("중량 500g").isEmpty())
    }

    @Test
    fun 제조일자보다_유통기한을_먼저_고른다() {
        val lines = listOf("제조일자 2026.11.20", "유통기한 2026.12.20까지", "내용량 200ml")
        assertEquals(LocalDate.of(2026, 12, 20), OcrParser.findExpiryDates(lines, today).first())
    }

    @Test
    fun 표시가_없으면_더_늦은_날짜를_고른다() {
        val lines = listOf("26.11.20", "26.12.20")
        assertEquals(LocalDate.of(2026, 12, 20), OcrParser.findExpiryDates(lines, today).first())
    }

    @Test
    fun 유통기한_말이_앞줄에_있어도_찾는다() {
        val lines = listOf("소비기한", "2027.02.01", "2026.11.01")
        assertEquals(LocalDate.of(2027, 2, 1), OcrParser.findExpiryDates(lines, today).first())
    }

    @Test
    fun 너무_오래된_날짜는_버린다() {
        assertTrue(OcrParser.findExpiryDates(listOf("1999.01.01"), today).isEmpty())
    }

    @Test
    fun 자동으로는_확실한_유통기한만_받는다() {
        // 유통기한 표시 옆 날짜는 받는다 (지난 날짜라도)
        assertEquals(LocalDate.of(2026, 11, 25), OcrParser.findConfidentExpiry(listOf("소비기한 2026.11.25까지"), today))
        // 표시가 없어도 오늘 이후 날짜면 받는다
        assertEquals(LocalDate.of(2026, 12, 3), OcrParser.findConfidentExpiry(listOf("26.12.03"), today))
        // 제조일자만 보이면 받지 않는다
        assertEquals(null, OcrParser.findConfidentExpiry(listOf("제조일자 2026.11.20"), today))
        assertEquals(null, OcrParser.findConfidentExpiry(listOf("제조 2026.12.01"), today))
        // 표시 없는 지난 날짜도 받지 않는다 (제조일일 수 있다)
        assertEquals(null, OcrParser.findConfidentExpiry(listOf("2026.11.20"), today))
        // 둘 다 보이면 유통기한 쪽
        assertEquals(LocalDate.of(2027, 5, 20), OcrParser.findConfidentExpiry(listOf("제조일자 2026.11.20", "유통기한 2027.05.20"), today))
        // 날짜가 없으면 null
        assertEquals(null, OcrParser.findConfidentExpiry(listOf("서울우유 바나나맛"), today))
    }

    @Test
    fun 상품명_후보는_큰_글자_한글_줄이고_성분_주소는_뺀다() {
        val lines = listOf(
            OcrParser.Line("원재료명: 정제수, 백설탕", 20),
            OcrParser.Line("서울우유 바나나맛", 80),
            OcrParser.Line("200ml", 60),
            OcrParser.Line("고객상담실 080-000-0000", 15),
            OcrParser.Line("1등급 원유", 40),
            OcrParser.Line("(주)서울우유협동조합", 30),
        )
        assertEquals(listOf("서울우유 바나나맛", "1등급 원유"), OcrParser.findNameCandidates(lines))
    }
}
