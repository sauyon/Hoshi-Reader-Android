package moe.antimony.hoshi.features.reader

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

internal data class StylusPoint(
    val x: Float,
    val y: Float,
)

internal data class StylusBounds(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f
    val diagonal: Float get() = hypot(width, height)
}

internal sealed interface StylusGesture {
    data class Tap(val x: Float, val y: Float) : StylusGesture

    data class Circle(
        val points: List<StylusPoint>,
        val bounds: StylusBounds,
    ) : StylusGesture

    data class Line(
        val points: List<StylusPoint>,
        val start: StylusPoint,
        val end: StylusPoint,
        val bounds: StylusBounds,
        val isVerticalWriting: Boolean,
    ) : StylusGesture

    data class Erase(
        val points: List<StylusPoint>,
        val bounds: StylusBounds,
    ) : StylusGesture
}

/**
 * Classifies stylus strokes (in CSS px) into Tap, Circle/Lasso, Line (highlight),
 * or Erase (hardware eraser, barrel button, or back-and-forth scribble) for both
 * vertical (縦書き) and horizontal (横書き) EPUB layouts.
 */
internal object ReaderStylusGestureClassifier {
    private const val TAP_MAX_RADIUS_PX = 14f
    private const val TAP_MAX_PATH_PX = 22f
    private const val SIMPLIFY_MIN_STEP_PX = 4f
    private const val TURN_SEGMENT_MIN_PX = 10f

    fun classify(
        rawPoints: List<StylusPoint>,
        isVerticalWriting: Boolean,
        isEraser: Boolean = false,
        isEraseModifier: Boolean = false,
    ): StylusGesture? {
        if (rawPoints.isEmpty()) return null
        val first = rawPoints.first()
        val last = rawPoints.last()
        val bounds = computeBounds(rawPoints)

        if (isEraser || isEraseModifier) {
            return StylusGesture.Erase(points = simplify(rawPoints, SIMPLIFY_MIN_STEP_PX), bounds = bounds)
        }

        val pathLength = computePathLength(rawPoints)
        val maxDistFromStart = rawPoints.maxOf { hypot(it.x - first.x, it.y - first.y) }
        if (maxDistFromStart < TAP_MAX_RADIUS_PX && pathLength < TAP_MAX_PATH_PX) {
            return StylusGesture.Tap(x = first.x, y = first.y)
        }

        val simplified = simplify(rawPoints, SIMPLIFY_MIN_STEP_PX)
        val diagonal = bounds.diagonal
        if (diagonal < 1f) {
            return StylusGesture.Tap(x = first.x, y = first.y)
        }

        val centroidSweep = computeNetCentroidSweep(simplified, bounds.centerX, bounds.centerY)
        val absSweep = abs(centroidSweep)
        val endpointDist = hypot(last.x - first.x, last.y - first.y)

        if (isScribbleErase(simplified, pathLength, diagonal, absSweep)) {
            return StylusGesture.Erase(points = simplified, bounds = bounds)
        }

        if (isCircleOrLasso(bounds, pathLength, diagonal, endpointDist, absSweep)) {
            return StylusGesture.Circle(points = simplified, bounds = bounds)
        }

        return StylusGesture.Line(
            points = simplified,
            start = first,
            end = last,
            bounds = bounds,
            isVerticalWriting = isVerticalWriting,
        )
    }

    private fun isScribbleErase(
        points: List<StylusPoint>,
        pathLength: Float,
        diagonal: Float,
        absCentroidSweep: Float,
    ): Boolean {
        if (points.size < 6 || diagonal < 18f) return false
        if (pathLength < diagonal * 1.9f) return false
        // A circle sweeps consistently around its center; a scribble oscillates back and forth.
        if (absCentroidSweep >= 3.2f) return false

        val coarse = simplify(points, TURN_SEGMENT_MIN_PX)
        if (coarse.size < 4) return false

        var sharpReversals = 0
        for (i in 1 until coarse.lastIndex) {
            val v1x = coarse[i].x - coarse[i - 1].x
            val v1y = coarse[i].y - coarse[i - 1].y
            val v2x = coarse[i + 1].x - coarse[i].x
            val v2y = coarse[i + 1].y - coarse[i].y
            val len1 = hypot(v1x, v1y)
            val len2 = hypot(v2x, v2y)
            if (len1 < TURN_SEGMENT_MIN_PX || len2 < TURN_SEGMENT_MIN_PX) continue
            val cosTheta = (v1x * v2x + v1y * v2y) / (len1 * len2)
            // >= ~110 degree reversal
            if (cosTheta <= -0.34f) {
                sharpReversals++
            }
        }
        return sharpReversals >= 2
    }

    private fun isCircleOrLasso(
        bounds: StylusBounds,
        pathLength: Float,
        diagonal: Float,
        endpointDist: Float,
        absCentroidSweep: Float,
    ): Boolean {
        if (bounds.width < 14f || bounds.height < 14f) return false
        if (pathLength < diagonal * 1.65f) return false
        // Require substantial angular sweep (~205 deg) around centroid so lines/arcs don't trigger.
        if (absCentroidSweep < 3.55f) return false
        // Closed or mostly-closed loop, OR full/overshot loop (>= ~300 deg).
        val closedEnough = endpointDist <= max(diagonal * 0.65f, 36f)
        val fullSweep = absCentroidSweep >= 5.2f
        return closedEnough || fullSweep
    }

    internal fun simplify(points: List<StylusPoint>, minStepPx: Float): List<StylusPoint> {
        if (points.size <= 2) return points
        val out = ArrayList<StylusPoint>(points.size)
        var anchor = points.first()
        out.add(anchor)
        for (i in 1 until points.lastIndex) {
            val candidate = points[i]
            if (hypot(candidate.x - anchor.x, candidate.y - anchor.y) >= minStepPx) {
                out.add(candidate)
                anchor = candidate
            }
        }
        val tail = points.last()
        if (out.last() != tail) {
            out.add(tail)
        }
        return out
    }

    private fun computeBounds(points: List<StylusPoint>): StylusBounds {
        var left = Float.POSITIVE_INFINITY
        var top = Float.POSITIVE_INFINITY
        var right = Float.NEGATIVE_INFINITY
        var bottom = Float.NEGATIVE_INFINITY
        for (p in points) {
            left = min(left, p.x)
            top = min(top, p.y)
            right = max(right, p.x)
            bottom = max(bottom, p.y)
        }
        return StylusBounds(left, top, right, bottom)
    }

    private fun computePathLength(points: List<StylusPoint>): Float {
        var total = 0f
        for (i in 1 until points.size) {
            total += hypot(points[i].x - points[i - 1].x, points[i].y - points[i - 1].y)
        }
        return total
    }

    private fun computeNetCentroidSweep(points: List<StylusPoint>, cx: Float, cy: Float): Float {
        if (points.size < 3) return 0f
        var prevAngle: Double? = null
        var sweep = 0.0
        for (p in points) {
            val dx = (p.x - cx).toDouble()
            val dy = (p.y - cy).toDouble()
            if (hypot(dx, dy) < 2.0) continue
            val angle = atan2(dy, dx)
            if (prevAngle != null) {
                var delta = angle - prevAngle
                while (delta > PI) delta -= 2.0 * PI
                while (delta < -PI) delta += 2.0 * PI
                sweep += delta
            }
            prevAngle = angle
        }
        return sweep.toFloat()
    }
}
