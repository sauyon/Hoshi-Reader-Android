package moe.antimony.hoshi.features.reader

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderStylusGestureClassifierTest {

    @Test
    fun emptyStrokeReturnsNull() {
        assertNull(ReaderStylusGestureClassifier.classify(emptyList(), isVerticalWriting = true))
    }

    @Test
    fun singlePointAndSmallJitterClassifyAsTap() {
        val single = ReaderStylusGestureClassifier.classify(
            listOf(StylusPoint(200f, 300f)),
            isVerticalWriting = true,
        )
        assertTrue(single is StylusGesture.Tap)
        assertEquals(200f, (single as StylusGesture.Tap).x, 0.01f)
        assertEquals(300f, single.y, 0.01f)

        val jittered = ReaderStylusGestureClassifier.classify(
            listOf(
                StylusPoint(200f, 300f),
                StylusPoint(203f, 302f),
                StylusPoint(205f, 298f),
                StylusPoint(202f, 304f),
            ),
            isVerticalWriting = false,
        )
        assertTrue(jittered is StylusGesture.Tap)
    }

    @Test
    fun verticalStraightLineTopToBottomAndBottomToTopClassifyAsLine() {
        val down = (0..20).map { i -> StylusPoint(400f + (i % 2), 100f + i * 10f) }
        val gDown = ReaderStylusGestureClassifier.classify(down, isVerticalWriting = true)
        assertTrue("Expected Line, got $gDown", gDown is StylusGesture.Line)
        assertTrue((gDown as StylusGesture.Line).isVerticalWriting)

        val up = down.reversed()
        val gUp = ReaderStylusGestureClassifier.classify(up, isVerticalWriting = true)
        assertTrue("Expected Line, got $gUp", gUp is StylusGesture.Line)
    }

    @Test
    fun horizontalStraightLineAndDiagonalMultiLineClassifyAsLine() {
        val horiz = (0..20).map { i -> StylusPoint(80f + i * 12f, 250f + (i % 3)) }
        val gHoriz = ReaderStylusGestureClassifier.classify(horiz, isVerticalWriting = false)
        assertTrue("Expected Line, got $gHoriz", gHoriz is StylusGesture.Line)

        val diagonal = (0..25).map { i -> StylusPoint(100f + i * 10f, 200f + i * 4f) }
        val gDiag = ReaderStylusGestureClassifier.classify(diagonal, isVerticalWriting = false)
        assertTrue("Expected Line, got $gDiag", gDiag is StylusGesture.Line)
    }

    @Test
    fun closedCircleClockwiseAndCounterClockwiseClassifyAsCircle() {
        val cw = ellipsePoints(cx = 300f, cy = 400f, rx = 45f, ry = 45f, startRad = 0.0, sweepRad = 2.0 * PI)
        val gCw = ReaderStylusGestureClassifier.classify(cw, isVerticalWriting = true)
        assertTrue("Expected Circle, got $gCw", gCw is StylusGesture.Circle)

        val ccw = ellipsePoints(cx = 300f, cy = 400f, rx = 45f, ry = 45f, startRad = 0.0, sweepRad = -2.0 * PI)
        val gCcw = ReaderStylusGestureClassifier.classify(ccw, isVerticalWriting = false)
        assertTrue("Expected Circle, got $gCcw", gCcw is StylusGesture.Circle)
    }

    @Test
    fun elongatedVerticalAndHorizontalOvalsClassifyAsCircle() {
        // Tall narrow lasso around a vertical Japanese compound word in 縦書き.
        val verticalOval = ellipsePoints(cx = 500f, cy = 350f, rx = 20f, ry = 90f, startRad = 0.0, sweepRad = 2.0 * PI)
        val gVert = ReaderStylusGestureClassifier.classify(verticalOval, isVerticalWriting = true)
        assertTrue("Expected Circle for vertical oval, got $gVert", gVert is StylusGesture.Circle)

        // Wide flat lasso around a horizontal phrase in 横書き.
        val horizontalOval = ellipsePoints(cx = 300f, cy = 350f, rx = 95f, ry = 22f, startRad = 0.0, sweepRad = 2.0 * PI)
        val gHoriz = ReaderStylusGestureClassifier.classify(horizontalOval, isVerticalWriting = false)
        assertTrue("Expected Circle for horizontal oval, got $gHoriz", gHoriz is StylusGesture.Circle)
    }

    @Test
    fun slightlyOpenAndOvershotHandDrawnCirclesClassifyAsCircle() {
        // 270 degree loop (user lifts pen slightly early)
        val openLoop = ellipsePoints(cx = 200f, cy = 200f, rx = 35f, ry = 35f, startRad = 0.0, sweepRad = 1.55 * PI)
        val gOpen = ReaderStylusGestureClassifier.classify(openLoop, isVerticalWriting = true)
        assertTrue("Expected Circle for 279-deg loop, got $gOpen", gOpen is StylusGesture.Circle)

        // 400 degree overshot loop
        val overshot = ellipsePoints(cx = 200f, cy = 200f, rx = 35f, ry = 35f, startRad = 0.0, sweepRad = 2.25 * PI)
        val gOvershot = ReaderStylusGestureClassifier.classify(overshot, isVerticalWriting = true)
        assertTrue("Expected Circle for overshot loop, got $gOvershot", gOvershot is StylusGesture.Circle)
    }

    @Test
    fun smallSingleKanjiCircleClassifiesAsCircle() {
        val small = ellipsePoints(cx = 150f, cy = 150f, rx = 14f, ry = 14f, startRad = 0.0, sweepRad = 2.0 * PI, steps = 24)
        val gesture = ReaderStylusGestureClassifier.classify(small, isVerticalWriting = true)
        assertTrue("Expected Circle for single-kanji circle, got $gesture", gesture is StylusGesture.Circle)
    }

    @Test
    fun hardwareEraserAndBarrelButtonClassifyAsErase() {
        val line = (0..10).map { i -> StylusPoint(100f + i * 10f, 100f) }
        assertTrue(
            ReaderStylusGestureClassifier.classify(line, isVerticalWriting = false, isEraser = true) is StylusGesture.Erase,
        )
        assertTrue(
            ReaderStylusGestureClassifier.classify(line, isVerticalWriting = true, isEraseModifier = true) is StylusGesture.Erase,
        )
        // Even a tap with eraser end erases highlight under tip
        assertTrue(
            ReaderStylusGestureClassifier.classify(
                listOf(StylusPoint(120f, 120f)),
                isVerticalWriting = true,
                isEraser = true,
            ) is StylusGesture.Erase,
        )
    }

    @Test
    fun backAndForthScribbleClassifiesAsEraseInBothOrientations() {
        // Horizontal zigzag scribble
        val horizScribble = listOf(
            StylusPoint(100f, 200f),
            StylusPoint(150f, 202f),
            StylusPoint(180f, 204f),
            StylusPoint(140f, 210f),
            StylusPoint(100f, 214f),
            StylusPoint(145f, 220f),
            StylusPoint(185f, 224f),
            StylusPoint(130f, 230f),
            StylusPoint(95f, 234f),
        )
        val gHoriz = ReaderStylusGestureClassifier.classify(horizScribble, isVerticalWriting = false)
        assertTrue("Expected Erase for horizontal scribble, got $gHoriz", gHoriz is StylusGesture.Erase)

        // Vertical zigzag scribble (tategaki)
        val vertScribble = listOf(
            StylusPoint(300f, 100f),
            StylusPoint(302f, 150f),
            StylusPoint(304f, 185f),
            StylusPoint(310f, 140f),
            StylusPoint(314f, 100f),
            StylusPoint(320f, 150f),
            StylusPoint(324f, 185f),
            StylusPoint(330f, 130f),
            StylusPoint(334f, 95f),
        )
        val gVert = ReaderStylusGestureClassifier.classify(vertScribble, isVerticalWriting = true)
        assertTrue("Expected Erase for vertical scribble, got $gVert", gVert is StylusGesture.Erase)

        // Tight vertical back-and-forth scribble directly along a single tategaki column
        val tightVertScribble = listOf(
            StylusPoint(408f, 150f),
            StylusPoint(408f, 230f),
            StylusPoint(408f, 280f),
            StylusPoint(411f, 210f),
            StylusPoint(411f, 155f),
            StylusPoint(406f, 225f),
            StylusPoint(406f, 280f),
            StylusPoint(410f, 205f),
            StylusPoint(410f, 155f),
        )
        val gTight = ReaderStylusGestureClassifier.classify(tightVertScribble, isVerticalWriting = true)
        assertTrue("Expected Erase for tight vertical scribble, got $gTight", gTight is StylusGesture.Erase)

        // Classic diagonal zigzag scribble across a vertical highlight
        val zigzag = listOf(
            StylusPoint(390f, 150f),
            StylusPoint(430f, 170f),
            StylusPoint(390f, 190f),
            StylusPoint(430f, 210f),
            StylusPoint(390f, 230f),
            StylusPoint(430f, 250f),
            StylusPoint(390f, 270f),
        )
        val gZigzag = ReaderStylusGestureClassifier.classify(zigzag, isVerticalWriting = true)
        assertTrue("Expected Erase for diagonal zigzag scribble, got $gZigzag", gZigzag is StylusGesture.Erase)
    }

    @Test
    fun stylusResultParsersDecodeCleanly() {
        val circled = StylusCircledResult.fromWebViewResult("""{"text":"図書館","sentence":"図書館に行く。","count":3}""")
        assertEquals("図書館", circled?.text)
        assertEquals("図書館に行く。", circled?.sentence)
        assertNull(StylusCircledResult.fromWebViewResult("null"))
        assertNull(StylusCircledResult.fromWebViewResult("""{"text":"   "}"""))

        val erased = StylusEraseResult.fromWebViewResult("""{"removedIds":["h1","h2"]}""")
        assertEquals(listOf("h1", "h2"), erased?.removedIds)
    }

    private fun ellipsePoints(
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        startRad: Double,
        sweepRad: Double,
        steps: Int = 36,
    ): List<StylusPoint> = (0..steps).map { i ->
        val angle = startRad + sweepRad * (i.toDouble() / steps.toDouble())
        StylusPoint(
            x = cx + (rx * cos(angle)).toFloat(),
            y = cy + (ry * sin(angle)).toFloat(),
        )
    }
}
