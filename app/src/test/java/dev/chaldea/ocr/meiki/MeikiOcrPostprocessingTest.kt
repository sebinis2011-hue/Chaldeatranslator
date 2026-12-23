package dev.chaldea.ocr.meiki

import dev.chaldea.ocr.meiki.MeikiOcrPostprocessing.CharacterCandidate
import dev.chaldea.ocr.meiki.MeikiOcrPostprocessing.CropMetadata
import dev.chaldea.ocr.meiki.MeikiOcrPostprocessing.DetectedBox
import dev.chaldea.ocr.meiki.MeikiOcrPostprocessing.VerticalSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MeikiOcrPostprocessingTest {

    private val crop = MeikiOcrPostprocessing

    @Test
    fun detectionKeepsConfidentBoxesSortedAndClamped() {
        // Query 0: confident, partially outside vertically. Query 1: below threshold.
        val boxes = floatArrayOf(
            10f, -5f, 50f, 60f,
            0f, 0f, 0f, 0f,
        )
        val scores = floatArrayOf(0.9f, 0.2f)

        val detected = crop.postprocessDetection(boxes, scores, 2, 100, 80, 0.5f)

        assertEquals(1, detected.size)
        assertEquals(DetectedBox(left = 10, top = 0, right = 50, bottom = 60), detected.single())
    }

    @Test
    fun detectionOrdersBoxesTopToBottom() {
        val boxes = floatArrayOf(
            10f, 50f, 40f, 60f,
            10f, 10f, 40f, 20f,
        )
        val scores = floatArrayOf(0.9f, 0.9f)

        val detected = crop.postprocessDetection(boxes, scores, 2, 100, 80, 0.5f)

        assertEquals(listOf(10, 50), detected.map { it.top })
    }

    @Test
    fun horizontalMappingUsesEffectiveWidthAndOriginalCrop() {
        val metadata = CropMetadata(
            left = 100, top = 200, right = 180, bottom = 240,
            effectiveWidth = 800, effectiveHeight = 32,
        )
        val labels = intArrayOf('あ'.code)
        val boxes = floatArrayOf(100f, 4f, 200f, 28f)
        val scores = floatArrayOf(0.9f)

        val mapped = crop.mapHorizontalCandidates(labels, boxes, scores, 1, metadata, 0.1f)

        val candidate = mapped.single()
        assertEquals('あ', candidate.char)
        assertEquals(110, candidate.left)
        assertEquals(120, candidate.right)
        assertEquals(205, candidate.top)
        assertEquals(235, candidate.bottom)
        assertEquals(110, candidate.intervalStart)
        assertEquals(120, candidate.intervalEnd)
        assertEquals(0.9f, candidate.confidence, 1e-6f)
    }

    @Test
    fun horizontalMappingSkipsCharactersPastEffectiveWidth() {
        val metadata = CropMetadata(
            left = 0, top = 0, right = 200, bottom = 40,
            effectiveWidth = 800, effectiveHeight = 32,
        )
        val labels = intArrayOf('漢'.code)
        val boxes = floatArrayOf(850f, 0f, 900f, 32f)
        val scores = floatArrayOf(0.9f)

        assertTrue(crop.mapHorizontalCandidates(labels, boxes, scores, 1, metadata, 0.1f).isEmpty())
    }

    @Test
    fun verticalMappingUsesEffectiveHeightForIntervals() {
        val metadata = CropMetadata(
            left = 300, top = 100, right = 340, bottom = 500,
            effectiveWidth = 32, effectiveHeight = 400,
        )
        val labels = intArrayOf('あ'.code)
        val boxes = floatArrayOf(0f, 50f, 32f, 90f)
        val scores = floatArrayOf(0.8f)

        val mapped = crop.mapVerticalCandidates(labels, boxes, scores, 1, metadata, 0.1f)

        val candidate = mapped.single()
        assertEquals(300, candidate.left)
        assertEquals(340, candidate.right)
        assertEquals(150, candidate.top)
        assertEquals(190, candidate.bottom)
        assertEquals(150, candidate.intervalStart)
        assertEquals(190, candidate.intervalEnd)
    }

    @Test
    fun verticalMappingDropsZeroHeightCharacters() {
        val metadata = CropMetadata(
            left = 0, top = 0, right = 32, bottom = 480,
            effectiveWidth = 32, effectiveHeight = 480,
        )
        val labels = intArrayOf('漢'.code)
        // ry1 == ry2 maps to a zero-height box, which the reference drops.
        val boxes = floatArrayOf(0f, 100f, 32f, 100f)
        val scores = floatArrayOf(0.9f)

        assertTrue(crop.mapVerticalCandidates(labels, boxes, scores, 1, metadata, 0.1f).isEmpty())
    }

    @Test
    fun nmsSuppressesLowerConfidenceOverlappingCharacter() {
        val low = candidate('A', confidence = 0.5f, start = 0, end = 100)
        val high = candidate('B', confidence = 0.9f, start = 50, end = 150)

        val line = crop.finalizeLine(listOf(low, high), crop.X_OVERLAP_THRESHOLD)

        assertEquals("B", line.text)
        assertEquals(listOf('B'), line.chars.map { it.char })
    }

    @Test
    fun nmsKeepsCharactersBelowOverlapThreshold() {
        val first = candidate('A', confidence = 0.7f, start = 0, end = 100)
        val second = candidate('B', confidence = 0.6f, start = 80, end = 180)

        val line = crop.finalizeLine(listOf(first, second), crop.X_OVERLAP_THRESHOLD)

        assertEquals("AB", line.text)
    }

    @Test
    fun finalizeLineFixesReversedKanjiPairs() {
        val first = candidate('儡', confidence = 0.9f, start = 0, end = 50)
        val second = candidate('傀', confidence = 0.9f, start = 50, end = 100)

        val line = crop.finalizeLine(listOf(first, second), crop.X_OVERLAP_THRESHOLD)

        assertEquals("傀儡", line.text)
        assertEquals(listOf('傀', '儡'), line.chars.map { it.char })
    }

    @Test
    fun punctuationConfidenceFactorDownweightsPunctuationOnly() {
        val punctuation = candidate('。', confidence = 0.9f, start = 0, end = 50)
        val letter = candidate('あ', confidence = 0.9f, start = 60, end = 110)

        val line = crop.finalizeLine(listOf(punctuation, letter), crop.X_OVERLAP_THRESHOLD, punctuationConfidenceFactor = 0.5f)

        val byChar = line.chars.associateBy { it.char }
        assertEquals(0.45f, byChar.getValue('。').confidence, 1e-6f)
        assertEquals(0.9f, byChar.getValue('あ').confidence, 1e-6f)
    }

    @Test
    fun verticalSegmentPlanningKeepsShortBoxesIntact() {
        val segments = crop.planVerticalSegments(boxTop = 0, boxBottom = 200, boxWidth = 100)

        assertEquals(1, segments.size)
        assertEquals(VerticalSegment(top = 0, bottom = 200, contentHeight = 64), segments.single())
    }

    @Test
    fun verticalSegmentPlanningSplitsTabsTallerThanModelLimit() {
        val segments = crop.planVerticalSegments(boxTop = 0, boxBottom = 200, boxWidth = 8)

        assertEquals(listOf(0, 89, 95), segments.map { it.top })
        assertEquals(listOf(105, 194, 200), segments.map { it.bottom })
        assertEquals(listOf(420, 420, 420), segments.map { it.contentHeight })
    }

    private fun candidate(char: Char, confidence: Float, start: Int, end: Int) =
        CharacterCandidate(
            char = char,
            left = start,
            top = 0,
            right = end,
            bottom = 10,
            confidence = confidence,
            intervalStart = start,
            intervalEnd = end,
        )
}
