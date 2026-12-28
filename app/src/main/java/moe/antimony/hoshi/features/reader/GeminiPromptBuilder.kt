package moe.antimony.hoshi.features.reader

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive

internal data class GeminiReadingPassage(
    val text: String,
    val sentenceContext: String = "",
    val bookTitle: String = "",
    val chapterTitle: String = "",
)

/**
 * Formats concise, context-aware reading prompts for Google Gemini.
 */
internal object GeminiPromptBuilder {
    private const val MAX_CONTEXT_LENGTH = 360
    private val FURIGANA_PAREN_NOISE = Regex("[\u200B\uFEFF\u00AD]")
    private val HORIZONTAL_WHITESPACE = Regex("[ \\t\\u3000]+")
    private val MULTI_NEWLINES = Regex("\\n{3,}")

    internal fun normalizeText(raw: String): String {
        val cleaned = raw
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .replace(FURIGANA_PAREN_NOISE, "")
            .lines()
            .joinToString("\n") { line ->
                line.replace(HORIZONTAL_WHITESPACE, " ").trim()
            }
            .replace(MULTI_NEWLINES, "\n\n")
            .trim()
        return cleaned
    }

    internal fun buildPrompt(passage: GeminiReadingPassage): String {
        val text = normalizeText(passage.text)
        val context = normalizeText(passage.sentenceContext).let { normalized ->
            if (normalized.length <= MAX_CONTEXT_LENGTH) normalized
            else normalized.take(MAX_CONTEXT_LENGTH - 1).trimEnd() + "…"
        }
        val bookTitle = normalizeText(passage.bookTitle)
        val chapterTitle = normalizeText(passage.chapterTitle)

        return buildString {
            if (bookTitle.isNotEmpty()) {
                append("I'm reading \"")
                append(bookTitle)
                append("\"")
                if (chapterTitle.isNotEmpty() && !chapterTitle.equals(bookTitle, ignoreCase = true)) {
                    append(" (")
                    append(chapterTitle)
                    append(")")
                }
                append(".\n")
            }
            if (text.isNotEmpty()) {
                append("Passage: 「")
                append(text)
                append("」\n")
            }
            if (context.isNotEmpty() && context != text) {
                append("Context: ")
                append(context)
                append("\n")
            }
            append(
                if (text.isNotEmpty()) {
                    "Translate naturally and briefly explain the nuance, vocabulary, or grammar of the highlighted part in context."
                } else {
                    "I'm reading this book in Japanese and may ask questions about translation, nuance, vocabulary, or grammar."
                },
            )
        }.trim()
    }
}

/**
 * Sanitizes Android WebView's default User-Agent so Google Sign-In (`accounts.google.com`)
 * accepts the embedded Chromium browser instead of rejecting it with `disallowed_useragent`.
 */
internal object GeminiWebViewUserAgent {
    private val WEBVIEW_TOKEN = Regex(";\\s*wv\\b", RegexOption.IGNORE_CASE)
    private val STANDALONE_WV_TOKEN = Regex("\\bwv\\s*;\\s*", RegexOption.IGNORE_CASE)
    private val VERSION_TOKEN = Regex("\\s*\\bVersion/\\d+(?:\\.\\d+)*\\b", RegexOption.IGNORE_CASE)
    private val MULTI_SPACE = Regex(" {2,}")

    fun sanitize(defaultUserAgent: String): String {
        val trimmed = defaultUserAgent.trim()
        if (trimmed.isEmpty()) return trimmed
        return trimmed
            .replace(WEBVIEW_TOKEN, "")
            .replace(STANDALONE_WV_TOKEN, "")
            .replace(VERSION_TOKEN, "")
            .replace(" ;", ";")
            .replace("( ", "(")
            .replace(" )", ")")
            .replace(MULTI_SPACE, " ")
            .trim()
    }
}

/**
 * Safe DOM helper scripts for the Gemini WebView.
 * Strictly guards on `gemini.google.com` so Google sign-in pages are never touched.
 */
internal object GeminiComposerInjector {
    const val GEMINI_HOST = "gemini.google.com"
    const val GEMINI_APP_URL = "https://gemini.google.com/app"

    fun buildInsertPromptScript(prompt: String): String {
        val quotedPrompt = Json.encodeToString(JsonPrimitive.serializer(), JsonPrimitive(prompt))
        return """
            (function() {
              try {
                if (window.location.hostname !== '$GEMINI_HOST') return 'wrong_host';
                var promptText = $quotedPrompt;
                var selectors = [
                  'rich-textarea .ql-editor[contenteditable="true"]',
                  'div.ql-editor[contenteditable="true"]',
                  'div[contenteditable="true"][role="textbox"]',
                  'textarea[aria-label]',
                  'textarea'
                ];
                var el = null;
                for (var i = 0; i < selectors.length; i++) {
                  var candidate = document.querySelector(selectors[i]);
                  if (candidate && candidate.offsetParent !== null) {
                    el = candidate;
                    break;
                  }
                }
                if (!el) return 'not_ready';
                el.focus();
                if (el.tagName === 'TEXTAREA' || el.tagName === 'INPUT') {
                  var setter = Object.getOwnPropertyDescriptor(window.HTMLTextAreaElement.prototype, 'value');
                  if (setter && setter.set) {
                    setter.set.call(el, promptText);
                  } else {
                    el.value = promptText;
                  }
                  el.dispatchEvent(new Event('input', { bubbles: true }));
                  el.dispatchEvent(new Event('change', { bubbles: true }));
                  return 'inserted';
                }
                var sel = window.getSelection();
                if (sel) {
                  var range = document.createRange();
                  range.selectNodeContents(el);
                  sel.removeAllRanges();
                  sel.addRange(range);
                }
                var usedExec = false;
                try {
                  usedExec = !!(document.execCommand && document.execCommand('insertText', false, promptText));
                } catch (_) {
                  usedExec = false;
                }
                if (!usedExec || (el.textContent || '').trim().length === 0) {
                  el.textContent = promptText;
                  el.dispatchEvent(new InputEvent('input', { bubbles: true, inputType: 'insertText', data: promptText }));
                }
                return 'inserted';
              } catch (e) {
                return 'error';
              }
            })();
        """.trimIndent()
    }

    fun buildEInkMotionReductionScript(): String = """
        (function() {
          try {
            if (window.location.hostname !== '$GEMINI_HOST') return;
            var id = 'hoshi-gemini-eink-style';
            if (document.getElementById(id)) return;
            var style = document.createElement('style');
            style.id = id;
            style.textContent = '*, *::before, *::after { animation-duration: 0.001ms !important; animation-iteration-count: 1 !important; transition-duration: 0.001ms !important; scroll-behavior: auto !important; }';
            (document.head || document.documentElement).appendChild(style);
          } catch (_) {}
        })();
    """.trimIndent()
}
