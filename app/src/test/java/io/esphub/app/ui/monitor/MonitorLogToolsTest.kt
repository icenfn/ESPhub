package io.esphub.app.ui.monitor

import org.junit.Assert.*
import org.junit.Test

class MonitorLogToolsTest {
    private val lines = listOf(
        LineEntry(1, "E (10) wifi connection failed", true, 100),
        LineEntry(2, "W (20) wifi timeout retry", true, 200),
        LineEntry(3, "I (30) wifi connected", true, 300),
        LineEntry(4, "AT+RST", false, 400),
        LineEntry(5, "panic: heap overflow", true, 500),
    )

    private fun ids(query: MonitorQuery) = MonitorLogTools.process(lines, query).rows.map { it.entry.id }

    @Test fun smartSearchCombinesAndOrNotAndPhrases() {
        val query = MonitorQuery(search = "wifi -retry | \"heap overflow\"", onlyMatches = true)
        assertEquals(listOf(1L, 3L, 5L), ids(query))
        assertEquals(listOf(1L), ids(MonitorQuery(search = "wifi failed", onlyMatches = true)))
    }

    @Test fun searchPreservesContextUnlessOnlyMatchesIsEnabled() {
        val result = MonitorLogTools.process(lines, MonitorQuery(search = "panic"))
        assertEquals(5, result.rows.size)
        assertEquals(listOf(5L), result.hits.map { it.lineId })
        assertEquals(5, lines.size)
    }

    @Test fun literalSearchDoesNotInterpretOperatorsOrRegex() {
        val input = listOf(LineEntry(1, "a.b | c", true, 0), LineEntry(2, "axb", true, 0))
        val result = MonitorLogTools.process(input, MonitorQuery(search = "a.b", mode = SearchMode.Literal, onlyMatches = true))
        assertEquals(listOf(1L), result.rows.map { it.entry.id })
    }

    @Test fun regexFindsEveryOccurrenceAndHonorsCase() {
        val input = listOf(LineEntry(1, "ERR=12 err=45", true, 0))
        val query = MonitorQuery(search = "err=\\d+", mode = SearchMode.Regex)
        val result = MonitorLogTools.process(input, query)
        assertEquals(listOf(LogSpan(0, 6), LogSpan(7, 13)), result.hits.map { it.span })
        assertEquals(1, MonitorLogTools.process(input, query.copy(matchCase = true)).hits.size)
    }

    @Test fun invalidExpressionsReturnAnErrorAndPreserveLogs() {
        listOf(
            MonitorQuery(search = "[", mode = SearchMode.Regex),
            MonitorQuery(search = "\"wifi"),
            MonitorQuery(search = "wifi |"),
            MonitorQuery(search = "| wifi"),
            MonitorQuery(search = "-"),
        ).forEach { query ->
            val result = MonitorLogTools.process(lines, query.copy(onlyMatches = true))
            assertNotNull(query.toString(), result.error)
            assertEquals(5, result.rows.size)
        }
    }

    @Test fun directionLevelIncludeAndExcludeCombine() {
        assertEquals(listOf(1L), ids(MonitorQuery(direction = LogDirection.Rx, level = LogLevel.Error, include = "wifi,panic", exclude = "heap")))
        assertEquals(listOf(4L), ids(MonitorQuery(direction = LogDirection.Tx)))
        assertEquals(emptyList<Long>(), ids(MonitorQuery(direction = LogDirection.Tx, include = "AT", exclude = "RST")))
    }

    @Test fun supportsUnicodeAndCaseSensitiveFilters() {
        val input = listOf(LineEntry(1, "传感器错误 ERR", true, 0))
        val result = MonitorLogTools.process(input, MonitorQuery(search = "错误"))
        assertEquals(LogLevel.Error, result.rows.single().level)
        assertEquals(LogSpan(3, 5), result.hits.single().span)
        assertTrue(MonitorLogTools.process(input, MonitorQuery(include = "err", matchCase = true)).rows.isEmpty())
    }

    @Test fun keywordHighlightingIsIndependentFromSearch() {
        val result = MonitorLogTools.process(lines, MonitorQuery(keywords = "wifi,panic"))
        assertTrue(result.hits.isEmpty())
        assertEquals(LogSpan(7, 11, 0), result.rows.first().keywords.single())
        assertEquals(LogSpan(0, 5, 1), result.rows.last().keywords.single())
    }

    @Test fun hexSearchUsesTheDisplayedBytes() {
        val input = listOf(LineEntry(1, "text", true, 0, byteArrayOf(0, 2, -1)))
        val result = MonitorLogTools.process(input, MonitorQuery(search = "02 FF", mode = SearchMode.Literal, hex = true))
        assertEquals("00 02 FF", result.rows.single().body)
        assertEquals(LogSpan(3, 8), result.hits.single().span)
        assertEquals("text", input.single().text)
    }

    @Test fun negativeOnlySearchCanNavigateMatchingLines() {
        val result = MonitorLogTools.process(lines, MonitorQuery(search = "-wifi", onlyMatches = true))
        assertEquals(listOf(4L, 5L), result.hits.map { it.lineId })
    }

    @Test fun ansiColorsDoNotBreakTextSearchOrLogLevels() {
        val input = listOf(LineEntry(1, "\u001B[31mE (1) failure\u001B[0m", true, 0))
        val result = MonitorLogTools.process(input, MonitorQuery(search = "failure"))
        assertEquals("E (1) failure", result.rows.single().body)
        assertEquals(LogLevel.Error, result.rows.single().level)
        assertEquals(LogSpan(6, 13), result.hits.single().span)
    }

    @Test fun zeroWidthRegexProducesValidRanges() {
        val result = MonitorLogTools.process(lines, MonitorQuery(search = "^", mode = SearchMode.Regex))
        assertEquals(5, result.hits.size)
        assertTrue(result.hits.all { it.span.start == 0 && it.span.end == 0 })
    }

    @Test fun levelsRecognizeEspIdfPrefixesAndDoNotTreatConnectedAsError() {
        assertEquals(LogLevel.Error, MonitorLogTools.level("E (123) esp: operation rejected"))
        assertEquals(LogLevel.Warning, MonitorLogTools.level("W (2) clock: slow"))
        assertEquals(LogLevel.Debug, MonitorLogTools.level("D (2) task: tick"))
        assertEquals(LogLevel.Info, MonitorLogTools.level("wifi connected"))
    }

    @Test fun hexParsingAcceptsPrefixesWhitespaceAndCommas() {
        assertArrayEquals(byteArrayOf(0, 2, -1), MonitorLogTools.parseHex("0x00, 02\n0Xff"))
    }

    @Test fun hexParsingRejectsIncompleteAndInvalidBytes() {
        listOf("", "0", "GG", "01 0Z", "1, 2, 3").forEach { input ->
            assertTrue(input, runCatching { MonitorLogTools.parseHex(input) }.isFailure)
        }
    }
}
