package moe.antimony.hoshi.features.reader

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONObject

/**
 * Lightweight native monochrome ink overlay rendered directly above the reader WebView
 * while the stylus is touching the screen. Zero Compose recomposition, zero DOM churn,
 * instant clear on pen-up for clean e-ink updates.
 */
internal class ReaderStylusInkOverlayView(context: Context) : View(context) {
    private val strokePath = Path()
    private var hasStroke = false
    private var eraseMode = false

    private val density = resources.displayMetrics.density.coerceAtLeast(1f)
    private val inkPaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 2.2f * density
        color = Color.BLACK
        isAntiAlias = false
    }
    private val erasePaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 2.2f * density
        color = Color.BLACK
        isAntiAlias = false
        pathEffect = DashPathEffect(floatArrayOf(6f * density, 5f * density), 0f)
    }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = GONE
    }

    fun updateStyle(darkTheme: Boolean, eInkMode: Boolean) {
        val color = if (darkTheme) Color.WHITE else Color.BLACK
        inkPaint.color = color
        erasePaint.color = color
        inkPaint.isAntiAlias = !eInkMode
        erasePaint.isAntiAlias = !eInkMode
    }

    fun beginStroke(x: Float, y: Float, isErase: Boolean) {
        eraseMode = isErase
        strokePath.reset()
        strokePath.moveTo(x, y)
        hasStroke = true
        if (visibility != VISIBLE) {
            visibility = VISIBLE
            bringToFront()
        }
        invalidate()
    }

    fun addPoint(x: Float, y: Float) {
        if (!hasStroke) return
        strokePath.lineTo(x, y)
        invalidate()
    }

    fun clearStroke() {
        if (!hasStroke && visibility == GONE) return
        hasStroke = false
        strokePath.reset()
        visibility = GONE
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (!hasStroke) return
        canvas.drawPath(strokePath, if (eraseMode) erasePaint else inkPaint)
    }
}

/**
 * Intercepts Wacom/EMR stylus input (`TOOL_TYPE_STYLUS` / `TOOL_TYPE_ERASER`) while
 * letting finger touch (`TOOL_TYPE_FINGER`) pass directly through to Hoshi's existing
 * page-turn and scroll listeners untouched.
 */
