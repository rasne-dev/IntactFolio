package dev.rasne.intactfolio.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.mutableIntStateOf
import dev.rasne.intactfolio.R
import dev.rasne.intactfolio.model.ViewerMode
import dev.rasne.intactfolio.model.WordDocumentData
import dev.rasne.intactfolio.model.WordElement
import dev.rasne.intactfolio.model.WordImage
import dev.rasne.intactfolio.model.WordPage
import dev.rasne.intactfolio.model.WordPageSetup
import kotlinx.coroutines.flow.distinctUntilChanged

private data class EditingTableCellTarget(
    val bodyIndex: Int,
    val rowIndex: Int,
    val colIndex: Int,
    val currentText: String
)

private val PaperBackground = Color(0xFFFFFFFF)
private val PaperBorder = Color(0xFFD0D4DC)
private val PaperInk = Color(0xFF1A1C1E)
private val PaperMutedInk = Color(0xFF6B7280)
private val PaperTableHeaderBg = Color(0xFFF3F4F6)
private val PaperTableBorder = Color(0xFFD1D5DB)
private val EditHighlightBorder = Color(0xFF1565C0)

@Composable
fun WordDocumentView(
    documentSessionId: Long,
    document: WordDocumentData,
    viewerMode: ViewerMode,
    isEditing: Boolean,
    scrollToPageRequest: Pair<Int, Long>?,
    highlightedElementId: String? = null,
    onVisiblePageChanged: (Int) -> Unit,
    onUpdateParagraph: (
        bodyIndex: Int,
        newText: String,
        isBold: Boolean?,
        isItalic: Boolean?,
        isUnderline: Boolean?,
        alignment: String?,
        headingLevel: Int?,
        colorHex: String?
    ) -> Unit,
    onDeleteElement: (bodyIndex: Int) -> Unit,
    onUpdateTableCell: (bodyIndex: Int, rowIndex: Int, colIndex: Int, newText: String) -> Unit
) {
    var editingParagraph by remember(documentSessionId) { mutableStateOf<WordElement.WordParagraph?>(null) }
    var editingTableCell by remember(documentSessionId) { mutableStateOf<EditingTableCellTarget?>(null) }

    val pages = remember(document) {
        document.pages.ifEmpty { listOf(WordPage(1, document.elements)) }
    }
    val listState = rememberLazyListState()

    LaunchedEffect(documentSessionId) {
        listState.scrollToItem(0)
    }

    LaunchedEffect(scrollToPageRequest) {
        val (targetPage, _) = scrollToPageRequest ?: return@LaunchedEffect
        if (targetPage in pages.indices) {
            listState.animateScrollToItem(targetPage)
        }
    }

    LaunchedEffect(listState, pages.size) {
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
            .collect { index ->
                if (index in pages.indices) {
                    onVisiblePageChanged(index)
                }
            }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.TopCenter
    ) {
        val setup = document.pageSetup
        val paperWidth = (maxWidth - 24.dp).coerceIn(260.dp, 680.dp)
        val aspectRatio = (setup.heightPt / setup.widthPt).coerceIn(0.6f, 2.0f)
        val paperMinHeight = paperWidth * aspectRatio
        val scale = paperWidth.value / setup.widthPt.coerceAtLeast(200f)

        val padLeft = (setup.marginLeftPt * scale).dp.coerceIn(18.dp, 40.dp)
        val padRight = (setup.marginRightPt * scale).dp.coerceIn(18.dp, 40.dp)
        val padTop = (setup.marginTopPt * scale).dp.coerceIn(22.dp, 44.dp)
        val padBottom = (setup.marginBottomPt * scale).dp.coerceIn(22.dp, 44.dp)

        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            contentPadding = PaddingValues(top = 14.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            itemsIndexed(
                items = pages,
                key = { _, page -> "word_page_${page.pageNumber}" }
            ) { _, page ->
                WordPageSheet(
                    page = page,
                    totalPages = pages.size,
                    paperWidth = paperWidth,
                    paperMinHeight = paperMinHeight,
                    paperScale = scale,
                    padLeft = padLeft,
                    padRight = padRight,
                    padTop = padTop,
                    padBottom = padBottom,
                    isEditMode = viewerMode == ViewerMode.EDIT,
                    highlightedElementId = highlightedElementId,
                    onParagraphClick = { para ->
                        if (viewerMode == ViewerMode.EDIT && !isEditing && para.bodyIndex >= 0) {
                            editingParagraph = para
                        }
                    },
                    onTableCellClick = { tableBodyIndex, rowIdx, colIdx, text ->
                        if (viewerMode == ViewerMode.EDIT && !isEditing && tableBodyIndex >= 0) {
                            editingTableCell = EditingTableCellTarget(
                                bodyIndex = tableBodyIndex,
                                rowIndex = rowIdx,
                                colIndex = colIdx,
                                currentText = text
                            )
                        }
                    }
                )
            }
        }
    }

    editingParagraph?.let { para ->
        var textInput by remember(para.id) { mutableStateOf(para.text) }
        var isBold by remember(para.id) { mutableStateOf(para.isBold) }
        var isItalic by remember(para.id) { mutableStateOf(para.isItalic) }
        var isUnderline by remember(para.id) { mutableStateOf(para.isUnderline) }
        var alignment by remember(para.id) {
            mutableStateOf(
                when (para.alignment?.lowercase()) {
                    "center" -> "center"
                    "right", "end" -> "right"
                    "both", "justify" -> "both"
                    else -> "left"
                }
            )
        }
        var headingLevel by remember(para.id) { mutableIntStateOf(para.headingLevel.coerceIn(0, 3)) }
        var colorRgb by remember(para.id) { mutableIntStateOf(parseHexColorRgb(para.colorHex)) }
        val focusRequester = remember(para.id) { FocusRequester() }
        LaunchedEffect(para.id) {
            try { focusRequester.requestFocus() } catch (_: Exception) {}
        }
        AlertDialog(
            onDismissRequest = { editingParagraph = null },
            title = {
                Text(
                    stringResource(
                        if (para.isHeading) R.string.dialog_edit_heading_title
                        else R.string.dialog_edit_paragraph_title
                    )
                )
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = textInput,
                        onValueChange = { textInput = it },
                        label = { Text(stringResource(R.string.label_text)) },
                        minLines = 3,
                        maxLines = 7,
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester)
                    )

                    CompactTextFormatRow(
                        isBold = isBold,
                        onBoldChange = { isBold = it },
                        isItalic = isItalic,
                        onItalicChange = { isItalic = it },
                        isUnderline = isUnderline,
                        onUnderlineChange = { isUnderline = it },
                        selectedColorRgb = colorRgb,
                        onColorChange = { colorRgb = it }
                    )

                    Text(
                        text = stringResource(R.string.label_heading_style),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val styles = listOf(
                            0 to stringResource(R.string.style_normal),
                            1 to stringResource(R.string.style_h1),
                            2 to stringResource(R.string.style_h2),
                            3 to stringResource(R.string.style_h3)
                        )
                        styles.forEach { (level, label) ->
                            FilterChip(
                                selected = headingLevel == level,
                                onClick = { headingLevel = level },
                                label = { Text(label, maxLines = 1) }
                            )
                        }
                    }

                    Text(
                        text = stringResource(R.string.label_alignment),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val aligns = listOf(
                            "left" to stringResource(R.string.cd_align_left),
                            "center" to stringResource(R.string.cd_align_center),
                            "right" to stringResource(R.string.cd_align_right),
                            "both" to stringResource(R.string.cd_align_justify)
                        )
                        aligns.forEach { (key, label) ->
                            FilterChip(
                                selected = alignment == key,
                                onClick = { alignment = key },
                                label = { Text(label, maxLines = 1) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                val initialAlignment = when (para.alignment?.lowercase()) {
                    "center" -> "center"
                    "right", "end" -> "right"
                    "both", "justify" -> "both"
                    else -> "left"
                }
                val initialColorRgb = parseHexColorRgb(para.colorHex)
                val hasChanges = textInput != para.text ||
                    isBold != para.isBold ||
                    isItalic != para.isItalic ||
                    isUnderline != para.isUnderline ||
                    alignment != initialAlignment ||
                    headingLevel != para.headingLevel.coerceIn(0, 3) ||
                    colorRgb != initialColorRgb
                TextButton(
                    onClick = {
                        editingParagraph = null
                        if (hasChanges) {
                            // Only send what changed so untouched run formatting is preserved.
                            onUpdateParagraph(
                                para.bodyIndex,
                                textInput,
                                isBold.takeIf { it != para.isBold },
                                isItalic.takeIf { it != para.isItalic },
                                isUnderline.takeIf { it != para.isUnderline },
                                alignment.takeIf { it != initialAlignment },
                                headingLevel.takeIf { it != para.headingLevel.coerceIn(0, 3) },
                                colorRgbToHex(colorRgb).takeIf { colorRgb != initialColorRgb }
                            )
                        }
                    }
                ) {
                    Text(stringResource(R.string.action_save))
                }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = {
                            editingParagraph = null
                            onDeleteElement(para.bodyIndex)
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.action_delete), maxLines = 1)
                    }
                    TextButton(onClick = { editingParagraph = null }) {
                        Text(stringResource(R.string.action_cancel), maxLines = 1)
                    }
                }
            }
        )
    }

    editingTableCell?.let { target ->
        var cellInput by remember(target) { mutableStateOf(target.currentText) }
        val focusRequester = remember(target) { FocusRequester() }
        LaunchedEffect(target) {
            try { focusRequester.requestFocus() } catch (_: Exception) {}
        }
        AlertDialog(
            onDismissRequest = { editingTableCell = null },
            title = {
                Text(
                    stringResource(
                        R.string.dialog_edit_table_cell_title,
                        target.rowIndex + 1,
                        target.colIndex + 1
                    )
                )
            },
            text = {
                OutlinedTextField(
                    value = cellInput,
                    onValueChange = { cellInput = it },
                    label = { Text(stringResource(R.string.label_cell_content)) },
                    minLines = 2,
                    maxLines = 6,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        editingTableCell = null
                        if (cellInput != target.currentText) {
                            onUpdateTableCell(target.bodyIndex, target.rowIndex, target.colIndex, cellInput)
                        }
                    }
                ) {
                    Text(stringResource(R.string.action_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { editingTableCell = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}

@Composable
private fun WordPageSheet(
    page: WordPage,
    totalPages: Int,
    paperWidth: Dp,
    paperMinHeight: Dp,
    paperScale: Float,
    padLeft: Dp,
    padRight: Dp,
    padTop: Dp,
    padBottom: Dp,
    isEditMode: Boolean,
    highlightedElementId: String?,
    onParagraphClick: (WordElement.WordParagraph) -> Unit,
    onTableCellClick: (bodyIndex: Int, rowIndex: Int, colIndex: Int, text: String) -> Unit
) {
    val contentWidth = (paperWidth - padLeft - padRight).coerceAtLeast(180.dp)
    Surface(
        color = PaperBackground,
        shape = RoundedCornerShape(3.dp),
        shadowElevation = 4.dp,
        border = BorderStroke(0.75.dp, PaperBorder),
        modifier = Modifier
            .width(paperWidth)
            .heightIn(min = paperMinHeight)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = paperMinHeight)
                .padding(start = padLeft, end = padRight, top = padTop, bottom = 14.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = padBottom),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (page.elements.isEmpty()) {
                    Text(
                        text = stringResource(
                            if (isEditMode) R.string.word_empty_page_edit
                            else R.string.word_empty_page
                        ),
                        fontSize = 13.sp,
                        color = PaperMutedInk
                    )
                } else {
                    page.elements.forEach { element ->
                        when (element) {
                            is WordElement.WordParagraph -> {
                                WordPageParagraphItem(
                                    paragraph = element,
                                    contentWidth = contentWidth,
                                    paperScale = paperScale,
                                    isEditMode = isEditMode,
                                    isHighlighted = element.id == highlightedElementId,
                                    onClick = { onParagraphClick(element) }
                                )
                            }
                            is WordElement.WordTable -> {
                                WordPageTableItem(
                                    table = element,
                                    availableWidth = contentWidth,
                                    paperScale = paperScale,
                                    isEditMode = isEditMode,
                                    isHighlighted = element.id == highlightedElementId,
                                    onCellClick = { rowIdx, colIdx, text ->
                                        onTableCellClick(element.bodyIndex, rowIdx, colIdx, text)
                                    }
                                )
                            }
                        }
                    }
                }
            }

            Text(
                text = stringResource(R.string.word_page_footer, page.pageNumber, totalPages),
                fontSize = 11.sp,
                color = PaperMutedInk,
                modifier = Modifier.align(Alignment.BottomEnd)
            )
        }
    }
}

@Composable
private fun WordPageParagraphItem(
    paragraph: WordElement.WordParagraph,
    contentWidth: Dp,
    paperScale: Float,
    isEditMode: Boolean,
    isHighlighted: Boolean,
    onClick: () -> Unit
) {
    val isBlankLine = paragraph.text.isBlank()
    val hasImages = paragraph.images.isNotEmpty()
    val canEdit = isEditMode && paragraph.bodyIndex >= 0
    if (isBlankLine && !hasImages && !canEdit) {
        Spacer(modifier = Modifier.height(6.dp))
        return
    }

    val fontSize = when {
        paragraph.headingLevel == 1 -> 20.sp
        paragraph.headingLevel == 2 -> 16.sp
        paragraph.headingLevel >= 3 -> 14.sp
        else -> 13.sp
    }

    val textAlign = when (paragraph.alignment?.lowercase()) {
        "center" -> TextAlign.Center
        "right", "end" -> TextAlign.End
        "both", "justify" -> TextAlign.Justify
        else -> TextAlign.Start
    }
    val imageAlign = when (paragraph.alignment?.lowercase()) {
        "center" -> Alignment.CenterHorizontally
        "right", "end" -> Alignment.End
        else -> Alignment.Start
    }

    val textColor = when {
        isBlankLine -> PaperMutedInk
        !paragraph.colorHex.isNullOrBlank() -> Color(0xFF000000L or parseHexColorRgb(paragraph.colorHex).toLong())
        else -> PaperInk
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (isHighlighted) {
                    Modifier.background(Color(0xFFFFC107).copy(alpha = 0.25f), RoundedCornerShape(4.dp))
                } else {
                    Modifier
                }
            )
            .then(
                when {
                    isHighlighted -> Modifier
                        .border(1.5.dp, Color(0xFFFF8F00), RoundedCornerShape(4.dp))
                        .then(
                            if (canEdit) {
                                Modifier
                                    .clickable(onClick = onClick)
                                    .padding(horizontal = 6.dp, vertical = 4.dp)
                            } else {
                                Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                            }
                        )
                    canEdit -> Modifier
                        .border(
                            width = 1.dp,
                            color = EditHighlightBorder.copy(alpha = 0.35f),
                            shape = RoundedCornerShape(4.dp)
                        )
                        .clickable(onClick = onClick)
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                    else -> Modifier
                }
            )
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = imageAlign,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (!isBlankLine || (canEdit && !hasImages)) {
                Text(
                    text = if (isBlankLine) stringResource(R.string.word_blank_paragraph_edit) else paragraph.text,
                    fontSize = fontSize,
                    fontWeight = if (paragraph.isBold || paragraph.isHeading) FontWeight.Bold else FontWeight.Normal,
                    fontStyle = if (paragraph.isItalic) FontStyle.Italic else FontStyle.Normal,
                    textDecoration = if (paragraph.isUnderline) TextDecoration.Underline else TextDecoration.None,
                    lineHeight = (fontSize.value * 1.45f).sp,
                    textAlign = textAlign,
                    color = textColor,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            val maxImageWidth = if (canEdit) (contentWidth - 14.dp).coerceAtLeast(80.dp) else contentWidth
            paragraph.images.forEach { image ->
                WordEmbeddedImage(
                    image = image,
                    maxWidthDp = maxImageWidth,
                    paperScale = paperScale
                )
            }
        }
    }
}

@Composable
private fun WordPageTableItem(
    table: WordElement.WordTable,
    availableWidth: Dp,
    paperScale: Float,
    isEditMode: Boolean,
    isHighlighted: Boolean,
    onCellClick: (rowIndex: Int, colIndex: Int, text: String) -> Unit
) {
    val scrollState = rememberScrollState()
    val canEdit = isEditMode && table.bodyIndex >= 0
    val outerBorderColor = when {
        isHighlighted -> Color(0xFFFF8F00)
        canEdit -> EditHighlightBorder.copy(alpha = 0.45f)
        else -> PaperTableBorder
    }
    val colCount = (table.rows.maxOfOrNull { it.cells.size } ?: 1).coerceAtLeast(1)
    val cellWidth = maxOf(112.dp, availableWidth / colCount)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .border(if (isHighlighted) 2.dp else 1.dp, outerBorderColor, RoundedCornerShape(2.dp))
            .horizontalScroll(scrollState)
    ) {
        table.rows.forEachIndexed { rowIdx, row ->
            Row {
                row.cells.forEachIndexed { colIdx, cell ->
                    Box(
                        modifier = Modifier
                            .width(cellWidth)
                            .border(0.5.dp, PaperTableBorder)
                            .background(if (rowIdx == 0) PaperTableHeaderBg else PaperBackground)
                            .then(
                                if (canEdit) {
                                    Modifier.clickable { onCellClick(rowIdx, colIdx, cell.text) }
                                } else {
                                    Modifier
                                }
                            )
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (cell.text.isNotEmpty() || (canEdit && cell.images.isEmpty())) {
                                Text(
                                    text = cell.text.ifEmpty { if (canEdit) "…" else "" },
                                    fontSize = 12.sp,
                                    fontWeight = if (rowIdx == 0) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (cell.text.isEmpty()) PaperMutedInk else PaperInk
                                )
                            }
                            cell.images.forEach { img ->
                                WordEmbeddedImage(
                                    image = img,
                                    maxWidthDp = (cellWidth - 16.dp).coerceAtLeast(48.dp),
                                    paperScale = paperScale
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WordEmbeddedImage(
    image: WordImage,
    maxWidthDp: Dp,
    paperScale: Float
) {
    val bitmap = remember(image.id) { decodeWordImageBitmap(image.bytes, maxDimPx = 1600) }
    if (bitmap == null || bitmap.width <= 0 || bitmap.height <= 0) return

    val aspectRatio = (bitmap.width.toFloat() / bitmap.height.toFloat()).coerceIn(0.15f, 8f)
    val preferredW = image.widthPt?.takeIf { it > 4f }?.let { (it * paperScale).dp } ?: maxWidthDp
    val displayW = preferredW.coerceIn(24.dp, maxWidthDp)

    Image(
        bitmap = bitmap.asImageBitmap(),
        contentDescription = null,
        contentScale = ContentScale.Fit,
        modifier = Modifier
            .width(displayW)
            .aspectRatio(aspectRatio)
    )
}

private fun decodeWordImageBitmap(bytes: ByteArray, maxDimPx: Int): Bitmap? {
    return try {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
        val rawW = boundsOpts.outWidth
        val rawH = boundsOpts.outHeight
        if (rawW <= 0 || rawH <= 0) return null
        var sampleSize = 1
        val maxSide = maxOf(rawW, rawH)
        while (maxSide / sampleSize > maxDimPx) {
            sampleSize *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
    } catch (_: Throwable) {
        null
    }
}
