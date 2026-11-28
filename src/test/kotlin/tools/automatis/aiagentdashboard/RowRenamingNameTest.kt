package tools.automatis.aiagentdashboard

import junit.framework.TestCase

/** The cut of a name at the bound, which the field and the saving share. */
class RowRenamingNameTest : TestCase() {
    private val pair = "😀"

    fun testATextThatFitsIsNotCut() {
        assertEquals("abc", cutName("abc", 3))
        assertEquals("abc", cutName("abc", 10))
        assertEquals("", cutName("", 0))
    }

    fun testALongTextIsCutAtTheLimit() {
        assertEquals("ab", cutName("abcd", 2))
        assertEquals("", cutName("abcd", 0))
    }

    fun testAPairIsNeverCutBetweenItsHalves() {
        assertEquals("a", cutName("a${pair}b", 2))
        assertEquals("a$pair", cutName("a${pair}b", 3))
        assertEquals("", cutName("${pair}b", 1))
        assertEquals("$pair", cutName("${pair}b", 2))
    }

    fun testALoneHighSurrogateIsKeptAsItIsNotHalfOfAPair() {
        assertEquals("a\uD83D", cutName("a\uD83Db", 2))
        assertEquals("a\uDE00", cutName("a\uDE00b", 2))
    }
}