internal class ReaderStylusTouchListener(
    private val delegate: View.OnTouchListener,
    private val inkOverlay: ReaderStylusInkOverlayView,
    private val enabled: () -> Boolean,
    private val isVerticalWriting: () -> Boolean,
    private val shouldIgnoreStylusGesture: (MotionEvent) -> Boolean,
    private val onStylusGesture: (StylusGesture) -> Unit,
) : View.OnTouchListener {
    private var trackingStylus = false
    private var isEraser = false
    private var hasEraseModifier = false
    private val cssPoints = ArrayList<StylusPoint>(64)

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouch(view: View, event: MotionEvent): Boolean {
        if (!enabled()) {
            cancelStylusTracking()
            return delegate.onTouch(view, event)
        }
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            cancelStylusTracking()
            if (!isStylusEvent(event) || shouldIgnoreStylusGesture(event)) {
                return delegate.onTouch(view, event)
            }
            val density = view.resources.displayMetrics.density.coerceAtLeast(1f)
            trackingStylus = true
            isEraser = event.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER
            hasEraseModifier = hasStylusEraseButton(event)
            cssPoints.clear()
            cssPoints.add(StylusPoint(event.x / density, event.y / density))
            inkOverlay.beginStroke(event.x, event.y, isEraser || hasEraseModifier)
            return true
        }
        if (!trackingStylus) {
            return delegate.onTouch(view, event)
        }

        val density = view.resources.displayMetrics.density.coerceAtLeast(1f)
        when (action) {
            MotionEvent.ACTION_MOVE -> {
                if (hasStylusEraseButton(event)) hasEraseModifier = true
                for (h in 0 until event.historySize) {
                    val hx = event.getHistoricalX(h)
                    val hy = event.getHistoricalY(h)
                    cssPoints.add(StylusPoint(hx / density, hy / density))
                    inkOverlay.addPoint(hx, hy)
                }
                cssPoints.add(StylusPoint(event.x / density, event.y / density))
                inkOverlay.addPoint(event.x, event.y)
                return true
            }
            MotionEvent.ACTION_UP -> {
                cssPoints.add(StylusPoint(event.x / density, event.y / density))
                val capturedPoints = cssPoints.toList()
                val capturedEraser = isEraser
                val capturedModifier = hasEraseModifier
                cancelStylusTracking()
                val gesture = ReaderStylusGestureClassifier.classify(
                    rawPoints = capturedPoints,
                    isVerticalWriting = isVerticalWriting(),
                    isEraser = capturedEraser,
                    isEraseModifier = capturedModifier,
                )
                Log.i(
                    TAG,
                    "Classified gesture=${gesture?.javaClass?.simpleName} points=${capturedPoints.size} " +
                        "vertical=${isVerticalWriting()} eraser=$capturedEraser mod=$capturedModifier",
                )
                if (gesture != null) {
                    onStylusGesture(gesture)
                }
                return true
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                cancelStylusTracking()
                return true
            }
            else -> return true
        }
    }

    private fun cancelStylusTracking() {
        trackingStylus = false
        isEraser = false
        hasEraseModifier = false
        cssPoints.clear()
        inkOverlay.clearStroke()
    }

    companion object {
        private const val TAG = "HoshiStylus"

        fun isStylusEvent(event: MotionEvent): Boolean {
            if (event.pointerCount <= 0) return false
            val tool = event.getToolType(0)
            if (tool == MotionEvent.TOOL_TYPE_STYLUS || tool == MotionEvent.TOOL_TYPE_ERASER) {
                return true
            }
            return tool == MotionEvent.TOOL_TYPE_UNKNOWN && event.isFromSource(InputDevice.SOURCE_STYLUS)
        }

        private fun hasStylusEraseButton(event: MotionEvent): Boolean {
            val mask = MotionEvent.BUTTON_STYLUS_PRIMARY or MotionEvent.BUTTON_STYLUS_SECONDARY
            return (event.buttonState and mask) != 0
        }
    }
}

internal object ReaderStylusCommand {
    fun pointsJson(points: List<StylusPoint>): String {
        val array = JSONArray()
        for (p in points) {
            array.put(JSONObject().put("x", p.x.toDouble()).put("y", p.y.toDouble()))
        }
        return array.toString()
    }

    fun extractCircledSelection(points: List<StylusPoint>, maxLength: Int): String =
        "window.hoshiStylus?.extractCircledSelection(${pointsJson(points)}, $maxLength) ?? null"

    fun highlightStroke(points: List<StylusPoint>, color: String, id: String): String =
        "window.hoshiStylus?.highlightStroke(${pointsJson(points)}, '$color', '$id') ?? null"

    fun highlightLastCircled(color: String, id: String): String =
        "window.hoshiStylus?.highlightLastCircled('$color', '$id') ?? null"

    fun recolorHighlight(id: String, color: String): String =
        "window.hoshiHighlights?.updateHighlight('$id', '$color') ?? null"

    fun eraseHighlightAtStroke(points: List<StylusPoint>): String =
        "window.hoshiStylus?.eraseHighlightAtStroke(${pointsJson(points)}) ?? null"
}

@Serializable
internal data class StylusCircledResult(
    val text: String,
    val sentence: String = "",
    val context: String = "",
    val count: Int = 0,
) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun fromWebViewResult(result: String?): StylusCircledResult? =
            runCatching {
                json.decodeFromString<StylusCircledResult>(result ?: return null)
            }.getOrNull()?.takeIf { it.text.isNotBlank() }
    }
}

@Serializable
internal data class StylusEraseResult(
    val removedIds: List<String> = emptyList(),
) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun fromWebViewResult(result: String?): StylusEraseResult? =
            runCatching {
                json.decodeFromString<StylusEraseResult>(result ?: return null)
            }.getOrNull()
    }
}
