package tools.automatis.aiagentdashboard.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionIdTest {
    @Test
    fun aCanonicalLowerCaseUuidIsAnId() {
        assertEquals("5a5a5a5a-1234-4abc-8def-0123456789ab", canonicalSessionId("5a5a5a5a-1234-4abc-8def-0123456789ab"))
    }

    @Test
    fun nothingElseIsAnId() {
        for (text in listOf(
            null,
            "",
            "x",
            "5A5A5A5A-1234-4ABC-8DEF-0123456789AB",
            "5a5a5a5a-1234-4abc-8def-0123456789ab\n",
            "claude --resume",
        )) {
            assertNull("<$text>", canonicalSessionId(text))
        }
    }
}
