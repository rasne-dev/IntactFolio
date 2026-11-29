package dev.rasne.intactfolio.model

import android.graphics.RectF

data class PdfTextBlock(
    val id: String,
    val text: String,
    val pageIndex: Int,
    /**
     * Normalized coordinates (0.0f .. 1.0f) relative to the PDF page width and height
     */
    val normalizedBounds: RectF,
    /**
     * Exact points in PDF space
     */
    val pdfBounds: RectF,
    val fontSize: Float,
    val baselineY: Float = 0f,
    val isBold: Boolean = false,
    val isItalic: Boolean = false,
    val colorRgb: Int = 0x000000,
    val isUnderline: Boolean = false
)

data class TextEditOperation(
    val targetBlock: PdfTextBlock,
    val newText: String, // Empty string means "Remove / Redact"
    val isRemoved: Boolean = false,
    val isBold: Boolean = false,
    val isItalic: Boolean = false,
    val colorRgb: Int = 0x000000,
    val fontSizeOverride: Float? = null,
    val isUnderline: Boolean = false,
    val horizontalAlign: String? = null
)

sealed class PdfLoadState {
    data object Idle : PdfLoadState()
    data object Loading : PdfLoadState()
    data class Success(
        val pageCount: Int,
        val title: String,
        val documentType: DocumentType = DocumentType.PDF
    ) : PdfLoadState()
    data class Error(val message: String) : PdfLoadState()
}

enum class ViewerMode {
    VIEW,
    EDIT
}

enum class GuideKind {
    CENTER,
    EDGE,
    MARGIN
}

data class AlignmentGuide(
    val isVertical: Boolean,
    val position: Float,
    val label: String? = null,
    val kind: GuideKind = GuideKind.CENTER
)

data class SpacingGuide(
    val isVertical: Boolean,
    val axisPosition: Float,
    val start: Float,
    val end: Float,
    val label: String? = null
)

data class SearchMatch(
    val pageIndex: Int,
    val itemId: String,
    val preview: String,
    val sheetIndex: Int = 0,
    val row: Int = 0,
    val col: Int = 0
)

