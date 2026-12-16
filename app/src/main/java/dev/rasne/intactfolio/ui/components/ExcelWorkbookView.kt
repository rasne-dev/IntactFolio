package dev.rasne.intactfolio.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.FilterChip
import androidx.compose.ui.text.font.FontStyle
import dev.rasne.intactfolio.model.ExcelCellFormat
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.rasne.intactfolio.R
import dev.rasne.intactfolio.core.XlsxEngine
import dev.rasne.intactfolio.model.ExcelCell
import dev.rasne.intactfolio.model.ExcelWorkbookData
import dev.rasne.intactfolio.model.ViewerMode

private data class SelectedCellCoord(
    val row: Int,
    val col: Int
)

@Composable
fun ExcelWorkbookView(
    documentSessionId: Long,
    workbook: ExcelWorkbookData,
    activeSheetIndex: Int,
    viewerMode: ViewerMode,
    isEditing: Boolean,
    highlightedCell: Pair<Int, Int>? = null,
    onSelectSheet: (Int) -> Unit,
    onUpdateCell: (sheetIndex: Int, row: Int, col: Int, newValue: String) -> Unit,
    onEditCell: (sheetIndex: Int, row: Int, col: Int, newValue: String?, format: ExcelCellFormat?) -> Unit,
    onAddRow: (sheetIndex: Int, afterRow: Int) -> Unit,
    onDeleteRow: (sheetIndex: Int, row: Int) -> Unit,
    onAddColumn: (sheetIndex: Int, afterCol: Int) -> Unit,
    onDeleteColumn: (sheetIndex: Int, col: Int) -> Unit,
    onAddSheet: () -> Unit = {},
    onSortColumn: (sheetIndex: Int, col: Int, ascending: Boolean) -> Unit = { _, _, _ -> }
) {
    val sheets = workbook.sheets
    val safeSheetIndex = activeSheetIndex.coerceIn(0, (sheets.size - 1).coerceAtLeast(0))
    val activeSheet = sheets.getOrNull(safeSheetIndex) ?: return

    var selectedCoord by remember(documentSessionId, safeSheetIndex) { mutableStateOf<SelectedCellCoord?>(null) }
    var editingCoord by remember(documentSessionId, safeSheetIndex) { mutableStateOf<SelectedCellCoord?>(null) }
    var editingInitialDraft by remember(documentSessionId, safeSheetIndex) { mutableStateOf<String?>(null) }
    var columnMenuCol by remember(documentSessionId, safeSheetIndex) { mutableStateOf<Int?>(null) }
    var rowMenuRow by remember(documentSessionId, safeSheetIndex) { mutableStateOf<Int?>(null) }

    val hScroll = rememberScrollState()
    val rowListState = rememberLazyListState()
    val rowHeaderWidth = 48.dp
    val cellWidth = 118.dp
    val cellHeight = 40.dp
    val cellWidthPx = with(LocalDensity.current) { cellWidth.roundToPx() }

    LaunchedEffect(documentSessionId) {
        rowListState.scrollToItem(0)
        hScroll.scrollTo(0)
    }

    LaunchedEffect(highlightedCell, safeSheetIndex) {
        val target = highlightedCell ?: return@LaunchedEffect
        val targetRowIndex = (target.first - 1).coerceIn(0, (activeSheet.maxRow - 1).coerceAtLeast(0))
        rowListState.animateScrollToItem(targetRowIndex)
        val targetScrollX = (target.second * cellWidthPx).coerceAtLeast(0)
        hScroll.animateScrollTo(targetScrollX)
    }

    // Seçili hücre ve satır içi fx formül çubuğu durumu
    val selectedCell: ExcelCell? = selectedCoord?.let { activeSheet.cells[it.row to it.col] }
    val cellSourceText = selectedCell?.formula?.let { "=$it" } ?: selectedCell?.value ?: ""
    var formulaBarInput by remember(documentSessionId, selectedCoord, safeSheetIndex, cellSourceText) {
        mutableStateOf(cellSourceText)
    }

    val commitPendingFormulaBarIfDirty = {
        val coord = selectedCoord
        if (viewerMode == ViewerMode.EDIT && !isEditing && coord != null && formulaBarInput != cellSourceText) {
            onUpdateCell(safeSheetIndex, coord.row, coord.col, formulaBarInput)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (sheets.size > 1 || viewerMode == ViewerMode.EDIT) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ScrollableTabRow(
                    selectedTabIndex = safeSheetIndex,
                    edgePadding = 12.dp,
                    containerColor = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.weight(1f)
                ) {
                    sheets.forEachIndexed { idx, sheet ->
                        Tab(
                            selected = idx == safeSheetIndex,
                            onClick = {
                                if (idx != safeSheetIndex) {
                                    commitPendingFormulaBarIfDirty()
                                    onSelectSheet(idx)
                                }
                            },
                            text = { Text(sheet.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        )
                    }
                }
                if (viewerMode == ViewerMode.EDIT && !isEditing) {
                    IconButton(
                        onClick = {
                            commitPendingFormulaBarIfDirty()
                            onAddSheet()
                        },
                        modifier = Modifier.padding(end = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = stringResource(R.string.cd_add_sheet),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }

        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val refLabel = selectedCoord?.let { XlsxEngine.makeCellRef(it.row, it.col) } ?: "—"
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = MaterialTheme.shapes.small
                ) {
                    Text(
                        text = refLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }

                if (viewerMode == ViewerMode.EDIT && selectedCoord != null && !isEditing) {
                    Text(
                        text = "fx",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .weight(1f)
                            .border(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant,
                                RoundedCornerShape(6.dp)
                            )
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 6.dp)
                        ) {
                            if (formulaBarInput.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.excel_fx_placeholder),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = formulaBarInput,
                                onValueChange = { formulaBarInput = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodySmall.copy(
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(
                                    onDone = {
                                        selectedCoord?.let { coord ->
                                            if (formulaBarInput != cellSourceText) {
                                                onUpdateCell(safeSheetIndex, coord.row, coord.col, formulaBarInput)
                                            }
                                        }
                                    }
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

                    if (formulaBarInput != cellSourceText) {
                        IconButton(
                            onClick = {
                                selectedCoord?.let { coord ->
                                    onUpdateCell(safeSheetIndex, coord.row, coord.col, formulaBarInput)
                                }
                            },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = stringResource(R.string.action_apply),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        IconButton(
                            onClick = { formulaBarInput = cellSourceText },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource(R.string.action_cancel),
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    IconButton(
                        onClick = {
                            editingInitialDraft = formulaBarInput
                            editingCoord = selectedCoord
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = stringResource(R.string.cd_edit_selected_cell),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                } else {
                    val preview = when {
                        selectedCoord == null -> stringResource(R.string.excel_select_cell_hint)
                        selectedCell?.formula != null -> "=${selectedCell.formula}  (${selectedCell.value})"
                        selectedCell != null -> selectedCell.value
                        else -> stringResource(R.string.excel_empty_cell)
                    }
                    Text(
                        text = preview,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = if (selectedCoord == null) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
        HorizontalDivider()

        // Sticky Column Header Row (corner "#" stays pinned on left)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
        ) {
            Box(
                modifier = Modifier
                    .width(rowHeaderWidth)
                    .height(34.dp)
                    .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                contentAlignment = Alignment.Center
            ) {
                Text("#", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(hScroll)
            ) {
                for (col in 0 until activeSheet.maxCol) {
                    Box(
                        modifier = Modifier
                            .width(cellWidth)
                            .height(34.dp)
                            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                            .then(
                                if (viewerMode == ViewerMode.EDIT && !isEditing) {
                                    Modifier.clickable { columnMenuCol = col }
                                } else {
                                    Modifier
                                }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = XlsxEngine.colIndexToLetter(col),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                        DropdownMenu(
                            expanded = columnMenuCol == col,
                            onDismissRequest = { columnMenuCol = null }
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.excel_col_add_left)) },
                                onClick = {
                                    columnMenuCol = null
                                    onAddColumn(safeSheetIndex, col - 1)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.excel_col_add_right)) },
                                onClick = {
                                    columnMenuCol = null
                                    onAddColumn(safeSheetIndex, col)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.excel_sort_asc)) },
                                onClick = {
                                    columnMenuCol = null
                                    onSortColumn(safeSheetIndex, col, true)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.excel_sort_desc)) },
                                onClick = {
                                    columnMenuCol = null
                                    onSortColumn(safeSheetIndex, col, false)
                                }
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = stringResource(R.string.btn_delete_col),
                                        color = MaterialTheme.colorScheme.error
                                    )
                                },
                                onClick = {
                                    columnMenuCol = null
                                    onDeleteColumn(safeSheetIndex, col)
                                }
                            )
                        }
                    }
                }
            }
        }

        // Scrollable Rows (row numbers pinned on left, cells horizontally synced with column header)
        LazyColumn(
            state = rowListState,
            contentPadding = PaddingValues(bottom = 16.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerLowest)
        ) {
            items(activeSheet.maxRow, key = { it + 1 }) { idx ->
                val rowNum = idx + 1
                Row(modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .width(rowHeaderWidth)
                            .height(cellHeight)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                            .then(
                                if (viewerMode == ViewerMode.EDIT && !isEditing) {
                                    Modifier.clickable { rowMenuRow = rowNum }
                                } else {
                                    Modifier
                                }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "$rowNum",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        DropdownMenu(
                            expanded = rowMenuRow == rowNum,
                            onDismissRequest = { rowMenuRow = null }
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.excel_row_add_above)) },
                                onClick = {
                                    rowMenuRow = null
                                    onAddRow(safeSheetIndex, rowNum - 1)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.excel_row_add_below)) },
                                onClick = {
                                    rowMenuRow = null
                                    onAddRow(safeSheetIndex, rowNum)
                                }
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = stringResource(R.string.btn_delete_row),
                                        color = MaterialTheme.colorScheme.error
                                    )
                                },
                                onClick = {
                                    rowMenuRow = null
                                    onDeleteRow(safeSheetIndex, rowNum)
                                }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(hScroll)
                    ) {
                        for (col in 0 until activeSheet.maxCol) {
                            val cell = activeSheet.cells[rowNum to col]
                            val isSelected = selectedCoord?.row == rowNum && selectedCoord?.col == col
                            val isSearchMatch = highlightedCell?.first == rowNum && highlightedCell.second == col
                            val bgColor = when {
                                isSearchMatch -> Color(0xFFFFC107).copy(alpha = 0.35f)
                                isSelected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                rowNum == 1 -> MaterialTheme.colorScheme.surfaceContainerLow
                                else -> MaterialTheme.colorScheme.surfaceContainerLowest
                            }
                            val borderColor = when {
                                isSearchMatch -> Color(0xFFFF8F00)
                                isSelected -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.outlineVariant
                            }

                            Box(
                                modifier = Modifier
                                    .width(cellWidth)
                                    .height(cellHeight)
                                    .background(bgColor)
                                    .border(if (isSelected || isSearchMatch) 1.5.dp else 0.5.dp, borderColor)
                                    .clickable {
                                        val coord = SelectedCellCoord(rowNum, col)
                                        val alreadySelected = selectedCoord == coord
                                        if (!alreadySelected) {
                                            commitPendingFormulaBarIfDirty()
                                            selectedCoord = coord
                                        } else if (viewerMode == ViewerMode.EDIT && !isEditing) {
                                            editingInitialDraft = formulaBarInput
                                            editingCoord = coord
                                        }
                                    }
                                    .padding(horizontal = 8.dp),
                                contentAlignment = when (cell?.horizontalAlign) {
                                    "center" -> Alignment.Center
                                    "right" -> Alignment.CenterEnd
                                    "left" -> Alignment.CenterStart
                                    else -> if (cell?.isNumeric == true) Alignment.CenterEnd else Alignment.CenterStart
                                }
                            ) {
                                Text(
                                    text = cell?.value ?: "",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = when {
                                        cell?.isBold == true -> FontWeight.Bold
                                        rowNum == 1 -> FontWeight.SemiBold
                                        else -> FontWeight.Normal
                                    },
                                    fontStyle = if (cell?.isItalic == true) FontStyle.Italic else FontStyle.Normal,
                                    textAlign = when (cell?.horizontalAlign) {
                                        "center" -> TextAlign.Center
                                        "right" -> TextAlign.End
                                        "left" -> TextAlign.Start
                                        else -> if (cell?.isNumeric == true) TextAlign.End else TextAlign.Start
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    editingCoord?.let { coord ->
        val existing = activeSheet.cells[coord.row to coord.col]
        val initialText = editingInitialDraft ?: existing?.formula?.let { "=$it" } ?: existing?.value ?: ""
        var input by remember(coord, safeSheetIndex, editingInitialDraft) { mutableStateOf(initialText) }
        val initialFormat = ExcelCellFormat(
            isBold = existing?.isBold ?: false,
            isItalic = existing?.isItalic ?: false,
            horizontalAlign = existing?.horizontalAlign
        )
        var cellFormat by remember(coord, safeSheetIndex) { mutableStateOf(initialFormat) }
        val sourceText = existing?.formula?.let { "=$it" } ?: existing?.value ?: ""
        val focusRequester = remember(coord, safeSheetIndex) { FocusRequester() }
        val ref = XlsxEngine.makeCellRef(coord.row, coord.col)

        LaunchedEffect(coord, safeSheetIndex) {
            try { focusRequester.requestFocus() } catch (_: Exception) {}
        }

        val closeDialog = {
            editingCoord = null
            editingInitialDraft = null
        }

        AlertDialog(
            onDismissRequest = closeDialog,
            title = { Text(stringResource(R.string.dialog_edit_cell_title, ref)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        label = { Text(stringResource(R.string.label_cell_value_or_formula)) },
                        singleLine = false,
                        maxLines = 4,
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester)
                    )

                    Text(
                        text = stringResource(R.string.label_cell_format),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = cellFormat.isBold,
                            onClick = { cellFormat = cellFormat.copy(isBold = !cellFormat.isBold) },
                            label = { Text(stringResource(R.string.style_bold), fontWeight = FontWeight.Bold) }
                        )
                        FilterChip(
                            selected = cellFormat.isItalic,
                            onClick = { cellFormat = cellFormat.copy(isItalic = !cellFormat.isItalic) },
                            label = { Text(stringResource(R.string.style_italic), fontStyle = FontStyle.Italic) }
                        )
                    }
                    CompactHorizontalAlignRow(
                        selectedAlign = cellFormat.horizontalAlign,
                        onAlignSelected = { cellFormat = cellFormat.copy(horizontalAlign = it) },
                        allowDeselect = true
                    )

                    Text(
                        text = stringResource(R.string.label_row_col_actions),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                editingCoord = null
                                onAddRow(safeSheetIndex, coord.row)
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.btn_add_row), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = {
                                editingCoord = null
                                onDeleteRow(safeSheetIndex, coord.row)
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.btn_delete_row), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                editingCoord = null
                                onAddColumn(safeSheetIndex, coord.col)
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.btn_add_col), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = {
                                editingCoord = null
                                onDeleteColumn(safeSheetIndex, coord.col)
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.btn_delete_col), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        closeDialog()
                        val newValue = input.takeIf { it != sourceText }
                        val newFormat = cellFormat.takeIf { it != initialFormat }
                        if (newValue != null || newFormat != null) {
                            onEditCell(safeSheetIndex, coord.row, coord.col, newValue, newFormat)
                        }
                    }
                ) {
                    Text(stringResource(R.string.action_save))
                }
            },
            dismissButton = {
                Row {
                    if (existing != null) {
                        TextButton(
                            onClick = {
                                closeDialog()
                                onUpdateCell(safeSheetIndex, coord.row, coord.col, "")
                            },
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                        ) {
                            Text(stringResource(R.string.action_clear))
                        }
                    }
                    TextButton(onClick = closeDialog) {
                        Text(stringResource(R.string.action_cancel))
                    }
                }
            }
        )
    }
}
