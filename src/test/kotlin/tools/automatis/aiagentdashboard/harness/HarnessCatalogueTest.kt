package tools.automatis.aiagentdashboard.harness

import org.junit.Assert.assertEquals
import org.junit.Test

class HarnessCatalogueTest {
    @Test
    fun theRowsShowTheShortNameOfEachProduct() {
        assertEquals(
            listOf(
                "claude-code" to "Claude Code",
                "codex" to "Codex",
                "gemini-cli" to "Gemini CLI",
                "grok" to "Grok",
                "kimi-code" to "Kimi Code",
                "antigravity-cli" to "Antigravity",
                "amp" to "Amp",
            ),
            harnessCatalogue.map { it.harness.id to it.harness.productName },
        )
    }
}
