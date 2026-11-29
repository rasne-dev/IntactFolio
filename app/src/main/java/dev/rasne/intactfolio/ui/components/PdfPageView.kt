package dev.rasne.intactfolio.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.rasne.intactfolio.R
import dev.rasne.intactfolio.core.AlignmentLabels
import dev.rasne.intactfolio.core.AlignmentSnapEngine
import dev.rasne.intactfolio.core.NormRect
import dev.rasne.intactfolio.model.AlignmentGuide
import dev.rasne.intactfolio.model.GuideKind
import dev.rasne.intactfolio.model.PdfTextBlock
import dev.rasne.intactfolio.model.SpacingGuide
import dev.rasne.intactfolio.model.ViewerMode
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.abs

private const val DEFAULT_PDF_ASPECT_RATIO = 595.3f / 841.9f

/**
 * Tek bir PDF sayfasını kart görünümünde (arka plan, bitmap görüntüsü ve EDIT katmanı) çizer.
 */
@Composable
private fun PdfPageCanvasContent(
    bitmap: Bitmap?,
    aspectRatio: Float,
    textBlocks: List<PdfTextBlock>,
    viewerMode: ViewerMode,
    onBlockClick: (PdfTextBlock) -> Unit,
    modifier: Modifier = Modifier,
    highlightedBlockId: String? = null,
    onBlockMoved: ((block: PdfTextBlock, newNormX: Float, newNormY: Float) -> Unit)? = null,
    onDragActiveChanged: ((Boolean) -> Unit)? = null
) {
    var activeDraggedBlock by remember(bitmap) { mutableStateOf<PdfTextBlock?>(null) }
    var draggedBlockNormPos by remember(bitmap) { mutableStateOf<Offset?>(null) }
    var activeGuides by remember(bitmap) { mutableStateOf<List<AlignmentGuide>>(emptyList()) }
    var activeSpacingGuides by remember(bitmap) { mutableStateOf<List<SpacingGuide>>(emptyList()) }

    val viewConfiguration = LocalViewConfiguration.current

    LaunchedEffect(activeDraggedBlock) {
        onDragActiveChanged?.invoke(activeDraggedBlock != null)
    }

    Box(
        modifier = modifier
            .aspectRatio(aspectRatio.coerceIn(0.25f, 4f))
            .fillMaxWidth()
            .shadow(4.dp, RoundedCornerShape(6.dp))
            .clip(RoundedCornerShape(6.dp))
            .background(Color.White),
        contentAlignment = Alignment.Center
    ) {
        if (bitmap == null) {
            CircularProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                strokeWidth = 3.dp,
                modifier = Modifier.size(28.dp)
            )
            return@Box
        }

        // Live-rendered native PDF page
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = stringResource(R.string.cd_pdf_page),
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize()
        )

        // Görüntüleme modunda arama eşleşmesi vurgusu
        if (viewerMode == ViewerMode.VIEW && highlightedBlockId != null) {
            val highlighted = textBlocks.firstOrNull { it.id == highlightedBlockId }
            if (highlighted != null) {
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val b = highlighted.normalizedBounds
                    Box(
                        modifier = Modifier
                            .offset(x = maxWidth * b.left, y = maxHeight * b.top)
                            .size(
                                width = (maxWidth * b.width()).coerceAtLeast(14.dp),
                                height = (maxHeight * b.height()).coerceAtLeast(14.dp)
                            )
                            .background(Color(0xFFFFC107).copy(alpha = 0.35f), RoundedCornerShape(3.dp))
                            .border(2.dp, Color(0xFFFF8F00), RoundedCornerShape(3.dp))
                    )
                }
            }
        }

        // Interactive Text Layer: ONLY active and visible in EDIT mode
        if (viewerMode == ViewerMode.EDIT) {
            val alignmentLabels = AlignmentLabels(
                pageCenter = stringResource(R.string.guide_page_center),
                horizontalCenter = stringResource(R.string.guide_horizontal_center),
                marginLeft = stringResource(R.string.guide_margin_left),
                marginRight = stringResource(R.string.guide_margin_right),
                alignLeft = stringResource(R.string.guide_align_left),
                alignCenter = stringResource(R.string.guide_align_center),
                alignRight = stringResource(R.string.guide_align_right),
                alignTop = stringResource(R.string.guide_align_top),
                alignMiddle = stringResource(R.string.guide_align_middle),
                alignBottom = stringResource(R.string.guide_align_bottom),
                equalSpacing = stringResource(R.string.guide_equal_spacing)
            )

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(textBlocks) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val widthPx = size.width.toFloat()
                            val heightPx = size.height.toFloat()
                            if (widthPx <= 0f || heightPx <= 0f) return@awaitEachGesture

                            val normX = down.position.x / widthPx
                            val normY = down.position.y / heightPx

                            val toleranceX = 14f / widthPx
                            val toleranceY = 14f / heightPx

                            val touchedBlock = textBlocks.firstOrNull { block ->
                                val bounds = block.normalizedBounds
                                normX >= (bounds.left - toleranceX) &&
                                    normX <= (bounds.right + toleranceX) &&
                                    normY >= (bounds.top - toleranceY) &&
                                    normY <= (bounds.bottom + toleranceY)
                            } ?: return@awaitEachGesture

                            val otherRects = textBlocks
                                .filter { it.id != touchedBlock.id }
                                .map {
                                    NormRect(
                                        left = it.normalizedBounds.left,
                                        top = it.normalizedBounds.top,
                                        right = it.normalizedBounds.right,
                                        bottom = it.normalizedBounds.bottom
                                    )
                                }

                            var isDragging = false
                            var currentNormX = touchedBlock.normalizedBounds.left
                            var currentNormY = touchedBlock.normalizedBounds.top
                            val blockWidthNorm = touchedBlock.normalizedBounds.width()
                            val blockHeightNorm = touchedBlock.normalizedBounds.height()

                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break

                                    if (!change.pressed) {
                                        if (!isDragging) {
                                            onBlockClick(touchedBlock)
                                        } else {
                                            onBlockMoved?.invoke(touchedBlock, currentNormX, currentNormY)
                                        }
                                        change.consume()
                                        break
                                    }

                                    val distance = (change.position - down.position).getDistance()
                                    if (!isDragging && distance > viewConfiguration.touchSlop) {
                                        isDragging = true
                                        activeDraggedBlock = touchedBlock
                                        onDragActiveChanged?.invoke(true)
                                    }

                                    if (isDragging) {
                                        change.consume()
                                        val deltaNormX = (change.position.x - down.position.x) / widthPx
                                        val deltaNormY = (change.position.y - down.position.y) / heightPx

                                        val snapResult = AlignmentSnapEngine.snap(
                                            candidateLeft = touchedBlock.normalizedBounds.left + deltaNormX,
                                            candidateTop = touchedBlock.normalizedBounds.top + deltaNormY,
                                            blockWidth = blockWidthNorm,
                                            blockHeight = blockHeightNorm,
                                            otherRects = otherRects,
                                            snapThresholdX = 16f / widthPx,
                                            snapThresholdY = 16f / heightPx,
                                            labels = alignmentLabels
                                        )

                                        currentNormX = snapResult.left
                                        currentNormY = snapResult.top
                                        draggedBlockNormPos = Offset(snapResult.left, snapResult.top)
                                        activeGuides = snapResult.guides
                                        activeSpacingGuides = snapResult.spacingGuides
                                    }
                                }
                            } finally {
                                activeDraggedBlock = null
                                draggedBlockNormPos = null
                                activeGuides = emptyList()
                                activeSpacingGuides = emptyList()
                                onDragActiveChanged?.invoke(false)
                            }
                        }
                    }
            ) {
                val boxWidth = maxWidth
                val boxHeight = maxHeight

                for (block in textBlocks) {
                    val isDragged = activeDraggedBlock?.id == block.id
                    val isHighlighted = block.id == highlightedBlockId
                    val normX = if (isDragged && draggedBlockNormPos != null) draggedBlockNormPos!!.x else block.normalizedBounds.left
                    val normY = if (isDragged && draggedBlockNormPos != null) draggedBlockNormPos!!.y else block.normalizedBounds.top

                    val left = boxWidth * normX
                    val top = boxHeight * normY
                    val width = (boxWidth * block.normalizedBounds.width()).coerceAtLeast(14.dp)
                    val height = (boxHeight * block.normalizedBounds.height()).coerceAtLeast(14.dp)

                    val fillColor = when {
                        isDragged -> Color(0xFF1976D2).copy(alpha = 0.25f)
                        isHighlighted -> Color(0xFFFFC107).copy(alpha = 0.35f)
                        else -> Color(0xFF1976D2).copy(alpha = 0.08f)
                    }
                    val borderColor = when {
                        isDragged -> Color(0xFF1976D2)
                        isHighlighted -> Color(0xFFFF8F00)
                        else -> Color(0xFF1976D2).copy(alpha = 0.5f)
                    }

                    Box(
                        modifier = Modifier
                            .offset(x = left, y = top)
                            .size(width = width, height = height)
                            .background(fillColor)
                            .border(
                                width = if (isDragged || isHighlighted) 2.dp else 1.dp,
                                color = borderColor,
                                shape = RoundedCornerShape(2.dp)
                            )
                    )
                }

                for (guide in activeGuides) {
                    val guideColor = when (guide.kind) {
                        GuideKind.MARGIN -> Color(0xFF1565C0)
                        GuideKind.CENTER, GuideKind.EDGE -> Color(0xFFE91E63)
                    }
                    if (guide.isVertical) {
                        val lineX = boxWidth * guide.position
                        Box(
                            modifier = Modifier
                                .offset(x = lineX - 0.75.dp, y = 0.dp)
                                .width(1.5.dp)
                                .fillMaxHeight()
                                .background(guideColor)
                        )
                        guide.label?.let { text ->
                            val maxLabelX = (boxWidth - 96.dp).coerceAtLeast(4.dp)
                            Surface(
                                color = guideColor,
                                shape = RoundedCornerShape(4.dp),
                                modifier = Modifier
                                    .offset(x = (lineX + 4.dp).coerceIn(4.dp, maxLabelX), y = 8.dp)
                            ) {
                                Text(
                                    text = text,
                                    color = Color.White,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    } else {
                        val lineY = boxHeight * guide.position
                        Box(
                            modifier = Modifier
                                .offset(x = 0.dp, y = lineY - 0.75.dp)
                                .fillMaxWidth()
                                .height(1.5.dp)
                                .background(guideColor)
                        )
                        guide.label?.let { text ->
                            val maxLabelY = (boxHeight - 26.dp).coerceAtLeast(4.dp)
                            Surface(
                                color = guideColor,
                                shape = RoundedCornerShape(4.dp),
                                modifier = Modifier
                                    .offset(x = 8.dp, y = (lineY + 4.dp).coerceIn(4.dp, maxLabelY))
                            ) {
                                Text(
                                    text = text,
                                    color = Color.White,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }

                // Eşit boşluk (spacing) kılavuzları
                val spacingColor = Color(0xFF00897B)
                for (sg in activeSpacingGuides) {
                    if (sg.end <= sg.start) continue
                    if (sg.isVertical) {
                        val x = boxWidth * sg.axisPosition
                        val topY = boxHeight * sg.start
                        val spanH = (boxHeight * (sg.end - sg.start)).coerceAtLeast(2.dp)
                        Box(
                            modifier = Modifier
                                .offset(x = x - 1.dp, y = topY)
                                .width(2.dp)
                                .height(spanH)
                                .background(spacingColor)
                        )
                        sg.label?.let { text ->
                            val maxLabelX = (boxWidth - 88.dp).coerceAtLeast(4.dp)
                            val midY = topY + (spanH / 2f) - 10.dp
                            Surface(
                                color = spacingColor,
                                shape = RoundedCornerShape(4.dp),
                                modifier = Modifier.offset(
                                    x = (x + 5.dp).coerceIn(4.dp, maxLabelX),
                                    y = midY.coerceIn(4.dp, (boxHeight - 24.dp).coerceAtLeast(4.dp))
                                )
                            ) {
                                Text(
                                    text = text,
                                    color = Color.White,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                )
                            }
                        }
                    } else {
                        val y = boxHeight * sg.axisPosition
                        val leftX = boxWidth * sg.start
                        val spanW = (boxWidth * (sg.end - sg.start)).coerceAtLeast(2.dp)
                        Box(
                            modifier = Modifier
                                .offset(x = leftX, y = y - 1.dp)
                                .width(spanW)
                                .height(2.dp)
                                .background(spacingColor)
                        )
                        sg.label?.let { text ->
                            val maxLabelX = (boxWidth - 88.dp).coerceAtLeast(4.dp)
                            val maxLabelY = (boxHeight - 24.dp).coerceAtLeast(4.dp)
                            Surface(
                                color = spacingColor,
                                shape = RoundedCornerShape(4.dp),
                                modifier = Modifier.offset(
                                    x = (leftX + spanW / 2f - 32.dp).coerceIn(4.dp, maxLabelX),
                                    y = (y + 5.dp).coerceIn(4.dp, maxLabelY)
                                )
                            ) {
                                Text(
                                    text = text,
                                    color = Color.White,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * PDF sayfalarını yukarıdan aşağıya kesintisiz dikey kaydırma ile gösterir.
 * 1x ölçekte tek parmak kaydırmayı doğrudan LazyColumn'a bırakır;
 * iki parmak kıstırma ile yakınlaştırma ve yakınlaştırılmışken yatay/dikey kaydırmayı destekler.
 */
@Composable
fun PdfDocumentScrollView(
    totalPages: Int,
    pageBitmaps: Map<Int, Bitmap>,
    pageBlocksMap: Map<Int, List<PdfTextBlock>>,
    pageAspectRatios: Map<Int, Float>,
    viewerMode: ViewerMode,
    scrollToPageRequest: Pair<Int, Long>?,
    onRequestPage: (Int) -> Unit,
    onVisiblePageChanged: (Int) -> Unit,
    onBlockClick: (PdfTextBlock) -> Unit,
    modifier: Modifier = Modifier,
    highlightedBlockId: String? = null,
    onBlockMoved: ((block: PdfTextBlock, newNormX: Float, newNormY: Float) -> Unit)? = null
) {
    val listState = rememberLazyListState()
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    var isAnyBlockDragging by remember { mutableStateOf(false) }

    fun applyZoom(newScale: Float, focus: Offset, pan: Offset, viewW: Float, viewH: Float) {
        val cx = viewW / 2f
        val cy = viewH / 2f
        val ratio = newScale / scale
        val targetX = focus.x + pan.x - cx - ratio * (focus.x - cx - offsetX)
        val targetY = focus.y + pan.y - cy - ratio * (focus.y - cy - offsetY)
        val maxX = (newScale - 1f) * viewW / 2f
        val maxY = (newScale - 1f) * viewH / 2f
        scale = newScale
        offsetX = targetX.coerceIn(-maxX, maxX)
        offsetY = targetY.coerceIn(-maxY, maxY)
    }

    LaunchedEffect(scrollToPageRequest) {
        val target = scrollToPageRequest?.first ?: return@LaunchedEffect
        if (target in 0 until totalPages && listState.firstVisibleItemIndex != target) {
            listState.animateScrollToItem(target)
        }
    }

    LaunchedEffect(listState, totalPages) {
        snapshotFlow {
            val layoutInfo = listState.layoutInfo
            val visibleItems = layoutInfo.visibleItemsInfo
            if (visibleItems.isEmpty()) {
                listState.firstVisibleItemIndex
            } else {
                val viewportStart = layoutInfo.viewportStartOffset
                val viewportEnd = layoutInfo.viewportEndOffset
                visibleItems.maxByOrNull { item ->
                    val visibleTop = maxOf(item.offset, viewportStart)
                    val visibleBottom = minOf(item.offset + item.size, viewportEnd)
                    (visibleBottom - visibleTop).coerceAtLeast(0)
                }?.index ?: listState.firstVisibleItemIndex
            }
        }
            .distinctUntilChanged()
            .collect { visibleIndex ->
                if (visibleIndex in 0 until totalPages) {
                    onVisiblePageChanged(visibleIndex)
                }
            }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pressedCount = event.changes.count { it.pressed }
                        if (isAnyBlockDragging) continue

                        if (pressedCount >= 2) {
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val centroid = event.calculateCentroid(useCurrent = true)
                            val newScale = (scale * zoomChange).coerceIn(1f, 4f)
                            applyZoom(
                                newScale = newScale,
                                focus = centroid,
                                pan = panChange,
                                viewW = size.width.toFloat(),
                                viewH = size.height.toFloat()
                            )
                            event.changes.forEach { it.consume() }
                        } else if (scale > 1.01f && pressedCount == 1) {
                            val pan = event.calculatePan()
                            val maxX = (scale - 1f) * size.width.toFloat() / 2f
                            val maxY = (scale - 1f) * size.height.toFloat() / 2f
                            val prevX = offsetX
                            val prevY = offsetY
                            val nextX = (offsetX + pan.x).coerceIn(-maxX, maxX)
                            val nextY = (offsetY + pan.y).coerceIn(-maxY, maxY)
                            val movedX = abs(nextX - prevX) > 0.5f
                            val movedY = abs(nextY - prevY) > 0.5f
                            offsetX = nextX
                            offsetY = nextY
                            // Yatay kaydırma veya yakınlaştırılmış viewport içinde dikey kayma varsa tüket;
                            // viewport sınırına dayanıldığında LazyColumn sayfalar arasında kayabilsin.
                            if (movedX || movedY || abs(pan.x) > abs(pan.y)) {
                                event.changes.forEach { it.consume() }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = { tapPosition ->
                        if (scale > 1.01f) {
                            scale = 1f
                            offsetX = 0f
                            offsetY = 0f
                        } else {
                            applyZoom(2.2f, tapPosition, Offset.Zero, size.width.toFloat(), size.height.toFloat())
                        }
                    }
                )
            }
            .graphicsLayer(
                scaleX = scale,
                scaleY = scale,
                translationX = offsetX,
                translationY = offsetY
            )
    ) {
        LazyColumn(
            state = listState,
            userScrollEnabled = !isAnyBlockDragging,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 12.dp,
                end = 12.dp,
                top = 14.dp,
                bottom = if (viewerMode == ViewerMode.EDIT) 88.dp else 24.dp
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            items(
                count = totalPages,
                key = { pageIndex -> pageIndex }
            ) { pageIndex ->
                LaunchedEffect(pageIndex) {
                    onRequestPage(pageIndex)
                }

                val bitmap = pageBitmaps[pageIndex]
                val aspectRatio = pageAspectRatios[pageIndex]
                    ?: bitmap?.let { it.width.toFloat() / it.height.toFloat() }
                    ?: DEFAULT_PDF_ASPECT_RATIO
                val blocks = pageBlocksMap[pageIndex].orEmpty()

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    PdfPageCanvasContent(
                        bitmap = bitmap,
                        aspectRatio = aspectRatio,
                        textBlocks = blocks,
                        viewerMode = viewerMode,
                        highlightedBlockId = highlightedBlockId,
                        onBlockClick = onBlockClick,
                        onBlockMoved = onBlockMoved,
                        onDragActiveChanged = { dragging -> isAnyBlockDragging = dragging }
                    )

                    if (totalPages > 1) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Text(
                                text = "${pageIndex + 1} / $totalPages",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PdfPageView(
    bitmap: Bitmap,
    textBlocks: List<PdfTextBlock>,
    viewerMode: ViewerMode,
    onBlockClick: (PdfTextBlock) -> Unit,
    modifier: Modifier = Modifier,
    highlightedBlockId: String? = null,
    onBlockMoved: ((block: PdfTextBlock, newNormX: Float, newNormY: Float) -> Unit)? = null
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(bitmap) {
        scale = 1f
        offsetX = 0f
        offsetY = 0f
    }

    var isBlockDragging by remember { mutableStateOf(false) }

    fun applyZoom(newScale: Float, focus: Offset, pan: Offset, viewW: Float, viewH: Float) {
        val cx = viewW / 2f
        val cy = viewH / 2f
        val ratio = newScale / scale
        val targetX = focus.x + pan.x - cx - ratio * (focus.x - cx - offsetX)
        val targetY = focus.y + pan.y - cy - ratio * (focus.y - cy - offsetY)
        val maxX = (newScale - 1f) * viewW / 2f
        val maxY = (newScale - 1f) * viewH / 2f
        scale = newScale
        offsetX = targetX.coerceIn(-maxX, maxX)
        offsetY = targetY.coerceIn(-maxY, maxY)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    if (!isBlockDragging) {
                        val newScale = (scale * zoom).coerceIn(1f, 5f)
                        applyZoom(newScale, centroid, pan, size.width.toFloat(), size.height.toFloat())
                    }
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = { tapPosition ->
                        if (scale > 1.01f) {
                            scale = 1f
                            offsetX = 0f
                            offsetY = 0f
                        } else {
                            applyZoom(2.5f, tapPosition, Offset.Zero, size.width.toFloat(), size.height.toFloat())
                        }
                    }
                )
            }
            .graphicsLayer(
                scaleX = scale,
                scaleY = scale,
                translationX = offsetX,
                translationY = offsetY
            )
            .padding(12.dp),
        contentAlignment = Alignment.Center
    ) {
        val aspectRatio = bitmap.width.toFloat() / bitmap.height.toFloat()
        PdfPageCanvasContent(
            bitmap = bitmap,
            aspectRatio = aspectRatio,
            textBlocks = textBlocks,
            viewerMode = viewerMode,
            highlightedBlockId = highlightedBlockId,
            onBlockClick = onBlockClick,
            onBlockMoved = onBlockMoved,
            onDragActiveChanged = { isBlockDragging = it }
        )
    }
}
