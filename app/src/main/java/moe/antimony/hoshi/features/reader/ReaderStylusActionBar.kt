package moe.antimony.hoshi.features.reader

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import moe.antimony.hoshi.R
import moe.antimony.hoshi.epub.HighlightColor
import moe.antimony.hoshi.epub.ReaderHighlight
import moe.antimony.hoshi.ui.theme.LocalHoshiEInkMode
import moe.antimony.hoshi.ui.theme.hoshiSurfaces

internal sealed interface ReaderStylusBanner {
    data class CircledSelection(
        val text: String,
        val sentence: String,
    ) : ReaderStylusBanner

    data class HighlightCreated(
        val highlightIds: List<String>,
        val color: HighlightColor,
    ) : ReaderStylusBanner

    data class HighlightErased(
        val removedHighlights: List<ReaderHighlight>,
    ) : ReaderStylusBanner
}

/**
 * Compact, high-contrast e-ink-friendly action pill shown after stylus gestures
 * (Circle -> Translate / Copy / Highlight; Line -> Color switch / Undo; Erase -> Undo).
 */
@Composable
internal fun ReaderStylusActionBar(
    banner: ReaderStylusBanner,
    onTranslate: (String) -> Unit,
    onCopy: (String) -> Unit,
    onHighlightCircled: () -> Unit,
    onRecolorHighlight: (List<String>, HighlightColor) -> Unit,
    onUndoCreateHighlight: (List<String>) -> Unit,
    onUndoEraseHighlight: (List<ReaderHighlight>) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val eInk = LocalHoshiEInkMode.current
    val surfaces = hoshiSurfaces
    val containerColor = if (eInk) MaterialTheme.colorScheme.surface else surfaces.overlay
    val contentColor = if (eInk) MaterialTheme.colorScheme.onSurface else surfaces.content
    val border = BorderStroke(
        width = if (eInk) 1.5.dp else 1.dp,
        color = if (eInk) contentColor else surfaces.outline,
    )

    if (banner is ReaderStylusBanner.HighlightCreated || banner is ReaderStylusBanner.HighlightErased) {
        LaunchedEffect(banner) {
            delay(4_000L)
            onDismiss()
        }
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        color = containerColor,
        contentColor = contentColor,
        border = border,
        shadowElevation = if (eInk) 0.dp else 4.dp,
        tonalElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (banner) {
                is ReaderStylusBanner.CircledSelection -> {
                    val preview = banner.text.trim().replace('\n', ' ')
                    if (preview.isNotEmpty()) {
                        Text(
                            text = preview,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    StylusPillButton(
                        label = stringResource(R.string.external_lookup_translate),
                        emphasized = true,
                        onClick = { onTranslate(banner.text) },
                    )
                    StylusPillButton(
                        label = stringResource(R.string.action_copy),
                        emphasized = false,
                        onClick = { onCopy(banner.text) },
                    )
                    StylusPillButton(
                        label = stringResource(R.string.reader_highlight_action),
                        emphasized = false,
                        onClick = onHighlightCircled,
                    )
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.action_close),
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onDismiss)
                            .padding(2.dp),
                    )
                }

                is ReaderStylusBanner.HighlightCreated -> {
                    Text(
                        text = stringResource(R.string.reader_stylus_highlighted),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HighlightColor.entries.forEach { color ->
                            val selected = color == banner.color
                            Box(
                                modifier = Modifier
                                    .size(if (selected) 20.dp else 16.dp)
                                    .clip(CircleShape)
                                    .background(Color(color.swatchArgb))
                                    .border(
                                        width = if (selected) 2.dp else 1.dp,
                                        color = contentColor,
                                        shape = CircleShape,
                                    )
                                    .clickable { onRecolorHighlight(banner.highlightIds, color) },
                            )
                        }
                    }
                    StylusPillButton(
                        label = stringResource(R.string.reader_stylus_undo),
                        emphasized = false,
                        onClick = { onUndoCreateHighlight(banner.highlightIds) },
                    )
                }

                is ReaderStylusBanner.HighlightErased -> {
                    Text(
                        text = stringResource(R.string.reader_stylus_erased),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    StylusPillButton(
                        label = stringResource(R.string.reader_stylus_undo),
                        emphasized = true,
                        onClick = { onUndoEraseHighlight(banner.removedHighlights) },
                    )
                }
            }
        }
    }
}

@Composable
private fun StylusPillButton(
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
    val border = if (!emphasized && eInk) BorderStroke(1.dp, scheme.onSurface) else null
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = bg,
        contentColor = fg,
        border = border,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

internal fun copyStylusTextToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("hoshi-stylus-selection", text))
    Toast.makeText(context, R.string.reader_stylus_copied, Toast.LENGTH_SHORT).show()
}

/**
 * Translates or shares circled text using Android ACTION_PROCESS_TEXT (preferring an external
 * translator app over Hoshi itself), falling back to ACTION_SEND share sheet, and finally
 * copying to clipboard if the e-ink device has no external text handler installed.
 */
internal fun launchStylusTranslateOrShare(context: Context, text: String) {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return

    val processTextIntent = Intent(Intent.ACTION_PROCESS_TEXT).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_PROCESS_TEXT, trimmed)
        putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
    }
    val externalProcessHandlers = queryIntentActivitiesCompat(context.packageManager, processTextIntent)
        .filter { it.activityInfo?.packageName != context.packageName }
    if (externalProcessHandlers.isNotEmpty()) {
        val target = externalProcessHandlers.first().activityInfo
        val launch = if (externalProcessHandlers.size == 1 && target != null) {
            Intent(processTextIntent).setClassName(target.packageName, target.name)
        } else {
            Intent.createChooser(processTextIntent, context.getString(R.string.external_lookup_translate))
        }
        runCatching {
            context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
    }

    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, trimmed)
    }
    val externalSendHandlers = queryIntentActivitiesCompat(context.packageManager, sendIntent)
        .filter { it.activityInfo?.packageName != context.packageName }
    if (externalSendHandlers.isNotEmpty()) {
        val chooser = Intent.createChooser(sendIntent, context.getString(R.string.external_lookup_translate))
        runCatching {
            context.startActivity(chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
    }

    copyStylusTextToClipboard(context, trimmed)
    Toast.makeText(context, R.string.reader_stylus_no_translator_copied, Toast.LENGTH_LONG).show()
}

@Suppress("DEPRECATION")
private fun queryIntentActivitiesCompat(pm: PackageManager, intent: Intent) =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
    } else {
        pm.queryIntentActivities(intent, 0)
    }
