package tech.xvanturing.freeproxy.hotreader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HotReaderParserTest {

    private val sampleToken =
        "M.C518_BAY.0.U.-CtLyFkvpx3K*0NhzBPs4WM*pnGJXJkiN6BRN90zWaaX0CsGNQifKlyVRku8uzJNqdEFTzvhhF7coNzQ1y8eWM6bAu9i4jGIWQojThUG9mRt5iOKtrNUYIpVIpzbNJmxg0ScX10OvSUpISzGHuiF6g7NPu1g7PJZKQYlraipFnfp7bbHNLN9CwhlsoN5FOWZsK!Otm5lIj6fETNXzFVKQvbaVKPJon1E1Qx*M4f3XFs8uIl*Ym*S41F9ivu3htQzEpxpsFT1vImq1mew*GeNPQj!fEkFE32GbyapC5b0YW07u2vbyXuqAttNDEaIv8O6ULdyBdeKUCjEh2AeYj32qp9k8TWBpYfCFlAbBhceLmumKYsYNIsUzlYaopWcE5ZIowDeVNYVFrbnFs5VH1keKWmDISe88bFfRzUW8OEhVW*f9!QMqOn8shv1YtWb3uquRJg\$\$"
    private val sampleNonHexClientId = "5464fghj-bnmm-jh56-56fh-454345sdff"

    @Test
    fun parsesStandardPipeFourColumnLine() {
        val line = "dsfsd45t4dfg@hotmail.com|Pass123|$sampleToken|$sampleNonHexClientId"
        val parsed = parseMailAccountLine(line, MailApiMode.AUTO, MailFilterType.FACEBOOK)
        assertNotNull(parsed)
        assertEquals("dsfsd45t4dfg@hotmail.com", parsed!!.email)
        assertEquals("Pass123", parsed.password)
        assertEquals(sampleToken, parsed.refreshToken)
        assertEquals(sampleNonHexClientId, parsed.clientId)
    }

    @Test
    fun parsesSmail1sClientSecretAndRoundcubeLines() {
        val smailOauth = "user@gmail.com|$sampleToken|$sampleNonHexClientId|MySecret123"
        val parsedOauth = parseMailAccountLine(smailOauth, MailApiMode.GRAPH, MailFilterType.ALL, MailApiProvider.SMAIL1S)
        assertNotNull(parsedOauth)
        assertEquals("user@gmail.com", parsedOauth!!.email)
        assertEquals(sampleToken, parsedOauth.refreshToken)
        assertEquals(sampleNonHexClientId, parsedOauth.clientId)
        assertEquals("MySecret123", parsedOauth.clientSecret)

        val roundcube = "user@wmhotmail.com|myRoundcubePass"
        val parsedRc = parseMailAccountLine(roundcube, MailApiMode.AUTO, MailFilterType.ALL, MailApiProvider.SMAIL1S)
        assertNotNull(parsedRc)
        assertTrue(parsedRc!!.isPasswordOnly)
        assertEquals("myRoundcubePass", parsedRc.password)
    }

    @Test
    fun parsesSwappedClientIdAndRefreshTokenWithNonHexClientId() {
        val line = "\uFEFFuser@outlook.com|Pass123|$sampleNonHexClientId|$sampleToken"
        val parsed = parseMailAccountLine(line, MailApiMode.GRAPH, MailFilterType.ALL)
        assertNotNull(parsed)
        assertEquals("user@outlook.com", parsed!!.email)
        assertEquals(sampleToken, parsed.refreshToken)
        assertEquals(sampleNonHexClientId, parsed.clientId)
    }

    @Test
    fun parsesColonDelimitedAndFiveColumnLines() {
        val colonLine = "test@hotmail.com:secretPass:$sampleToken:$sampleNonHexClientId"
        val colonParsed = parseMailAccountLine(colonLine, MailApiMode.AUTO, MailFilterType.ALL)
        assertNotNull(colonParsed)
        assertEquals("test@hotmail.com", colonParsed!!.email)
        assertEquals(sampleToken, colonParsed.refreshToken)
        assertEquals(sampleNonHexClientId, colonParsed.clientId)

        val fiveColLine = "five@hotmail.com|secretPass|EXTRA2FA|$sampleToken|$sampleNonHexClientId"
        val fiveParsed = parseMailAccountLine(fiveColLine, MailApiMode.AUTO, MailFilterType.ALL)
        assertNotNull(fiveParsed)
        assertEquals(sampleToken, fiveParsed!!.refreshToken)
        assertEquals(sampleNonHexClientId, fiveParsed.clientId)
    }

    @Test
    fun parsesWrappedSingleMailPaste() {
        val half = sampleToken.length / 2
        val wrapped = "wrap@hotmail.com|pass|${sampleToken.substring(0, half)}\n${sampleToken.substring(half)}|$sampleNonHexClientId"
        val parsed = parseSingleMailAccount(wrapped, MailApiMode.GRAPH, MailFilterType.FACEBOOK)
        assertNotNull(parsed)
        assertEquals(sampleToken, parsed!!.refreshToken)
        assertEquals(sampleNonHexClientId, parsed.clientId)
    }

    @Test
    fun parsesStandardDongVanGraphResponse() {
        val body = """
            {
                "email": "tommiel@hotmail.com",
                "password": "bV1emc",
                "status": true,
                "code": "37589",
                "content": "37589 is your Facebook confirmation code",
                "date": "22:43 - 15/04/2022"
            }
        """.trimIndent()
        val result = HotReaderApiClient.parseApiResponse(body, 200, "https://tools.dongvanfb.net/api/graph_code")
        assertTrue(result.status)
        assertEquals("37589", result.code)
        assertEquals("37589 is your Facebook confirmation code", result.content)
        assertEquals("22:43 - 15/04/2022", result.date)
        assertEquals("", result.errorMessage)
    }

    @Test
    fun extractsCodeFromContentWhenCodeIsFalseOrEmpty() {
        val body = """
            {
                "email": "tommiel@hotmail.com",
                "status": true,
                "code": false,
                "content": "Your Instagram code is 849201. Sent on 15/04/2026 at 22:43",
                "date": "22:43 - 15/04/2026"
            }
        """.trimIndent()
        val result = HotReaderApiClient.parseApiResponse(body, 200, "https://tools.dongvanfb.net/api/graph_code")
        assertTrue(result.status)
        assertEquals("849201", result.code)
    }

    @Test
    fun parsesSmail1sResponseIncludingArabicEmailsWithNoServerCode() {
        val body = """
            {
                "data": [
                    {
                        "email": "arabic_user@outlook.com",
                        "error": null,
                        "mailSource": "graph",
                        "messages": [
                            {
                                "uid": "m1",
                                "from": "Facebook <security@facebookmail.com>",
                                "subject": "\u200F٣٧٥٨٩ هو رمز تأكيد فيسبوك الخاص بك",
                                "date": "2026-05-23 10:35:00",
                                "message": "<html><head><style>table { width: 600px; font-size: 16px; }</style></head><body><p>مرحبًا، رمز تأكيد فيسبوك الخاص بك هو: <b>&rlm;٣٧٥٨٩</b></p></body></html>",
                                "code": null
                            },
                            {
                                "uid": "m0",
                                "from": "Google <no-reply@google.com>",
                                "subject": "رمز التحقق من Google",
                                "date": "2026-05-23 10:20:00",
                                "message": "رمز التحقق الخاص بك هو 849201",
                                "code": ""
                            }
                        ]
                    }
                ]
            }
        """.trimIndent()

        val fbResult = HotReaderApiClient.parseSmail1sResponse(
            body = body,
            httpCode = 200,
            filterType = MailFilterType.FACEBOOK,
            targetEmail = "arabic_user@outlook.com",
        )
        assertTrue(fbResult.status)
        assertEquals("37589", fbResult.code)
        assertEquals("2026-05-23 10:35:00", fbResult.date)

        val googleResult = HotReaderApiClient.parseSmail1sResponse(
            body = body,
            httpCode = 200,
            filterType = MailFilterType.GOOGLE,
            targetEmail = "arabic_user@outlook.com",
        )
        assertTrue(googleResult.status)
        assertEquals("849201", googleResult.code)
    }

    @Test
    fun extractsArabicHtmlAndBidiOtpWithoutPickingCssNumbers() {
        val arabicHtml = """
            <html>
            <head><style>.container { max-width: 1200px; padding: 24px; color: #1877f2; }</style></head>
            <body>
              <div>Copyright 2026 Facebook</div>
              <div>أدخل الرمز التالي لتأكيد حسابك على فيسبوك:</div>
              <div><span>&#8207;FB-591842</span></div>
            </body>
            </html>
        """.trimIndent()
        assertEquals("591842", HotReaderApiClient.extractOtpFromContent(arabicHtml))

        val arabicPersianDigits = "رمز التحقق المؤقت الخاص بك هو: ۵۹۲۸۱۴ بتاريخ 15/04/2026"
        assertEquals("592814", HotReaderApiClient.extractOtpFromContent(arabicPersianDigits))
    }

    @Test
    fun handlesSmail1sAndDongVanErrorsGracefully() {
        val dongVanErr = """
            {
                "status": false,
                "code": false,
                "message": "Refresh token expired"
            }
        """.trimIndent()
        val dvResult = HotReaderApiClient.parseApiResponse(dongVanErr, 200, "https://tools.dongvanfb.net/api/graph_code")
        assertFalse(dvResult.status)
        assertEquals("", dvResult.code)
        assertEquals("Refresh token expired", dvResult.errorMessage)

        val smailErr = """
            {
                "data": [
                    {
                        "email": null,
                        "error": "Đã xảy ra lỗi hệ thống",
                        "messages": []
                    }
                ]
            }
        """.trimIndent()
        val smResult = HotReaderApiClient.parseSmail1sResponse(smailErr, 500, MailFilterType.ALL)
        assertFalse(smResult.status)
        assertEquals("", smResult.code)
        assertEquals("Đã xảy ra lỗi hệ thống", smResult.errorMessage)
    }

    @Test
    fun parsesFirebaseOtpSignalPayloads() {
        val standard = OtpFirebaseSync.parseOtpSignalJson("""{"email":"User@Hotmail.com","code":"582914"}""")
        assertNotNull(standard)
        assertEquals("user@hotmail.com", standard!!.email)
        assertEquals("582914", standard.code)

        val emailOnly = OtpFirebaseSync.parseOtpSignalJson("""{"email":"Target@Outlook.com|extra","code":""}""")
        assertNotNull(emailOnly)
        assertEquals("target@outlook.com", emailOnly!!.email)
        assertEquals("", emailOnly.code)

        val aliasWithTs = OtpFirebaseSync.parseOtpSignalJson("""{"mail":"Alias@Mail.com","otp":"904112","timestamp":1730000001}""")
        assertNotNull(aliasWithTs)
        assertEquals("alias@mail.com", aliasWithTs!!.email)
        assertEquals("904112", aliasWithTs.code)
        assertEquals(1730000001L, aliasWithTs.timestamp)

        val plainString = OtpFirebaseSync.parseOtpSignalJson(""""plain@hotmail.com"""")
        assertNotNull(plainString)
        assertEquals("plain@hotmail.com", plainString!!.email)
        assertEquals("", plainString.code)

        assertEquals(null, OtpFirebaseSync.parseOtpSignalJson("null"))
        assertEquals(null, OtpFirebaseSync.parseOtpSignalJson("""{"email":"","code":"false"}"""))
    }

    @Test
    fun matchesAccountByNormalizedEmailAndDeduplicatesAutoCopy() {
        val acc1 = parseMailAccountLine(
            "Alice@Hotmail.com|pass|$sampleToken|$sampleNonHexClientId",
            MailApiMode.AUTO,
            MailFilterType.FACEBOOK,
        )!!.copy(lastCode = "774411")
        val acc2 = parseMailAccountLine(
            "bob@outlook.com|pass|$sampleToken|$sampleNonHexClientId",
            MailApiMode.AUTO,
            MailFilterType.FACEBOOK,
        )!!

        val matched = HotReaderAutoCopyManager.findAccountForEmail(
            listOf(acc1, acc2),
            "  alice@hotmail.com|extra  ",
        )
        assertNotNull(matched)
        assertEquals("774411", matched!!.lastCode)

        val key = "alice@hotmail.com" to "774411"
        assertTrue(HotReaderAutoCopyManager.shouldCopyOtp(null, 0L, key, 1_000L))
        assertFalse(HotReaderAutoCopyManager.shouldCopyOtp(key, 1_000L, key, 5_000L, windowMs = 10_000L))
        assertTrue(HotReaderAutoCopyManager.shouldCopyOtp(key, 1_000L, key, 12_000L, windowMs = 10_000L))
        assertTrue(HotReaderAutoCopyManager.shouldCopyOtp(key, 1_000L, "alice@hotmail.com" to "889900", 2_000L))
    }

    @Test
    fun autoCopiesOnlyExactFirebaseSignaledEmailAndIgnoresSelfEchoes() {
        // Strict rule: ONLY the signaled email auto-copies; no other email ever auto-copies.
        assertTrue(
            HotReaderAutoCopyManager.shouldAutoCopyEvent(
                firebaseSignalCopyEnabled = true,
                activeSignaledEmail = "Alice@Hotmail.com",
                eventEmail = "alice@hotmail.com",
            ),
        )
        assertFalse(
            HotReaderAutoCopyManager.shouldAutoCopyEvent(
                firebaseSignalCopyEnabled = true,
                activeSignaledEmail = "alice@hotmail.com",
                eventEmail = "bob@outlook.com",
            ),
        )
        assertFalse(
            HotReaderAutoCopyManager.shouldAutoCopyEvent(
                firebaseSignalCopyEnabled = true,
                activeSignaledEmail = "",
                eventEmail = "alice@hotmail.com",
            ),
        )
        assertFalse(
            HotReaderAutoCopyManager.shouldAutoCopyEvent(
                firebaseSignalCopyEnabled = false,
                activeSignaledEmail = "alice@hotmail.com",
                eventEmail = "alice@hotmail.com",
            ),
        )

        // Self-uploaded OTP signals carrying local source must be ignored as echoes
        val selfEcho = OtpFirebaseSync.parseOtpSignalJson(
            """{"email":"bob@outlook.com","code":"445566","source":"hot_reader_local"}""",
        )
        assertNotNull(selfEcho)
        assertTrue(OtpFirebaseSync.isSelfEchoSignal(selfEcho!!))

        val externalSignal = OtpFirebaseSync.parseOtpSignalJson(
            """{"email":"alice@hotmail.com","code":"778899"}""",
        )
        assertNotNull(externalSignal)
        assertFalse(OtpFirebaseSync.isSelfEchoSignal(externalSignal!!))
    }

    @Test
    fun extractsArabicOtpFromRawMimeViewMessageSourceQuotedPrintableAndBase64() {
        // Real-world Arabic Facebook raw MIME "View message source" with RFC-2047 subject,
        // Quoted-Printable UTF-8 text/plain part, and Menlo Park 94025 footer.
        val rawQpMime = """
            MIME-Version: 1.0
            From: =?UTF-8?B?2YHZitiz2KjZiNmD?= <registration@facebookmail.com>
            Subject: =?UTF-8?B?2LHZhdizINiq2KPYo9mK2K8g2YHZitiz2KjZiNmD?=
            Content-Type: multipart/alternative; boundary="fb_boundary_123"

            --fb_boundary_123
            Content-Type: text/plain; charset="UTF-8"
            Content-Transfer-Encoding: quoted-printable

            =D9=85=D8=B1=D8=AD=D8=A8=D8=A7=D9=8B=D8=8C

            =D8=A3=D8=AF=D8=AE=D9=84 =D8=A7=D9=84=D8=B1=D9=85=D8=B2 =D8=A7=D9=84=D8=AA=D8=A7=D9=84=D9=8A =D9=84=D8=AA=D8=A3=D9=83=D9=8A=D8=AF =D8=AD=D8=B3=D8=A7=D8=A8=D9=83 =D8=B9=D9=84=D9=89 =D9=81=D9=8A=D8=B3=D8=A8=D9=88=D9=83:

            64829

            Meta Platforms, Inc., Menlo Park, CA 94025
            --fb_boundary_123
            Content-Type: text/html; charset="UTF-8"
            Content-Transfer-Encoding: quoted-printable

            <html><body><div>Menlo Park, CA 94025</div></body></html>
            --fb_boundary_123--
        """.trimIndent()

        val extracted = HotReaderApiClient.extractOtpAndSnippetFromMimeSource(rawQpMime)
        assertEquals("64829", extracted.code)
        assertTrue(extracted.displayContent.contains("فيسبوك"))
        assertEquals("64829", HotReaderApiClient.extractOtpFromContent(rawQpMime))

        // Base64-encoded Arabic text/plain MIME source (with Arabic-Indic digits)
        val plainArabicBody = "مرحباً،\n\nرمز التحقق الخاص بك على فيسبوك هو:\n\n٧٣٩١٠٥\n"
        val base64Body = java.util.Base64.getEncoder().encodeToString(plainArabicBody.toByteArray(Charsets.UTF_8))
        val rawBase64Mime = """
            MIME-Version: 1.0
            From: Facebook <security@facebookmail.com>
            Subject: =?UTF-8?B?2LHZhdizINin2YTYqtit2YLZgg==?=
            Content-Type: text/plain; charset="UTF-8"
            Content-Transfer-Encoding: base64

            $base64Body
        """.trimIndent()
        assertEquals("739105", HotReaderApiClient.extractOtpFromContent(rawBase64Mime))
    }

    @Test
    fun fetchesRawMimeSourceForArabicMicrosoftGraphMessagesAndJoinsSplitDigits() {
        val graphListJson = """
            {
                "value": [
                    {
                        "id": "AAMkADarabicMsg1",
                        "subject": "تأكيد حسابك على فيسبوك",
                        "receivedDateTime": "2026-12-11T10:15:00Z",
                        "from": {
                            "emailAddress": {
                                "name": "فيسبوك",
                                "address": "registration@facebookmail.com"
                            }
                        },
                        "bodyPreview": "مرحباً، يرجى تأكيد حسابك على فيسبوك.",
                        "body": {
                            "contentType": "text",
                            "content": "مرحباً، يرجى تأكيد حسابك على فيسبوك. Meta Platforms, Inc., Menlo Park, CA 94025"
                        }
                    }
                ]
            }
        """.trimIndent()

        val rawMimeForMessage = """
            MIME-Version: 1.0
            From: Facebook <registration@facebookmail.com>
            Subject: =?UTF-8?B?2KrYo9mD2YrYryDYrdiz2KfYqNmD?=
            Content-Type: multipart/alternative; boundary="b1"

            --b1
            Content-Type: text/plain; charset="UTF-8"
            Content-Transfer-Encoding: 8bit

            أدخل رمز التأكيد التالي لإكمال التسجيل:

            492018

            --b1--
        """.trimIndent()

        val result = HotReaderApiClient.parseMicrosoftGraphMessagesResponse(
            body = graphListJson,
            httpCode = 200,
            filterType = MailFilterType.FACEBOOK,
            fetchRawMimeSource = { id -> if (id == "AAMkADarabicMsg1") rawMimeForMessage else null },
        )
        assertTrue(result.status)
        assertEquals("492018", result.code)

        // Inline HTML tags splitting digits + URL confirmation fallback
        val splitHtml = """
            <div dir="rtl">أدخل الرمز التالي لتأكيد حسابك:</div>
            <p><span>5</span><span>1</span><span>8</span><span>3</span><span>9</span></p>
        """.trimIndent()
        assertEquals("51839", HotReaderApiClient.extractOtpFromContent(splitHtml))

        val urlOnlyHtml = """
            <a href="https://www.facebook.com/n/?confirmemail.php&amp;c=839201&amp;e=user%40outlook.com">تأكيد الحساب</a>
        """.trimIndent()
        assertEquals("839201", HotReaderApiClient.extractOtpFromContent(urlOnlyHtml))
    }
}
