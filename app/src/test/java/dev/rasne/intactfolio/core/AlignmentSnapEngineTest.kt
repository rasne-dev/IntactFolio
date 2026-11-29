package dev.rasne.intactfolio.core

import dev.rasne.intactfolio.model.GuideKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlignmentSnapEngineTest {

    private val labels = AlignmentLabels(
        pageCenter = "Sayfa Ortası",
        horizontalCenter = "Yatay Orta",
        marginLeft = "Sol Marj",
        marginRight = "Sağ Marj",
        alignLeft = "Sola Hizalı",
        alignCenter = "Metinle Ortalı",
        alignRight = "Sağa Hizalı",
        alignTop = "Üste Hizalı",
        alignMiddle = "Dikey Ortalı",
        alignBottom = "Alta Hizalı",
        equalSpacing = "Eşit Boşluk"
    )

    @Test
    fun snap_snapsToPageCenterXAndY() {
        val result = AlignmentSnapEngine.snap(
            candidateLeft = 0.41f,
            candidateTop = 0.44f,
            blockWidth = 0.20f,
            blockHeight = 0.10f,
            otherRects = emptyList(),
            snapThresholdX = 0.03f,
            snapThresholdY = 0.03f,
            labels = labels
        )

        assertEquals(0.40f, result.left, 0.001f)
        assertEquals(0.45f, result.top, 0.001f)
        assertTrue(result.guides.any { it.isVertical && it.label == "Sayfa Ortası" && it.kind == GuideKind.CENTER })
        assertTrue(result.guides.any { !it.isVertical && it.label == "Yatay Orta" && it.kind == GuideKind.CENTER })
    }

    @Test
    fun snap_snapsToLeftAndRightMargins() {
        val leftSnap = AlignmentSnapEngine.snap(
            candidateLeft = 0.092f,
            candidateTop = 0.20f,
            blockWidth = 0.20f,
            blockHeight = 0.05f,
            otherRects = emptyList(),
            snapThresholdX = 0.025f,
            snapThresholdY = 0.025f,
            labels = labels
        )
        assertEquals(0.08f, leftSnap.left, 0.001f)
        assertTrue(leftSnap.guides.any { it.isVertical && it.kind == GuideKind.MARGIN && it.label == "Sol Marj" })

        val rightSnap = AlignmentSnapEngine.snap(
            candidateLeft = 0.708f,
            candidateTop = 0.20f,
            blockWidth = 0.20f,
            blockHeight = 0.05f,
            otherRects = emptyList(),
            snapThresholdX = 0.025f,
            snapThresholdY = 0.025f,
            labels = labels
        )
        assertEquals(0.72f, rightSnap.left, 0.001f)
        assertTrue(rightSnap.guides.any { it.isVertical && it.kind == GuideKind.MARGIN && it.label == "Sağ Marj" })
    }

    @Test
    fun snap_snapsToOtherBlockRightTopMiddleAndBottom() {
        val other = NormRect(left = 0.20f, top = 0.25f, right = 0.65f, bottom = 0.35f)

        val rightTopSnap = AlignmentSnapEngine.snap(
            candidateLeft = 0.44f,
            candidateTop = 0.256f,
            blockWidth = 0.20f,
            blockHeight = 0.05f,
            otherRects = listOf(other),
            snapThresholdX = 0.025f,
            snapThresholdY = 0.025f,
            labels = labels
        )
        assertEquals(0.45f, rightTopSnap.left, 0.001f)
        assertEquals(0.25f, rightTopSnap.top, 0.001f)
        assertTrue(rightTopSnap.guides.any { it.isVertical && it.label == "Sağa Hizalı" })
        assertTrue(rightTopSnap.guides.any { !it.isVertical && it.label == "Üste Hizalı" })

        val middleBottomSnap = AlignmentSnapEngine.snap(
            candidateLeft = 0.10f,
            candidateTop = 0.295f,
            blockWidth = 0.15f,
            blockHeight = 0.05f,
            otherRects = listOf(other),
            snapThresholdX = 0.01f,
            snapThresholdY = 0.02f,
            labels = labels
        )
        assertEquals(0.30f, middleBottomSnap.top, 0.001f)
        assertTrue(middleBottomSnap.guides.any { !it.isVertical && it.label == "Alta Hizalı" })
    }

    @Test
    fun snap_detectsEqualVerticalAndHorizontalSpacingBetweenBlocks() {
        val topBlock = NormRect(left = 0.20f, top = 0.10f, right = 0.60f, bottom = 0.18f)
        val bottomBlock = NormRect(left = 0.20f, top = 0.42f, right = 0.60f, bottom = 0.50f)

        // Available vertical gap = 0.42 - 0.18 = 0.24, block height = 0.08 -> ideal top = 0.18 + 0.08 = 0.26
        val verticalBetween = AlignmentSnapEngine.snap(
            candidateLeft = 0.25f,
            candidateTop = 0.268f,
            blockWidth = 0.30f,
            blockHeight = 0.08f,
            otherRects = listOf(topBlock, bottomBlock),
            snapThresholdX = 0.015f,
            snapThresholdY = 0.02f,
            labels = labels
        )
        assertEquals(0.26f, verticalBetween.top, 0.001f)
        assertEquals(2, verticalBetween.spacingGuides.count { it.isVertical })
        assertTrue(verticalBetween.spacingGuides.any { it.isVertical && it.label == "Eşit Boşluk" })

        val leftBlock = NormRect(left = 0.10f, top = 0.60f, right = 0.22f, bottom = 0.66f)
        val rightBlock = NormRect(left = 0.58f, top = 0.60f, right = 0.70f, bottom = 0.66f)
        // Available horizontal gap = 0.58 - 0.22 = 0.36, block width = 0.12 -> ideal left = 0.22 + 0.12 = 0.34
        val horizontalBetween = AlignmentSnapEngine.snap(
            candidateLeft = 0.332f,
            candidateTop = 0.60f,
            blockWidth = 0.12f,
            blockHeight = 0.06f,
            otherRects = listOf(leftBlock, rightBlock),
            snapThresholdX = 0.02f,
            snapThresholdY = 0.015f,
            labels = labels
        )
        assertEquals(0.34f, horizontalBetween.left, 0.001f)
        assertEquals(2, horizontalBetween.spacingGuides.count { !it.isVertical })
        assertTrue(horizontalBetween.spacingGuides.any { !it.isVertical && it.label == "Eşit Boşluk" })
    }
}
