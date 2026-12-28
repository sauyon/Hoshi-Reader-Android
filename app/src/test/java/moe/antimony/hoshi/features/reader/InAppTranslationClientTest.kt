package moe.antimony.hoshi.features.reader

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InAppTranslationClientTest {
    @Test
    fun parsesMultiSegmentTranslationWithDetectedSourceLanguage() {
        val body = """
            [
              [
                ["Harutora realized his mistake ", "春虎が過ちを知ったのは、", null, null, 10],
                ["when his parents told him.", "両親から聞かされたときだ。", null, null, 10]
              ],
              null,
              "ja"
            ]
        """.trimIndent()

        val result = InAppTranslationClient.parseGoogleTranslateResponse(body)
        assertTrue(result is InAppTranslationResult.Success)
        val success = result as InAppTranslationResult.Success
        assertEquals(
            "Harutora realized his mistake when his parents told him.",
            success.translatedText,
        )
        assertEquals("ja", success.detectedSourceLanguage)
    }

    @Test
    fun preservesQuotesPunctuationAndNewlinesAcrossSegments() {
        val body = """
            [
              [
                ["\"Wait,\" she said.\n", "「待って」と彼女は言った。\n", null, null, 10],
                ["Isn't that strange?", "おかしくない？", null, null, 10]
              ],
              null,
              "ja"
            ]
        """.trimIndent()

        val result = InAppTranslationClient.parseGoogleTranslateResponse(body)
        val success = result as InAppTranslationResult.Success
        assertEquals("\"Wait,\" she said.\nIsn't that strange?", success.translatedText)
    }

    @Test
    fun handlesMissingDetectedLanguageGracefully() {
        val body = """[[["Hello","こんにちは"]]]"""
        val result = InAppTranslationClient.parseGoogleTranslateResponse(body)
        val success = result as InAppTranslationResult.Success
        assertEquals("Hello", success.translatedText)
        assertNull(success.detectedSourceLanguage)
    }

    @Test
    fun returnsInvalidResponseForEmptyOrMalformedBodies() {
        val invalidBodies = listOf(
            "",
            "   ",
            "<html><body>502 Bad Gateway</body></html>",
            "{}",
            "[]",
            "[null, null, \"ja\"]",
            "[[[null, \"春虎\"]]]",
            "[[[\"   \", \"   \"]]]",
        )
        invalidBodies.forEach { body ->
            val result = InAppTranslationClient.parseGoogleTranslateResponse(body)
            assertEquals(
                "Expected InvalidResponse for body: $body",
                InAppTranslationResult.Error(InAppTranslationErrorKind.InvalidResponse),
                result,
            )
        }
    }

    @Test
    fun translateSendsExpectedQueryParametersAndDecodesResult() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""[[["realized the mistake","過ちを知った",null,null,10]],null,"ja"]"""),
        )
        server.start()
        try {
            val client = InAppTranslationClient(
                httpClient = OkHttpClient(),
                endpointUrl = server.url("/translate_a/single").toString(),
            )
            val result = client.translate("  過ちを知った  ")
            assertEquals(
                InAppTranslationResult.Success("realized the mistake", "ja"),
                result,
            )

            val recorded = server.takeRequest()
            val url = recorded.requestUrl!!
            assertEquals("gtx", url.queryParameter("client"))
            assertEquals("auto", url.queryParameter("sl"))
            assertEquals("en", url.queryParameter("tl"))
            assertEquals("t", url.queryParameter("dt"))
            assertEquals("過ちを知った", url.queryParameter("q"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun translateReturnsEmptyInputWithoutNetworkCall() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val client = InAppTranslationClient(
                httpClient = OkHttpClient(),
                endpointUrl = server.url("/translate_a/single").toString(),
            )
            val result = client.translate("   \n\t  ")
            assertEquals(
                InAppTranslationResult.Error(InAppTranslationErrorKind.EmptyInput),
                result,
            )
            assertEquals(0, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun translateMapsHttpErrorsToServiceUnavailable() = runTest {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(429).setBody("Too Many Requests"))
        server.start()
        try {
            val client = InAppTranslationClient(
                httpClient = OkHttpClient(),
                endpointUrl = server.url("/translate_a/single").toString(),
            )
            val result = client.translate("春虎")
            assertEquals(
                InAppTranslationResult.Error(InAppTranslationErrorKind.ServiceUnavailable),
                result,
            )
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun translateMapsConnectionFailureToOffline() = runTest {
        val server = MockWebServer()
        server.start()
        val deadUrl = server.url("/translate_a/single").toString()
        server.shutdown()

        val client = InAppTranslationClient(
            httpClient = OkHttpClient(),
            endpointUrl = deadUrl,
        )
        val result = client.translate("春虎")
        assertEquals(
            InAppTranslationResult.Error(InAppTranslationErrorKind.Offline),
            result,
        )
    }
}
