package dev.rasne.intactfolio.model

enum class DocumentType(
    val displayName: String,
    val extension: String,
    val mimeType: String
) {
    PDF(
        displayName = "PDF",
        extension = "pdf",
        mimeType = "application/pdf"
    ),
    DOCX(
        displayName = "DOCX",
        extension = "docx",
        mimeType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    ),
    XLSX(
        displayName = "XLSX",
        extension = "xlsx",
        mimeType = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    );

    companion object {
        val supportedMimeTypes: Array<String> = arrayOf(
            PDF.mimeType,
            DOCX.mimeType,
            XLSX.mimeType
        )
    }
}

data class WordImage(
    val id: String,
    val relId: String,
    val entryPath: String,
    val bytes: ByteArray,
    val widthPt: Float? = null,
    val heightPt: Float? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WordImage) return false
        return id == other.id &&
            relId == other.relId &&
            entryPath == other.entryPath &&
            widthPt == other.widthPt &&
            heightPt == other.heightPt &&
            bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + relId.hashCode()
        result = 31 * result + entryPath.hashCode()
        result = 31 * result + bytes.contentHashCode()
        result = 31 * result + (widthPt?.hashCode() ?: 0)
        result = 31 * result + (heightPt?.hashCode() ?: 0)
        return result
    }
}

sealed interface WordElement {
    val id: String
    val bodyIndex: Int

    data class WordParagraph(
        override val id: String,
        override val bodyIndex: Int,
        val text: String,
        val styleId: String? = null,
        val isBold: Boolean = false,
        val isHeading: Boolean = false,
        val headingLevel: Int = 0,
        val alignment: String? = null,
        val startsNewPage: Boolean = false,
        val hasPageBreakAfter: Boolean = false,
        val isItalic: Boolean = false,
        val isUnderline: Boolean = false,
        val colorHex: String? = null,
        val images: List<WordImage> = emptyList()
    ) : WordElement

    data class WordTable(
        override val id: String,
        override val bodyIndex: Int,
        val rows: List<WordTableRow>
    ) : WordElement
}

data class WordTableRow(
    val rowIndex: Int,
    val cells: List<WordTableCell>
)

data class WordTableCell(
    val rowIndex: Int,
    val colIndex: Int,
    val text: String,
    val images: List<WordImage> = emptyList()
)

data class WordPageSetup(
    val widthPt: Float = 595.3f,
    val heightPt: Float = 841.9f,
    val marginTopPt: Float = 72f,
    val marginBottomPt: Float = 72f,
    val marginLeftPt: Float = 72f,
    val marginRightPt: Float = 72f
)

data class WordPage(
    val pageNumber: Int,
    val elements: List<WordElement>
)

data class WordDocumentData(
    val elements: List<WordElement>,
    val pageSetup: WordPageSetup = WordPageSetup(),
    val pages: List<WordPage> = emptyList()
)

data class ExcelCell(
    val row: Int,
    val col: Int,
    val ref: String,
    val value: String,
    val formula: String? = null,
    val isNumeric: Boolean = false,
    val isBold: Boolean = false,
    val isItalic: Boolean = false,
    /** "left", "center", "right" or null for Excel's default (text left, numbers right). */
    val horizontalAlign: String? = null
)

data class ExcelCellFormat(
    val isBold: Boolean,
    val isItalic: Boolean,
    val horizontalAlign: String?
)

data class ExcelSheet(
    val index: Int,
    val name: String,
    val entryPath: String,
    val maxRow: Int,
    val maxCol: Int,
    val cells: Map<Pair<Int, Int>, ExcelCell>
)

data class ExcelWorkbookData(
    val sheets: List<ExcelSheet>
)
