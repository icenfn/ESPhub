package io.esphub.app.ui.monitor

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MonitorCodecTest {
    @Test fun parsesHexWithPrefixesAndSeparators() {
        assertArrayEquals(byteArrayOf(0x01, 0xA0.toByte(), 0xFF.toByte()), parseMonitorHex("0x01, A0 ff"))
    }

    @Test fun rejectsMalformedHexInsteadOfSendingText() {
        listOf("A", "0x", "12GG", "1 2").forEach { value ->
            assertTrue(runCatching { parseMonitorHex(value) }.isFailure)
        }
    }

    @Test fun supportsLiteralAndRegexQueriesWithCaseControl() {
        assertTrue(LogQuery("[warn]").matches("[WARN] boot"))
        assertFalse(LogQuery("^E[0-9]", regex = true).matches("error"))
        assertTrue(LogQuery("^E[0-9]", regex = true).matches("E12 failed"))
        assertFalse(LogQuery("boot", caseSensitive = true).matches("BOOT"))
    }

    @Test fun identifiesInvalidRegex() {
        assertTrue(LogQuery("[", regex = true).invalid)
        assertFalse(LogQuery("", regex = true).invalid)
    }
}
