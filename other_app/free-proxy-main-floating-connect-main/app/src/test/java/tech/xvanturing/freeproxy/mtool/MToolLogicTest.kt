package tech.xvanturing.freeproxy.mtool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MToolLogicTest {

    @Test
    fun extractsCUserFromMultiLineCookies() {
        val raw = """
            sb=abc123; datr=xyz; c_user=61596933525330; xs=42%3Atest
            invalid line without cookie
            fr=01; c_user=100012345678901; wd=1080x2400
        """.trimIndent()

        val uids = CUserExtractor.extractUidsFromCookies(raw)
        assertEquals(listOf("61596933525330", "100012345678901"), uids)
    }

    @Test
    fun parsesMixedUidAndCookieInputsForLiveChecker() {
        val raw = """
            100012345678901
            sb=abc; c_user=61596933525330; xs=xyz
            not-a-uid
        """.trimIndent()

        val parsed = CUserExtractor.parseUidInputs(raw)
        assertEquals(2, parsed.size)
        assertEquals("100012345678901", parsed[0].uid)
        assertEquals("61596933525330", parsed[1].uid)
        assertTrue(parsed[1].originalLine.contains("c_user=61596933525330"))
    }

    @Test
    fun parsesLiveUidBatchResponseCorrectly() {
        val inputs = listOf(
            UidCheckInput("100012345678901", "100012345678901"),
            UidCheckInput("100023456789012", "sb=1; c_user=100023456789012; xs=2"),
        )
        val json = """
            {
                "results": [
                    { "uid": "100012345678901", "status": "live" },
                    { "uid": "100023456789012", "status": "dead" }
                ]
            }
        """.trimIndent()

        val parsed = LiveUidCheckerClient.parseBatchResponse(json, inputs)
        assertEquals(2, parsed.size)
        assertTrue(parsed[0].isLive)
        assertEquals("100012345678901", parsed[0].displayText(showFullLine = false))
        assertFalse(parsed[1].isLive)
        assertEquals("100023456789012 (dead)", parsed[1].displayText(showFullLine = false))
        assertEquals("sb=1; c_user=100023456789012; xs=2 (dead)", parsed[1].displayText(showFullLine = true))
    }

    @Test
    fun generatesPasswordsMatchingRequestedLengthQuantityAndCharacterSets() {
        val passwords = PasswordGeneratorEngine.generate(
            length = 20,
            includeUppercase = true,
            includeLowercase = true,
            includeNumbers = true,
            includeSymbols = true,
            quantity = 5,
        )
        assertEquals(5, passwords.size)
        passwords.forEach { pwd ->
            assertEquals(20, pwd.length)
            assertTrue(pwd.any { it in 'A'..'Z' })
            assertTrue(pwd.any { it in 'a'..'z' })
            assertTrue(pwd.any { it in '0'..'9' })
            assertTrue(pwd.any { it in "!@#$%^&*" })
        }
    }
}
