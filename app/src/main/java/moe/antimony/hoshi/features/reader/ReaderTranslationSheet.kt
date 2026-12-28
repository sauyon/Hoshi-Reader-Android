package moe.antimony.hoshi.features.reader

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.util.Locale
import moe.antimony.hoshi.R
import moe.antimony.hoshi.ui.theme.LocalHoshiEInkMode
import moe.antimony.hoshi.ui.theme.hoshiSurfaces

internal data class ReaderTranslationRequest(
    val text: String,
    val sentence: String = "",
    val surroundingContext: String = "",
)

private sealed interface TranslationLoadState {
    data object Loading : TranslationLoadState
    data class Loaded(val translatedText: String, val detectedSourceLanguage: String?) : TranslationLoadState
    data class Failed(val kind: InAppTranslationErrorKind) : TranslationLoadState
}

/**
 * Crisp, zero-animation E-Ink-optimized in-app translation overlay sheet.
 * Translates the circled/selected phrase immediately and offers an optional one-tap
 * full-sentence translation plus an "Ask Gemini" handoff.
 */
@Composable
internal fun ReaderTranslationSheet(
    request: ReaderTranslationRequest,
    client: InAppTranslationClient,
    targetLanguage: String = InAppTranslationClient.DEFAULT_TARGET_LANGUAGE,
    onAskGemini: (ReaderTranslationRequest) -> Unit,
    onCopy: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val eInk = LocalHoshiEInkMode.current
    val scheme = MaterialTheme.colorScheme
    val surfaces = hoshiSurfaces
    val containerColor = if (eInk) scheme.surface else surfaces.overlay
    val contentColor = if (eInk) scheme.onSurface else surfaces.content
    val secondaryColor = if (eInk) contentColor.copy(alpha = 0.78f) else scheme.onSurfaceVariant
    val borderColor = if (eInk) contentColor else surfaces.outline
    val borderWidth = if (eInk) 1.5.dp else 1.dp

    val normalizedText = remember(request.text) { request.text.trim() }
    val normalizedSentence = remember(request.sentence) { request.sentence.trim() }
    val hasDistinctSentence = remember(normalizedText, normalizedSentence) {
        normalizedSentence.isNotEmpty() && normalizedSentence != normalizedText
    }

    var retryToken by remember(request) { mutableIntStateOf(0) }
    var phraseState by remember(request) { mutableStateOf<TranslationLoadState>(TranslationLoadState.Loading) }
    var showFullSentence by remember(request) { mutableStateOf(false) }
    var sentenceRetryToken by remember(request) { mutableIntStateOf(0) }
    var sentenceState by remember(request) { mutableStateOf<TranslationLoadState?>(null) }

    LaunchedEffect(normalizedText, targetLanguage, retryToken) {
        phraseState = TranslationLoadState.Loading
        phraseState = when (val result = client.translate(normalizedText, targetLanguage = targetLanguage)) {
            is InAppTranslationResult.Success -> TranslationLoadState.Loaded(
                translatedText = result.translatedText,
                detectedSourceLanguage = result.detectedSourceLanguage,
            )
            is InAppTranslationResult.Error -> TranslationLoadState.Failed(result.kind)
        }
    }

    LaunchedEffect(showFullSentence, normalizedSentence, targetLanguage, sentenceRetryToken) {
        if (!showFullSentence || !hasDistinctSentence) return@LaunchedEffect
        sentenceState = TranslationLoadState.Loading
        sentenceState = when (val result = client.translate(normalizedSentence, targetLanguage = targetLanguage)) {
            is InAppTranslationResult.Success -> TranslationLoadState.Loaded(
                translatedText = result.translatedText,
                detectedSourceLanguage = result.detectedSourceLanguage,
            )
            is InAppTranslationResult.Error -> TranslationLoadState.Failed(result.kind)
        }
    }

    BackHandler(onBack = onDismiss)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(if (eInk) Color.Transparent else Color.Black.copy(alpha = 0.28f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 16.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
            shape = RoundedCornerShape(16.dp),
            color = containerColor,
            contentColor = contentColor,
            border = BorderStroke(borderWidth, borderColor),
            shadowElevation = if (eInk) 0.dp else 8.dp,
            tonalElevation = 0.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.external_lookup_translate),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = contentColor,
                        )
                        val detected = (phraseState as? TranslationLoadState.Loaded)?.detectedSourceLanguage
                        if (!detected.isNullOrBlank()) {
                            val badge = "${detected.uppercase(Locale.US)} → ${targetLanguage.uppercase(Locale.US)}"
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = Color.Transparent,
                                border = BorderStroke(1.dp, borderColor),
                            ) {
                                Text(
                                    text = badge,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = contentColor,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.action_close),
                        tint = contentColor,
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onDismiss)
                            .padding(4.dp),
                    )
                }

                HorizontalDivider(thickness = 1.dp, color = borderColor.copy(alpha = if (eInk) 1f else 0.4f))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        color = if (eInk) containerColor else scheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, borderColor.copy(alpha = if (eInk) 0.85f else 0.45f)),
                    ) {
                        SelectionContainer {
                            Text(
                                text = normalizedText,
                                style = MaterialTheme.typography.bodyMedium,
                                color = secondaryColor,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }

                    when (val state = phraseState) {
                        TranslationLoadState.Loading -> {
                            Text(
                                text = stringResource(R.string.reader_translate_loading),
                                style = MaterialTheme.typography.bodyLarge,
                                color = secondaryColor,
                                modifier = Modifier.padding(vertical = 4.dp),
                            )
                        }

                        is TranslationLoadState.Loaded -> {
                            SelectionContainer {
                                Text(
                                    text = state.translatedText,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                    color = contentColor,
                                    modifier = Modifier.padding(vertical = 2.dp),
                                )
                            }
                        }

                        is TranslationLoadState.Failed -> {
                            Text(
                                text = stringResource(translationErrorMessageRes(state.kind)),
                                style = MaterialTheme.typography.bodyMedium,
                                color = contentColor,
                                modifier = Modifier.padding(vertical = 2.dp),
                            )
                        }
                    }

                    if (hasDistinctSentence) {
                        if (!showFullSentence) {
                            Surface(
                                onClick = { showFullSentence = true },
                                shape = RoundedCornerShape(10.dp),
                                color = Color.Transparent,
                                border = BorderStroke(1.dp, borderColor),
                            ) {
                                Text(
                                    text = stringResource(R.string.reader_translate_full_sentence),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = contentColor,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                        } else {
                            HorizontalDivider(
                                thickness = 1.dp,
                                color = borderColor.copy(alpha = if (eInk) 0.6f else 0.35f),
                            )
                            Text(
                                text = stringResource(R.string.reader_translate_sentence_context),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = secondaryColor,
                            )
                            SelectionContainer {
                                Text(
                                    text = normalizedSentence,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = secondaryColor,
                                )
                            }
                            when (val sState = sentenceState) {
                                null, TranslationLoadState.Loading -> {
                                    Text(
                                        text = stringResource(R.string.reader_translate_loading),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = secondaryColor,
                                    )
                                }

                                is TranslationLoadState.Loaded -> {
                                    SelectionContainer {
                                        Text(
                                            text = sState.translatedText,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = contentColor,
                                        )
                                    }
                                }

                                is TranslationLoadState.Failed -> {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(
                                            text = stringResource(translationErrorMessageRes(sState.kind)),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = contentColor,
                                            modifier = Modifier.weight(1f),
                                        )
                                        TranslationSheetButton(
                                            label = stringResource(R.string.settings_retry),
                                            emphasized = false,
                                            onClick = { sentenceRetryToken++ },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(2.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TranslationSheetButton(
                        label = stringResource(R.string.reader_ask_gemini),
                        emphasized = true,
                        onClick = { onAskGemini(request) },
                    )
                    val copyPayload = (phraseState as? TranslationLoadState.Loaded)?.translatedText ?: normalizedText
                    TranslationSheetButton(
                        label = stringResource(R.string.action_copy),
                        emphasized = false,
                        onClick = { onCopy(copyPayload) },
                    )
                    if (phraseState is TranslationLoadState.Failed) {
                        TranslationSheetButton(
                            label = stringResource(R.string.settings_retry),
                            emphasized = false,
                            onClick = { retryToken++ },
                        )
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    TranslationSheetButton(
                        label = stringResource(R.string.action_close),
                        emphasized = false,
                        onClick = onDismiss,
                    )
                }
            }
        }
    }
}

@Composable
private fun TranslationSheetButton(
    label: String,
    emphasized: Boolean,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val eInk = LocalHoshiEInkMode.current
    val bg = when {
        emphasized && eInk -> scheme.onSurface
        emphasized -> scheme.primary
        else -> Color.Transparent
    }
    val fg = when {
        emphasized && eInk -> scheme.surface
        emphasized -> scheme.onPrimary
        else -> scheme.onSurface
    }
    val border = if (!emphasized) {
        BorderStroke(1.dp, if (eInk) scheme.onSurface else scheme.outline)
    } else null
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = bg,
        contentColor = fg,
        border = border,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
        )
    }
}

private fun translationErrorMessageRes(kind: InAppTranslationErrorKind): Int = when (kind) {
    InAppTranslationErrorKind.EmptyInput -> R.string.reader_translate_error_empty
    InAppTranslationErrorKind.Offline -> R.string.reader_translate_error_offline
    InAppTranslationErrorKind.Timeout -> R.string.reader_translate_error_timeout
    InAppTranslationErrorKind.ServiceUnavailable -> R.string.reader_translate_error_unavailable
    InAppTranslationErrorKind.InvalidResponse -> R.string.reader_translate_error_invalid
}
