package dev.rasne.intactfolio.core

import dev.rasne.intactfolio.model.AlignmentGuide
import dev.rasne.intactfolio.model.GuideKind
import dev.rasne.intactfolio.model.SpacingGuide
import kotlin.math.abs

data class NormRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val centerX: Float get() = left + (width / 2f)
    val centerY: Float get() = top + (height / 2f)
}

data class AlignmentLabels(
    val pageCenter: String,
    val horizontalCenter: String,
    val marginLeft: String,
    val marginRight: String,
    val alignLeft: String,
    val alignCenter: String,
    val alignRight: String,
    val alignTop: String,
    val alignMiddle: String,
    val alignBottom: String,
    val equalSpacing: String
)

data class AlignmentSnapResult(
    val left: Float,
    val top: Float,
    val guides: List<AlignmentGuide>,
    val spacingGuides: List<SpacingGuide>
)

private data class AxisSnapCandidate(
    val distance: Float,
    val snappedPos: Float,
    val guide: AlignmentGuide? = null,
    val spacingPair: List<SpacingGuide> = emptyList()
)

/**
 * PDF blok sürükleme sırasında sayfa ortası, kenar boşlukları, diğer metin bloklarıyla
 * kenar/merkez hizalamaları ve bloklar arası eşit boşlukları hesaplayan saf Kotlin motoru.
 */
object AlignmentSnapEngine {

    private const val MIN_EQUAL_GAP = 0.005f

    fun snap(
        candidateLeft: Float,
        candidateTop: Float,
        blockWidth: Float,
        blockHeight: Float,
        otherRects: List<NormRect>,
        snapThresholdX: Float,
        snapThresholdY: Float,
        labels: AlignmentLabels
    ): AlignmentSnapResult {
        val maxLeft = (1f - blockWidth).coerceAtLeast(0f)
        val maxTop = (1f - blockHeight).coerceAtLeast(0f)
        val clampedLeft = candidateLeft.coerceIn(0f, maxLeft)
        val clampedTop = candidateTop.coerceIn(0f, maxTop)

        val xCandidates = collectXAxisCandidates(
            candidateLeft = clampedLeft,
            candidateTop = clampedTop,
            blockWidth = blockWidth,
            blockHeight = blockHeight,
            otherRects = otherRects,
            threshold = snapThresholdX,
            labels = labels
        )
        val bestX = xCandidates.minByOrNull { it.distance }
        val snappedLeft = (bestX?.snappedPos ?: clampedLeft).coerceIn(0f, maxLeft)

        val yCandidates = collectYAxisCandidates(
            snappedLeft = snappedLeft,
            candidateTop = clampedTop,
            blockWidth = blockWidth,
            blockHeight = blockHeight,
            otherRects = otherRects,
            threshold = snapThresholdY,
            labels = labels
        )
        val bestY = yCandidates.minByOrNull { it.distance }
        val snappedTop = (bestY?.snappedPos ?: clampedTop).coerceIn(0f, maxTop)

        val guides = mutableListOf<AlignmentGuide>()
        bestX?.guide?.let { guides.add(it) }
        bestY?.guide?.let { guides.add(it) }

        val spacingGuides = mutableListOf<SpacingGuide>()
        bestX?.spacingPair?.forEach { sg ->
            spacingGuides.add(sg.copy(axisPosition = (snappedTop + blockHeight / 2f).coerceIn(0f, 1f)))
        }
        bestY?.spacingPair?.forEach { sg ->
            spacingGuides.add(sg.copy(axisPosition = (snappedLeft + blockWidth / 2f).coerceIn(0f, 1f)))
        }

        return AlignmentSnapResult(
            left = snappedLeft,
            top = snappedTop,
            guides = guides,
            spacingGuides = spacingGuides
        )
    }

