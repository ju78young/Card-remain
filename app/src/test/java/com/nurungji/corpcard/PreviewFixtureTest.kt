package com.nurungji.corpcard

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.time.LocalDate

/**
 * 미리보기 화면(preview_main.png)을 만들 때 쓰는 상태 JSON 을 앱과 똑같은 코드로 뽑아 둔다.
 * 그래서 미리보기의 숫자와 실제 앱의 계산이 어긋날 수 없다.
 */
class PreviewFixtureTest {

    @Test
    fun `미리보기 상태 파일을 만든다`() {
        val today = LocalDate.of(2026, 11, 30) // 월요일
        val book = BudgetBook()
        book.addEntry(today, "뚱이한우국밥", 20_000, "08:32")

        val week = book.keyOf(today)
        val json = StateJson.state(book, week, today)

        // 기준 확인: 12만원 - 2만원 = 10만원
        assertEquals(100_000, book.summary(week, today).remain)

        val dir = System.getProperty("corpcard.projectDir")?.let { File(it) }
        if (dir != null) {
            File(dir, "preview_state.json").writeText(json, Charsets.UTF_8)
        }
    }
}
