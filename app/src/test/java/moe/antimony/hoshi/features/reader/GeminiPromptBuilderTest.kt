package moe.antimony.hoshi.features.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiPromptBuilderTest {
    @Test
    fun buildsFullPromptWithBookChapterPassageAndContext() {
        val prompt = GeminiPromptBuilder.buildPrompt(
            GeminiReadingPassage(
                text = "が過ちを知っ",
                sentenceContext = "春虎が過ちを知ったのは、夏目が「見える子」なのだと両親から聞かされたときだ。",
                bookTitle = "東京レイヴンズ1 SHAMAN＊CLAN",
                chapterTitle = "プロローグ",
            ),
        )

        assertTrue(prompt.contains("I'm reading \"東京レイヴンズ1 SHAMAN＊CLAN\" (プロローグ)."))
        assertTrue(prompt.contains("Passage: 「が過ちを知っ」"))
        assertTrue(prompt.contains("Context: 春虎が過ちを知ったのは、夏目が「見える子」なのだと両親から聞かされたときだ。"))
        assertTrue(prompt.contains("Translate naturally and briefly explain the nuance, vocabulary, or grammar"))
    }

    @Test
    fun omitsBookHeaderWhenBlankAndAvoidsDuplicateChapterTitle() {
        val withoutBook = GeminiPromptBuilder.buildPrompt(
            GeminiReadingPassage(
                text = "無理矢理笑顔を作って",
                sentenceContext = "無理矢理笑顔を作って",
            ),
        )
        assertFalse(withoutBook.contains("I'm reading"))
        assertFalse(withoutBook.contains("Context:"))
        assertTrue(withoutBook.contains("Passage: 「無理矢理笑顔を作って」"))

        val sameTitle = GeminiPromptBuilder.buildPrompt(
            GeminiReadingPassage(
                text = "陰陽師",
                bookTitle = "東京レイヴンズ",
                chapterTitle = "東京レイヴンズ",
            ),
        )
        assertTrue(sameTitle.startsWith("I'm reading \"東京レイヴンズ\".\n"))
        assertFalse(sameTitle.contains("(東京レイヴンズ)"))
    }

    @Test
    fun normalizesWhitespaceAndZeroWidthNoise() {
        val normalized = GeminiPromptBuilder.normalizeText("  春虎\u200Bが　　過ち\r\n\r\n\r\nを知った\uFEFF  ")
        assertEquals("春虎が 過ち\n\nを知った", normalized)
    }

    @Test
    fun truncatesOverlongContextCleanly() {
        val longContext = "あ".repeat(500)
        val prompt = GeminiPromptBuilder.buildPrompt(
            GeminiReadingPassage(
                text = "過ち",
                sentenceContext = longContext,
            ),
        )
        val contextLine = prompt.lines().first { it.startsWith("Context: ") }
        assertTrue(contextLine.endsWith("…"))
        assertTrue(contextLine.length <= "Context: ".length + 360)
    }

    @Test
    fun buildsGeneralReadingPromptWhenPassageIsEmpty() {
        val prompt = GeminiPromptBuilder.buildPrompt(
            GeminiReadingPassage(
                text = "",
                bookTitle = "東京レイヴンズ1",
            ),
        )
        assertTrue(prompt.contains("I'm reading \"東京レイヴンズ1\"."))
        assertFalse(prompt.contains("Passage:"))
        assertTrue(prompt.contains("may ask questions about translation, nuance, vocabulary, or grammar"))
    }

    @Test
    fun sanitizesAndroidWebViewUserAgentWhilePreservingChromiumVersion() {
        val nomadWebViewUa =
            "Mozilla/5.0 (Linux; Android 11; Supernote Nomad Build/RQ3A.211001.001; wv) " +
                "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/159.0.8154.80 Mobile Safari/537.36"

        val sanitized = GeminiWebViewUserAgent.sanitize(nomadWebViewUa)

        assertEquals(
            "Mozilla/5.0 (Linux; Android 11; Supernote Nomad Build/RQ3A.211001.001) " +
                "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/159.0.8154.80 Mobile Safari/537.36",
            sanitized,
        )
        assertFalse(sanitized.contains("; wv", ignoreCase = true))
        assertFalse(sanitized.contains("Version/4.0", ignoreCase = true))
        assertTrue(sanitized.contains("Chrome/159.0.8154.80"))
        assertTrue(sanitized.contains("Mobile Safari/537.36"))
    }

    @Test
    fun sanitizerHandlesEdgeCasesCleanly() {
        assertEquals("", GeminiWebViewUserAgent.sanitize("   "))

        val alreadyClean =
            "Mozilla/5.0 (Linux; Android 11; Pixel) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/159.0.8154.80 Mobile Safari/537.36"
        assertEquals(alreadyClean, GeminiWebViewUserAgent.sanitize(alreadyClean))

        val upperCaseWv =
            "Mozilla/5.0 (Linux; Android 11; Nomad; WV) AppleWebKit/537.36 Version/4.0 Chrome/159.0.8154.80 Mobile Safari/537.36"
        val sanitizedUpper = GeminiWebViewUserAgent.sanitize(upperCaseWv)
        assertFalse(sanitizedUpper.contains("wv", ignoreCase = true))
        assertFalse(sanitizedUpper.contains("Version/4.0", ignoreCase = true))
        assertTrue(sanitizedUpper.contains("Chrome/159.0.8154.80"))
    }

    @Test
    fun composerScriptGuardsHostAndEscapesPromptSafely() {
        val script = GeminiComposerInjector.buildInsertPromptScript("Line 1 \"quoted\"\nLine 2 \\ slash")
        assertTrue(script.contains("window.location.hostname !== 'gemini.google.com'"))
        assertTrue(script.contains("\\\"quoted\\\""))
        assertTrue(script.contains("\\nLine 2"))
        assertTrue(script.contains("\\\\ slash"))
    }
}