    private fun collectXAxisCandidates(
        candidateLeft: Float,
        candidateTop: Float,
        blockWidth: Float,
        blockHeight: Float,
        otherRects: List<NormRect>,
        threshold: Float,
        labels: AlignmentLabels
    ): List<AxisSnapCandidate> {
        val candidates = mutableListOf<AxisSnapCandidate>()
        val centerX = candidateLeft + (blockWidth / 2f)
        val rightEdge = candidateLeft + blockWidth

        val distPageCenter = abs(centerX - 0.5f)
        if (distPageCenter < threshold) {
            candidates.add(
                AxisSnapCandidate(
                    distance = distPageCenter,
                    snappedPos = 0.5f - (blockWidth / 2f),
                    guide = AlignmentGuide(
                        isVertical = true,
                        position = 0.5f,
                        label = labels.pageCenter,
                        kind = GuideKind.CENTER
                    )
                )
            )
        }

        val leftMargin = otherRects.minOfOrNull { it.left }?.takeIf { it in 0.03f..0.20f } ?: 0.08f
        val distLeftMargin = abs(candidateLeft - leftMargin)
        if (distLeftMargin < threshold) {
            candidates.add(
                AxisSnapCandidate(
                    distance = distLeftMargin,
                    snappedPos = leftMargin,
                    guide = AlignmentGuide(
                        isVertical = true,
                        position = leftMargin,
                        label = labels.marginLeft,
                        kind = GuideKind.MARGIN
                    )
                )
            )
        }

        val rightMargin = otherRects.maxOfOrNull { it.right }?.takeIf { it in 0.80f..0.97f } ?: 0.92f
        val distRightMargin = abs(rightEdge - rightMargin)
        if (distRightMargin < threshold) {
            candidates.add(
                AxisSnapCandidate(
                    distance = distRightMargin,
                    snappedPos = rightMargin - blockWidth,
                    guide = AlignmentGuide(
                        isVertical = true,
                        position = rightMargin,
                        label = labels.marginRight,
                        kind = GuideKind.MARGIN
                    )
                )
            )
        }

        for (other in otherRects) {
            val distLeft = abs(candidateLeft - other.left)
            if (distLeft < threshold) {
                candidates.add(
                    AxisSnapCandidate(
                        distance = distLeft,
                        snappedPos = other.left,
                        guide = AlignmentGuide(
                            isVertical = true,
                            position = other.left,
                            label = labels.alignLeft,
                            kind = GuideKind.EDGE
                        )
                    )
                )
            }

            val distCenter = abs(centerX - other.centerX)
            if (distCenter < threshold) {
                candidates.add(
                    AxisSnapCandidate(
                        distance = distCenter,
                        snappedPos = other.centerX - (blockWidth / 2f),
                        guide = AlignmentGuide(
                            isVertical = true,
                            position = other.centerX,
                            label = labels.alignCenter,
                            kind = GuideKind.CENTER
                        )
                    )
                )
            }

            val distRight = abs(rightEdge - other.right)
            if (distRight < threshold) {
                candidates.add(
                    AxisSnapCandidate(
                        distance = distRight,
                        snappedPos = other.right - blockWidth,
                        guide = AlignmentGuide(
                            isVertical = true,
                            position = other.right,
                            label = labels.alignRight,
                            kind = GuideKind.EDGE
                        )
                    )
                )
            }
        }

        val rowNeighbors = otherRects.filter { other ->
            other.bottom > candidateTop - 0.04f && other.top < candidateTop + blockHeight + 0.04f
        }
        val midY = candidateTop + blockHeight / 2f

        val leftOfBlock = rowNeighbors.filter { it.right <= candidateLeft + threshold }.sortedBy { it.left }
        val rightOfBlock = rowNeighbors.filter { it.left >= rightEdge - threshold }.sortedBy { it.left }

        val nearestLeft = leftOfBlock.maxByOrNull { it.right }
        val nearestRight = rightOfBlock.minByOrNull { it.left }
        if (nearestLeft != null && nearestRight != null) {
            val equalGap = (nearestRight.left - nearestLeft.right - blockWidth) / 2f
            if (equalGap > MIN_EQUAL_GAP) {
                val idealLeft = nearestLeft.right + equalGap
                val dist = abs(candidateLeft - idealLeft)
                if (dist < threshold) {
                    candidates.add(
                        AxisSnapCandidate(
                            distance = dist,
                            snappedPos = idealLeft,
                            spacingPair = listOf(
                                SpacingGuide(
                                    isVertical = false,
                                    axisPosition = midY,
                                    start = nearestLeft.right,
                                    end = idealLeft,
                                    label = labels.equalSpacing
                                ),
                                SpacingGuide(
                                    isVertical = false,
                                    axisPosition = midY,
                                    start = idealLeft + blockWidth,
                                    end = nearestRight.left,
                                    label = null
                                )
                            )
                        )
                    )
                }
            }
        }

        if (leftOfBlock.size >= 2) {
            val n1 = leftOfBlock[leftOfBlock.size - 2]
            val n2 = leftOfBlock[leftOfBlock.size - 1]
            val gap12 = n2.left - n1.right
            if (gap12 > MIN_EQUAL_GAP) {
                val idealLeft = n2.right + gap12
                val dist = abs(candidateLeft - idealLeft)
                if (dist < threshold) {
                    candidates.add(
                        AxisSnapCandidate(
                            distance = dist,
                            snappedPos = idealLeft,
                            spacingPair = listOf(
                                SpacingGuide(false, midY, n1.right, n2.left, labels.equalSpacing),
                                SpacingGuide(false, midY, n2.right, idealLeft, null)
                            )
                        )
                    )
                }
            }
        }

        if (rightOfBlock.size >= 2) {
            val n1 = rightOfBlock[0]
            val n2 = rightOfBlock[1]
            val gap12 = n2.left - n1.right
            if (gap12 > MIN_EQUAL_GAP) {
                val idealLeft = n1.left - gap12 - blockWidth
                val dist = abs(candidateLeft - idealLeft)
                if (dist < threshold) {
                    candidates.add(
                        AxisSnapCandidate(
                            distance = dist,
                            snappedPos = idealLeft,
                            spacingPair = listOf(
                                SpacingGuide(false, midY, idealLeft + blockWidth, n1.left, labels.equalSpacing),
                                SpacingGuide(false, midY, n1.right, n2.left, null)
                            )
                        )
                    )
                }
            }
        }

        return candidates
    }

