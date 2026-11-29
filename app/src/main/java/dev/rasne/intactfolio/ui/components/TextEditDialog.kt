package dev.rasne.intactfolio.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import dev.rasne.intactfolio.R
import dev.rasne.intactfolio.model.PdfTextBlock

@Composable
fun TextEditDialog(
    block: PdfTextBlock,
    onDismiss: () -> Unit,
    onSaveEdit: (
        newText: String,
        isRemoved: Boolean,
        isBold: Boolean,
        isItalic: Boolean,
        isUnderline: Boolean,
        colorRgb: Int,
        fontSizeOverride: Float?,
        horizontalAlign: String?
    ) -> Unit
) {
    var fieldValue by remember(block.id) {
        mutableStateOf(TextFieldValue(block.text, TextRange(block.text.length)))
    }
    val editedText = fieldValue.text
    var isBold by remember(block.id) { mutableStateOf(block.isBold) }
    var isItalic by remember(block.id) { mutableStateOf(block.isItalic) }
    var isUnderline by remember(block.id) { mutableStateOf(block.isUnderline) }
    var colorRgb by remember(block.id) { mutableIntStateOf(block.colorRgb) }
    var horizontalAlign by remember(block.id) { mutableStateOf<String?>(null) }
    val initialFontSize = remember(block.id) { block.fontSize.takeIf { it > 0f } ?: 12f }
    var fontSize by remember(block.id) { mutableFloatStateOf(initialFontSize) }
    var showDeleteConfirmation by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }

    val hasAnyChange = editedText != block.text ||
        isBold != block.isBold ||
        isItalic != block.isItalic ||
        isUnderline != block.isUnderline ||
        colorRgb != block.colorRgb ||
        horizontalAlign != null ||
        kotlin.math.abs(fontSize - initialFontSize) >= 0.5f

    LaunchedEffect(block.id) {
        try { focusRequester.requestFocus() } catch (_: Exception) {}
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = stringResource(R.string.dialog_edit_text_title),
                        style = MaterialTheme.typography.titleMedium
                    )
                }

                Text(
                    text = stringResource(R.string.label_current_text),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 88.dp)
                        .verticalScroll(rememberScrollState())
                        .background(
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            RoundedCornerShape(8.dp)
                        )
                        .padding(10.dp)
                ) {
                    Text(
                        text = block.text,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }

                OutlinedTextField(
                    value = fieldValue,
                    onValueChange = { newValue ->
                        val cleaned = newValue.text.replace('\n', ' ').replace('\r', ' ')
                        fieldValue = if (cleaned == newValue.text) newValue else newValue.copy(text = cleaned)
                    },
                    label = { Text(stringResource(R.string.label_new_text)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester),
                    singleLine = false,
                    maxLines = 4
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

                CompactHorizontalAlignRow(
                    selectedAlign = horizontalAlign,
                    onAlignSelected = { horizontalAlign = it },
                    allowDeselect = true
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.label_font_size),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val decreaseLabel = stringResource(R.string.cd_decrease_font_size)
                        val increaseLabel = stringResource(R.string.cd_increase_font_size)
                        OutlinedButton(
                            onClick = { fontSize = (fontSize - 1f).coerceAtLeast(6f) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier
                                .defaultMinSize(minWidth = 38.dp, minHeight = 32.dp)
                                .height(32.dp)
                                .semantics { contentDescription = decreaseLabel }
                        ) { Text("-") }
                        Text(
                            text = stringResource(R.string.unit_pt, fontSize.toInt()),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                        OutlinedButton(
                            onClick = { fontSize = (fontSize + 1f).coerceAtMost(48f) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier
                                .defaultMinSize(minWidth = 38.dp, minHeight = 32.dp)
                                .height(32.dp)
                                .semantics { contentDescription = increaseLabel }
                        ) { Text("+") }
                    }
                }

                Text(
                    text = stringResource(R.string.hint_edit_pdf_direct),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = { showDeleteConfirmation = true },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.action_delete), maxLines = 1, softWrap = false)
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        TextButton(
                            onClick = onDismiss,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                        ) {
                            Text(stringResource(R.string.action_cancel), maxLines = 1, softWrap = false)
                        }
                        Button(
                            enabled = hasAnyChange,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            onClick = {
                                if (editedText.isBlank()) {
                                    showDeleteConfirmation = true
                                } else {
                                    val sizeOverride = if (kotlin.math.abs(fontSize - initialFontSize) >= 0.5f) {
                                        fontSize
                                    } else null
                                    onSaveEdit(
                                        editedText,
                                        false,
                                        isBold,
                                        isItalic,
                                        isUnderline,
                                        colorRgb,
                                        sizeOverride,
                                        horizontalAlign
                                    )
                                }
                            }
                        ) {
                            Text(stringResource(R.string.action_apply), maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }

    if (showDeleteConfirmation) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirmation = false },
            icon = { Icon(Icons.Default.Delete, contentDescription = null) },
            title = { Text(stringResource(R.string.dialog_delete_text_title)) },
            text = { Text(stringResource(R.string.dialog_delete_text_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirmation = false
                        onSaveEdit("", true, false, false, false, 0x000000, null, null)
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirmation = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}