    private fun collectYAxisCandidates(
        snappedLeft: Float,
        candidateTop: Float,
        blockWidth: Float,
        blockHeight: Float,
        otherRects: List<NormRect>,
        threshold: Float,
        labels: AlignmentLabels
    ): List<AxisSnapCandidate> {
        val candidates = mutableListOf<AxisSnapCandidate>()
        val centerY = candidateTop + (blockHeight / 2f)
        val bottomEdge = candidateTop + blockHeight

        val distPageMidY = abs(centerY - 0.5f)
        if (distPageMidY < threshold) {
            candidates.add(
                AxisSnapCandidate(
                    distance = distPageMidY,
                    snappedPos = 0.5f - (blockHeight / 2f),
                    guide = AlignmentGuide(
                        isVertical = false,
                        position = 0.5f,
                        label = labels.horizontalCenter,
                        kind = GuideKind.CENTER
                    )
                )
            )
        }

        for (other in otherRects) {
            val distTop = abs(candidateTop - other.top)
            if (distTop < threshold) {
                candidates.add(
                    AxisSnapCandidate(
                        distance = distTop,
                        snappedPos = other.top,
                        guide = AlignmentGuide(
                            isVertical = false,
                            position = other.top,
                            label = labels.alignTop,
                            kind = GuideKind.EDGE
                        )
                    )
                )
            }

            val distMiddle = abs(centerY - other.centerY)
            if (distMiddle < threshold) {
                candidates.add(
                    AxisSnapCandidate(
                        distance = distMiddle,
                        snappedPos = other.centerY - (blockHeight / 2f),
                        guide = AlignmentGuide(
                            isVertical = false,
                            position = other.centerY,
                            label = labels.alignMiddle,
                            kind = GuideKind.CENTER
                        )
                    )
                )
            }

            val distBottom = abs(bottomEdge - other.bottom)
            if (distBottom < threshold) {
                candidates.add(
                    AxisSnapCandidate(
                        distance = distBottom,
                        snappedPos = other.bottom - blockHeight,
                        guide = AlignmentGuide(
                            isVertical = false,
                            position = other.bottom,
                            label = labels.alignBottom,
                            kind = GuideKind.EDGE
                        )
                    )
                )
            }
        }

        val colNeighbors = otherRects.filter { other ->
            other.right > snappedLeft - 0.15f && other.left < snappedLeft + blockWidth + 0.15f
        }
        val midX = snappedLeft + blockWidth / 2f

        val aboveBlocks = colNeighbors.filter { it.bottom <= candidateTop + threshold }.sortedBy { it.top }
        val belowBlocks = colNeighbors.filter { it.top >= bottomEdge - threshold }.sortedBy { it.top }

        val nearestAbove = aboveBlocks.maxByOrNull { it.bottom }
        val nearestBelow = belowBlocks.minByOrNull { it.top }
        if (nearestAbove != null && nearestBelow != null) {
            val equalGap = (nearestBelow.top - nearestAbove.bottom - blockHeight) / 2f
            if (equalGap > MIN_EQUAL_GAP) {
                val idealTop = nearestAbove.bottom + equalGap
                val dist = abs(candidateTop - idealTop)
                if (dist < threshold) {
                    candidates.add(
                        AxisSnapCandidate(
                            distance = dist,
                            snappedPos = idealTop,
                            spacingPair = listOf(
                                SpacingGuide(
                                    isVertical = true,
                                    axisPosition = midX,
                                    start = nearestAbove.bottom,
                                    end = idealTop,
                                    label = labels.equalSpacing
                                ),
                                SpacingGuide(
                                    isVertical = true,
                                    axisPosition = midX,
                                    start = idealTop + blockHeight,
                                    end = nearestBelow.top,
                                    label = null
                                )
                            )
                        )
                    )
                }
            }
        }

        if (aboveBlocks.size >= 2) {
            val a1 = aboveBlocks[aboveBlocks.size - 2]
            val a2 = aboveBlocks[aboveBlocks.size - 1]
            val gap12 = a2.top - a1.bottom
            if (gap12 > MIN_EQUAL_GAP) {
                val idealTop = a2.bottom + gap12
                val dist = abs(candidateTop - idealTop)
                if (dist < threshold) {
                    candidates.add(
                        AxisSnapCandidate(
                            distance = dist,
                            snappedPos = idealTop,
                            spacingPair = listOf(
                                SpacingGuide(true, midX, a1.bottom, a2.top, labels.equalSpacing),
                                SpacingGuide(true, midX, a2.bottom, idealTop, null)
                            )
                        )
                    )
                }
            }
        }

        if (belowBlocks.size >= 2) {
            val b1 = belowBlocks[0]
            val b2 = belowBlocks[1]
            val gap12 = b2.top - b1.bottom
            if (gap12 > MIN_EQUAL_GAP) {
                val idealTop = b1.top - gap12 - blockHeight
                val dist = abs(candidateTop - idealTop)
                if (dist < threshold) {
                    candidates.add(
                        AxisSnapCandidate(
                            distance = dist,
                            snappedPos = idealTop,
                            spacingPair = listOf(
                                SpacingGuide(true, midX, idealTop + blockHeight, b1.top, labels.equalSpacing),
                                SpacingGuide(true, midX, b1.bottom, b2.top, null)
                            )
                        )
                    )
                }
            }
        }

        return candidates
    }
}
