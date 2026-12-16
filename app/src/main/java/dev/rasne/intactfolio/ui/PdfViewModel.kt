package dev.rasne.intactfolio.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.rasne.intactfolio.R
import dev.rasne.intactfolio.core.AppPreferences
import dev.rasne.intactfolio.core.DocumentPrintHelper
import dev.rasne.intactfolio.core.DocxEngine
import dev.rasne.intactfolio.core.PdfEngine
import dev.rasne.intactfolio.core.XlsxEngine
import dev.rasne.intactfolio.model.DocumentType
import dev.rasne.intactfolio.model.ExcelCellFormat
import dev.rasne.intactfolio.model.ExcelWorkbookData
import dev.rasne.intactfolio.model.PdfLoadState
import dev.rasne.intactfolio.model.PdfTextBlock
import dev.rasne.intactfolio.model.SearchMatch
import dev.rasne.intactfolio.model.TextEditOperation
import dev.rasne.intactfolio.model.ViewerMode
import dev.rasne.intactfolio.model.WordDocumentData
import dev.rasne.intactfolio.model.WordElement
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipFile

/** Shown while a password-protected PDF waits for its open password. */
data class PdfPasswordPrompt(val wrongPassword: Boolean = false, val checking: Boolean = false)

private data class PendingPasswordOpen(
    val file: File,
    val title: String,
    val generation: Long,
    val initialMode: ViewerMode
)

private data class UndoSnapshot(
    val file: File,
    val blocksMap: Map<Int, List<PdfTextBlock>>,
    val revision: Long = 0L,
    val activeSheetIndex: Int = 0
)

class PdfViewModel(application: Application) : AndroidViewModel(application) {

    private companion object {
        const val MAX_UNDO_STEPS = 20
        const val MAX_UNDO_BYTES = 256L * 1024L * 1024L
        const val MAX_CACHED_PAGES = 5
        const val LOG_TAG = "IntactFolio"
    }

    private val engine = PdfEngine(application)
    private val docxEngine = DocxEngine()
    private val xlsxEngine = XlsxEngine()

    private val _loadState = MutableStateFlow<PdfLoadState>(PdfLoadState.Idle)
    val loadState: StateFlow<PdfLoadState> = _loadState.asStateFlow()

    private val _documentType = MutableStateFlow(DocumentType.PDF)
    val documentType: StateFlow<DocumentType> = _documentType.asStateFlow()

    private val _documentSessionId = MutableStateFlow(0L)
    val documentSessionId: StateFlow<Long> = _documentSessionId.asStateFlow()

    private val _viewerMode = MutableStateFlow(ViewerMode.VIEW)
    val viewerMode: StateFlow<ViewerMode> = _viewerMode.asStateFlow()

    private val _currentPage = MutableStateFlow(0)
    val currentPage: StateFlow<Int> = _currentPage.asStateFlow()

    private val _totalPages = MutableStateFlow(0)
    val totalPages: StateFlow<Int> = _totalPages.asStateFlow()

    private val _pageBitmap = MutableStateFlow<Bitmap?>(null)
    val pageBitmap: StateFlow<Bitmap?> = _pageBitmap.asStateFlow()

    private val _textBlocks = MutableStateFlow<List<PdfTextBlock>>(emptyList())
    val textBlocks: StateFlow<List<PdfTextBlock>> = _textBlocks.asStateFlow()

    private val _pageBitmaps = MutableStateFlow<Map<Int, Bitmap>>(emptyMap())
    val pageBitmaps: StateFlow<Map<Int, Bitmap>> = _pageBitmaps.asStateFlow()

    private val _pageBlocksMap = MutableStateFlow<Map<Int, List<PdfTextBlock>>>(emptyMap())
    val pageBlocksMap: StateFlow<Map<Int, List<PdfTextBlock>>> = _pageBlocksMap.asStateFlow()

    private val _pageAspectRatios = MutableStateFlow<Map<Int, Float>>(emptyMap())
    val pageAspectRatios: StateFlow<Map<Int, Float>> = _pageAspectRatios.asStateFlow()

    private val _pdfScrollRequest = MutableStateFlow<Pair<Int, Long>?>(null)
    val pdfScrollRequest: StateFlow<Pair<Int, Long>?> = _pdfScrollRequest.asStateFlow()

    private val _isSearchOpen = MutableStateFlow(false)
    val isSearchOpen: StateFlow<Boolean> = _isSearchOpen.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _searchMatches = MutableStateFlow<List<SearchMatch>>(emptyList())
    val searchMatches: StateFlow<List<SearchMatch>> = _searchMatches.asStateFlow()

    private val _activeSearchIndex = MutableStateFlow(-1)
    val activeSearchIndex: StateFlow<Int> = _activeSearchIndex.asStateFlow()

    private val _activeSearchMatch = MutableStateFlow<SearchMatch?>(null)
    val activeSearchMatch: StateFlow<SearchMatch?> = _activeSearchMatch.asStateFlow()

    private val _selectedBlock = MutableStateFlow<PdfTextBlock?>(null)
    val selectedBlock: StateFlow<PdfTextBlock?> = _selectedBlock.asStateFlow()

    private val _wordDocument = MutableStateFlow<WordDocumentData?>(null)
    val wordDocument: StateFlow<WordDocumentData?> = _wordDocument.asStateFlow()

    private val _wordScrollRequest = MutableStateFlow<Pair<Int, Long>?>(null)
    val wordScrollRequest: StateFlow<Pair<Int, Long>?> = _wordScrollRequest.asStateFlow()

    private val _excelWorkbook = MutableStateFlow<ExcelWorkbookData?>(null)
    val excelWorkbook: StateFlow<ExcelWorkbookData?> = _excelWorkbook.asStateFlow()

    private val _activeSheetIndex = MutableStateFlow(0)
    val activeSheetIndex: StateFlow<Int> = _activeSheetIndex.asStateFlow()

    private val _canUndo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()

    private val _editCount = MutableStateFlow(0)
    val editCount: StateFlow<Int> = _editCount.asStateFlow()

    private val _isSaving = MutableStateFlow(false)
    val isSaving: StateFlow<Boolean> = _isSaving.asStateFlow()

    private val _isPageLoading = MutableStateFlow(false)
    val isPageLoading: StateFlow<Boolean> = _isPageLoading.asStateFlow()

    private val _isEditing = MutableStateFlow(false)
    val isEditing: StateFlow<Boolean> = _isEditing.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _statusUndoable = MutableStateFlow(false)
    val statusUndoable: StateFlow<Boolean> = _statusUndoable.asStateFlow()

    private val _pendingIncomingUri = MutableStateFlow<Uri?>(null)
    val pendingIncomingUri: StateFlow<Uri?> = _pendingIncomingUri.asStateFlow()

    private val _passwordPrompt = MutableStateFlow<PdfPasswordPrompt?>(null)
    val passwordPrompt: StateFlow<PdfPasswordPrompt?> = _passwordPrompt.asStateFlow()

    private var pendingPasswordOpen: PendingPasswordOpen? = null

    // Kept in memory only: the working copy is decrypted, saved/shared copies are re-protected with it.
    private var documentPassword: String? = null

    private var revisionCounter = 0L
    private val _revision = MutableStateFlow(0L)
    private val _savedRevision = MutableStateFlow(0L)
    val hasUnsavedChanges: StateFlow<Boolean> =
        combine(_revision, _savedRevision) { current, saved -> current != saved }
            .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private var workingFile: File? = null
    private var documentTitle: String = ""
    private var documentGeneration = 0L
    private var searchJob: Job? = null
    private val undoHistory = mutableListOf<UndoSnapshot>()
    private val pageBlocksCache = mutableMapOf<Int, MutableList<PdfTextBlock>>()
    private val renderedPagesCache = LinkedHashMap<Int, Bitmap>(MAX_CACHED_PAGES + 1, 0.75f, true)
    private val inFlightPages = mutableSetOf<Int>()

    private fun resetSearch() {
        searchJob?.cancel()
        searchJob = null
        _isSearchOpen.value = false
        _searchQuery.value = ""
        _searchMatches.value = emptyList()
        _activeSearchIndex.value = -1
        _activeSearchMatch.value = null
    }

    private fun resetPdfCaches() {
        pageBlocksCache.clear()
        renderedPagesCache.clear()
        inFlightPages.clear()
        _pageBitmap.value = null
        _textBlocks.value = emptyList()
        _pageBitmaps.value = emptyMap()
        _pageBlocksMap.value = emptyMap()
        _pageAspectRatios.value = emptyMap()
        _pdfScrollRequest.value = null
    }

    private fun putRenderedPage(pageIndex: Int, bitmap: Bitmap) {
        renderedPagesCache[pageIndex] = bitmap
        while (renderedPagesCache.size > MAX_CACHED_PAGES) {
            val eldestKey = renderedPagesCache.keys.firstOrNull() ?: break
            renderedPagesCache.remove(eldestKey)
        }
        _pageBitmaps.value = renderedPagesCache.toMap()
    }

    private fun publishBlocksMap() {
        _pageBlocksMap.value = pageBlocksCache.mapValues { (_, list) -> list.toList() }
    }

    private fun str(@StringRes id: Int, vararg args: Any): String {
        val localizedContext = AppPreferences.wrapContext(getApplication())
        return if (args.isEmpty()) localizedContext.getString(id) else localizedContext.getString(id, *args)
    }

    /** Logs the technical cause and returns only the plain, user-facing message. */
    private fun errorText(@StringRes id: Int, cause: Throwable): String {
        Log.w(LOG_TAG, "Operation failed", cause)
        return str(id)
    }

    private fun postStatus(message: String, undoable: Boolean = false) {
        _statusUndoable.value = undoable
        _statusMessage.value = message
    }

    private fun resetRevisions() {
        revisionCounter = 0L
        _revision.value = 0L
        _savedRevision.value = 0L
    }

    private fun markModified() {
        _revision.value = ++revisionCounter
        _editCount.value = _editCount.value + 1
        _canUndo.value = undoHistory.isNotEmpty()
    }

    fun toggleViewerMode() {
        _viewerMode.value = if (_viewerMode.value == ViewerMode.VIEW) ViewerMode.EDIT else ViewerMode.VIEW
    }

    fun handleExternalFileUri(uri: Uri) {
        if (_loadState.value is PdfLoadState.Success && hasUnsavedChanges.value) {
            _pendingIncomingUri.value = uri
        } else {
            openFromUri(uri)
        }
    }

    fun clearPendingIncomingUri() {
        _pendingIncomingUri.value = null
    }

    fun createBlankDocument(docType: DocumentType) {
        val generation = ++documentGeneration
        resetPasswordState()
        viewModelScope.launch {
            _loadState.value = PdfLoadState.Loading
            try {
                val cacheDir = getApplication<Application>().cacheDir
                val blankFile = File(cacheDir, "blank_${System.currentTimeMillis()}.${docType.extension}")
                val title = when (docType) {
                    DocumentType.PDF -> {
                        engine.createBlankPdf(blankFile)
                        str(R.string.new_pdf_title)
                    }
                    DocumentType.DOCX -> {
                        withContext(Dispatchers.IO) { docxEngine.createBlankDocx(blankFile) }
                        str(R.string.new_docx_title)
                    }
                    DocumentType.XLSX -> {
                        val sheetName = str(R.string.sheet_fallback_name, 1)
                        withContext(Dispatchers.IO) { xlsxEngine.createBlankXlsx(blankFile, sheetName) }
                        str(R.string.new_xlsx_title)
                    }
                }
                openFile(blankFile, title, docType, generation, startInEditMode = true)
            } catch (e: Exception) {
                if (generation == documentGeneration) {
                    _loadState.value = PdfLoadState.Error(errorText(R.string.err_create_blank, e))
                }
            }
        }
    }

    fun openFromUri(uri: Uri) {
        val generation = ++documentGeneration
        resetPasswordState()
        viewModelScope.launch {
            _loadState.value = PdfLoadState.Loading
            var tempFile: File? = null
            try {
                val context = getApplication<Application>()
                val target = File(context.cacheDir, "opened_doc_${System.currentTimeMillis()}.tmp")
                tempFile = target

                val copiedBytes = withContext(Dispatchers.IO) {
                    val input = context.contentResolver.openInputStream(uri) ?: return@withContext -1L
                    input.use { i ->
                        FileOutputStream(target).use { o ->
                            i.copyTo(o)
                        }
                    }
                }

                if (generation != documentGeneration) {
                    target.delete()
                    return@launch
                }
                if (copiedBytes < 0L) {
                    target.delete()
                    _loadState.value = PdfLoadState.Error(str(R.string.err_file_unreadable))
                    return@launch
                }
                if (copiedBytes == 0L) {
                    target.delete()
                    _loadState.value = PdfLoadState.Error(str(R.string.err_file_empty))
                    return@launch
                }

                val rawFileName = withContext(Dispatchers.IO) { resolveFileNameWithExtension(uri) }
                val detectedType = withContext(Dispatchers.IO) { detectDocumentType(uri, target, rawFileName) }
                if (generation != documentGeneration) {
                    target.delete()
                    return@launch
                }
                if (detectedType == null) {
                    target.delete()
                    _loadState.value = PdfLoadState.Error(str(R.string.err_unsupported_format))
                    return@launch
                }

                val displayTitle = rawFileName.substringBeforeLast('.', rawFileName)
                    .ifBlank { str(R.string.default_doc_name) }
                openFile(target, displayTitle, detectedType, generation)
            } catch (e: Exception) {
                try { tempFile?.delete() } catch (_: Exception) {}
                if (generation == documentGeneration) {
                    _loadState.value = PdfLoadState.Error(friendlyOpenError(e))
                }
            }
        }
    }

    private fun resolveFileNameWithExtension(uri: Uri): String {
        try {
            getApplication<Application>().contentResolver
                .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (index >= 0) {
                            val name = cursor.getString(index)
                            if (!name.isNullOrBlank()) return name
                        }
                    }
                }
        } catch (_: Exception) {
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: str(R.string.default_doc_name)
    }

    private fun detectDocumentType(uri: Uri, file: File, fileName: String): DocumentType? {
        val mime = try {
            getApplication<Application>().contentResolver.getType(uri)?.lowercase()
        } catch (_: Exception) {
            null
        }
        when (mime) {
            DocumentType.PDF.mimeType -> return DocumentType.PDF
            DocumentType.DOCX.mimeType -> return DocumentType.DOCX
            DocumentType.XLSX.mimeType -> return DocumentType.XLSX
        }

        val ext = fileName.substringAfterLast('.', "").lowercase()
        when (ext) {
            "pdf" -> return DocumentType.PDF
            "docx" -> return DocumentType.DOCX
            "xlsx" -> return DocumentType.XLSX
        }

        return try {
            val header = ByteArray(5)
            val read = file.inputStream().use { it.read(header) }
            if (read >= 4 && header[0] == '%'.code.toByte() && header[1] == 'P'.code.toByte() &&
                header[2] == 'D'.code.toByte() && header[3] == 'F'.code.toByte()
            ) {
                DocumentType.PDF
            } else if (read >= 2 && header[0] == 'P'.code.toByte() && header[1] == 'K'.code.toByte()) {
                ZipFile(file).use { zip ->
                    val entryNames = mutableSetOf<String>()
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        entryNames.add(entries.nextElement().name.lowercase())
                    }
                    when {
                        "word/document.xml" in entryNames -> DocumentType.DOCX
                        "xl/workbook.xml" in entryNames -> DocumentType.XLSX
                        else -> null
                    }
                }
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun friendlyOpenError(e: Exception): String = when (e) {
        is com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException ->
            str(R.string.err_password_protected)
        is SecurityException -> {
            val msg = (e.message ?: "").lowercase()
            if (msg.contains("password") || msg.contains("encrypt") || msg.contains("protected")) {
                str(R.string.err_password_protected)
            } else {
                str(R.string.err_file_not_found)
            }
        }
        is java.io.FileNotFoundException -> str(R.string.err_file_not_found)
        is java.io.IOException -> str(R.string.err_file_corrupt)
        else -> errorText(R.string.err_open_generic, e)
    }

    private suspend fun openFile(
        sourceFile: File,
        title: String,
        docType: DocumentType,
        generation: Long,
        startInEditMode: Boolean = false
    ) {
        if (generation != documentGeneration) {
            withContext(Dispatchers.IO) { sourceFile.delete() }
            return
        }
        val context = getApplication<Application>()
        val workFile = File(context.cacheDir, "intact_work_${System.currentTimeMillis()}.${docType.extension}")
        withContext(Dispatchers.IO) {
            sourceFile.copyTo(workFile, overwrite = true)
            sourceFile.delete()
        }
        if (generation != documentGeneration) {
            workFile.delete()
            return
        }
        val previousWorkFile = workingFile
        workingFile = workFile
        documentTitle = title

        engine.close()
        clearUndoHistory()
        resetRevisions()
        resetSearch()
        resetPasswordState()
        _selectedBlock.value = null
        resetPdfCaches()
        _wordDocument.value = null
        _wordScrollRequest.value = null
        _excelWorkbook.value = null
        _activeSheetIndex.value = 0
        _documentType.value = docType
        _documentSessionId.value = generation

        if (previousWorkFile != null && previousWorkFile != workFile) {
            withContext(Dispatchers.IO) { previousWorkFile.delete() }
        }

        val initialMode = if (startInEditMode) ViewerMode.EDIT else ViewerMode.VIEW

        when (docType) {
            DocumentType.PDF -> {
                val count = try {
                    engine.openFile(workFile)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // PdfRenderer cannot open encrypted files; ask for the password instead of failing.
                    if (generation == documentGeneration && engine.requiresPassword(workFile)) {
                        if (generation != documentGeneration) return
                        pendingPasswordOpen = PendingPasswordOpen(workFile, title, generation, initialMode)
                        _passwordPrompt.value = PdfPasswordPrompt()
                        return
                    }
                    throw e
                }
                finishOpeningPdf(count, title, generation, initialMode)
            }
            DocumentType.DOCX -> {
                val docData = withContext(Dispatchers.IO) { docxEngine.parse(workFile) }
                if (generation != documentGeneration) return
                val pageCount = docData.pages.size.coerceAtLeast(1)
                _wordDocument.value = docData
                _totalPages.value = pageCount
                _currentPage.value = 0
                _editCount.value = 0
                _viewerMode.value = initialMode
                _loadState.value = PdfLoadState.Success(pageCount, title, DocumentType.DOCX)
            }
            DocumentType.XLSX -> {
                val workbookData = withContext(Dispatchers.IO) { xlsxEngine.parse(workFile) }
                if (generation != documentGeneration) return
                _excelWorkbook.value = workbookData
                _activeSheetIndex.value = 0
                _totalPages.value = workbookData.sheets.size
                _currentPage.value = 0
                _editCount.value = 0
                _viewerMode.value = initialMode
                _loadState.value = PdfLoadState.Success(workbookData.sheets.size, title, DocumentType.XLSX)
            }
        }
    }

    private suspend fun finishOpeningPdf(count: Int, title: String, generation: Long, initialMode: ViewerMode) {
        if (generation != documentGeneration) return
        if (count == 0) {
            _loadState.value = PdfLoadState.Error(str(R.string.err_pdf_no_pages))
            return
        }
        val ratios = engine.getPageAspectRatios()
        if (generation != documentGeneration) return
        _pageAspectRatios.value = ratios
        _totalPages.value = count
        _currentPage.value = 0
        _editCount.value = 0
        _viewerMode.value = initialMode
        _loadState.value = PdfLoadState.Success(count, title, DocumentType.PDF)
        ensurePdfPageLoaded(0)
        if (count > 1) ensurePdfPageLoaded(1)
    }

    fun submitPdfPassword(password: String) {
        val pending = pendingPasswordOpen ?: return
        if (pending.generation != documentGeneration || _passwordPrompt.value?.checking == true) return
        _passwordPrompt.value = PdfPasswordPrompt(checking = true)
        viewModelScope.launch {
            val unlocked = try {
                engine.decryptInPlace(pending.file, password)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(LOG_TAG, "Decrypt failed", e)
                null
            }
            if (pending.generation != documentGeneration) return@launch
            when (unlocked) {
                false -> _passwordPrompt.value = PdfPasswordPrompt(wrongPassword = true)
                null -> {
                    resetPasswordState()
                    _loadState.value = PdfLoadState.Error(str(R.string.err_file_corrupt))
                }
                true -> {
                    pendingPasswordOpen = null
                    _passwordPrompt.value = null
                    documentPassword = password
                    try {
                        val count = engine.openFile(pending.file)
                        finishOpeningPdf(count, pending.title, pending.generation, pending.initialMode)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (pending.generation == documentGeneration) {
                            _loadState.value = PdfLoadState.Error(friendlyOpenError(e))
                        }
                    }
                }
            }
        }
    }

    fun cancelPdfPassword() {
        if (pendingPasswordOpen == null) return
        closeDocument()
    }

    private fun resetPasswordState() {
        pendingPasswordOpen = null
        _passwordPrompt.value = null
        documentPassword = null
    }

    /** Copies the working file to [output], re-applying the original password for protected PDFs. */
    private fun writeDocumentTo(source: File, output: java.io.OutputStream) {
        val password = documentPassword
        if (password != null && _documentType.value == DocumentType.PDF) {
            engine.writeEncrypted(source, output, password)
        } else {
            source.inputStream().use { input -> input.copyTo(output) }
        }
    }

    fun ensurePdfPageLoaded(pageIndex: Int) {
        if (_documentType.value != DocumentType.PDF) return
        if (pageIndex !in 0 until _totalPages.value) return
        val cachedBitmap = renderedPagesCache[pageIndex]
        val cachedBlocks = pageBlocksCache[pageIndex]
        if (cachedBitmap != null && cachedBlocks != null) {
            if (pageIndex == _currentPage.value) {
                _pageBitmap.value = cachedBitmap
                _textBlocks.value = cachedBlocks.toList()
                _isPageLoading.value = false
            }
            return
        }
        if (!inFlightPages.add(pageIndex)) return

        val activeDocumentGeneration = documentGeneration
        val activeWorkFile = workingFile
        if (pageIndex == _currentPage.value && cachedBitmap == null) {
            _isPageLoading.value = true
        }
        viewModelScope.launch {
            try {
                val bitmap = cachedBitmap ?: engine.renderPage(pageIndex)
                val blocks = cachedBlocks ?: engine.extractTextBlocks(pageIndex, activeWorkFile).toMutableList()
                if (activeDocumentGeneration != documentGeneration || _documentType.value != DocumentType.PDF) {
                    return@launch
                }
                pageBlocksCache[pageIndex] = blocks
                publishBlocksMap()
                if (bitmap != null) {
                    putRenderedPage(pageIndex, bitmap)
                } else if (pageIndex == _currentPage.value) {
                    postStatus(str(R.string.err_page_oom))
                }
                if (pageIndex == _currentPage.value) {
                    _pageBitmap.value = bitmap
                    _textBlocks.value = blocks.toList()
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (activeDocumentGeneration == documentGeneration && pageIndex == _currentPage.value) {
                    postStatus(errorText(R.string.err_page_load, e))
                }
            } finally {
                if (activeDocumentGeneration == documentGeneration) {
                    inFlightPages.remove(pageIndex)
                    if (pageIndex == _currentPage.value) {
                        _isPageLoading.value = false
                    }
                }
            }
        }
    }

    fun setPage(pageIndex: Int) {
        if (pageIndex !in 0 until _totalPages.value) return
        when (_documentType.value) {
            DocumentType.PDF -> {
                _currentPage.value = pageIndex
                _selectedBlock.value = null
                _pdfScrollRequest.value = pageIndex to System.nanoTime()
                _pageBitmap.value = renderedPagesCache[pageIndex]
                _textBlocks.value = pageBlocksCache[pageIndex]?.toList() ?: emptyList()
                ensurePdfPageLoaded(pageIndex)
                if (pageIndex + 1 < _totalPages.value) {
                    ensurePdfPageLoaded(pageIndex + 1)
                }
            }
            DocumentType.DOCX -> {
                _currentPage.value = pageIndex
                _wordScrollRequest.value = pageIndex to System.nanoTime()
            }
            DocumentType.XLSX -> Unit
        }
    }

    fun onPdfVisiblePageChanged(pageIndex: Int) {
        if (_documentType.value != DocumentType.PDF) return
        if (pageIndex !in 0 until _totalPages.value) return
        if (_currentPage.value != pageIndex) {
            _currentPage.value = pageIndex
            _selectedBlock.value = null
        }
        _pageBitmap.value = renderedPagesCache[pageIndex]
        _textBlocks.value = pageBlocksCache[pageIndex]?.toList() ?: emptyList()
        ensurePdfPageLoaded(pageIndex)
        if (pageIndex + 1 < _totalPages.value) {
            ensurePdfPageLoaded(pageIndex + 1)
        }
        if (pageIndex - 1 >= 0) {
            ensurePdfPageLoaded(pageIndex - 1)
        }
    }

    fun onWordVisiblePageChanged(pageIndex: Int) {
        if (_documentType.value != DocumentType.DOCX) return
        if (pageIndex in 0 until _totalPages.value) {
            _currentPage.value = pageIndex
        }
    }

    fun openSearch() {
        _isSearchOpen.value = true
    }

    fun closeSearch() {
        resetSearch()
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
        runSearch(query = query, debounceMs = 180L, navigateToResult = true)
    }

    private fun refreshActiveSearchIfNeeded() {
        if (!_isSearchOpen.value) return
        val currentQuery = _searchQuery.value
        if (currentQuery.isBlank()) return
        runSearch(query = currentQuery, debounceMs = 0L, navigateToResult = false)
    }

    private fun runSearch(query: String, debounceMs: Long, navigateToResult: Boolean) {
        searchJob?.cancel()
        if (query.isBlank()) {
            _searchMatches.value = emptyList()
            _activeSearchIndex.value = -1
            _activeSearchMatch.value = null
            return
        }

        val activeGen = documentGeneration
        val docType = _documentType.value
        val activeWorkFile = workingFile
        val previousItemId = _activeSearchMatch.value?.itemId
        searchJob = viewModelScope.launch {
            if (debounceMs > 0L) {
                delay(debounceMs)
            }
            if (activeGen != documentGeneration) return@launch

            val trimmed = query.trim()
            val matches = when (docType) {
                DocumentType.PDF -> {
                    val found = mutableListOf<SearchMatch>()
                    val total = _totalPages.value
                    var cacheUpdated = false
                    for (pageIdx in 0 until total) {
                        if (activeGen != documentGeneration) return@launch
                        val blocks = pageBlocksCache[pageIdx] ?: run {
                            val extracted = engine.extractTextBlocks(pageIdx, activeWorkFile).toMutableList()
                            if (activeGen == documentGeneration) {
                                pageBlocksCache[pageIdx] = extracted
                                cacheUpdated = true
                            }
                            extracted
                        }
                        for (block in blocks) {
                            if (block.text.contains(trimmed, ignoreCase = true)) {
                                found.add(
                                    SearchMatch(
                                        pageIndex = pageIdx,
                                        itemId = block.id,
                                        preview = block.text
                                    )
                                )
                            }
                        }
                    }
                    if (cacheUpdated && activeGen == documentGeneration) {
                        publishBlocksMap()
                    }
                    found
                }
                DocumentType.DOCX -> {
                    val found = mutableListOf<SearchMatch>()
                    val pages = _wordDocument.value?.pages.orEmpty()
                    pages.forEachIndexed { pageIdx, page ->
                        page.elements.forEach { el ->
                            when (el) {
                                is WordElement.WordParagraph -> {
                                    if (el.text.contains(trimmed, ignoreCase = true)) {
                                        found.add(SearchMatch(pageIndex = pageIdx, itemId = el.id, preview = el.text))
                                    }
                                }
                                is WordElement.WordTable -> {
                                    val matchingCell = el.rows.flatMap { it.cells }
                                        .firstOrNull { it.text.contains(trimmed, ignoreCase = true) }
                                    if (matchingCell != null) {
                                        found.add(
                                            SearchMatch(
                                                pageIndex = pageIdx,
                                                itemId = el.id,
                                                preview = matchingCell.text
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
                    found
                }
                DocumentType.XLSX -> {
                    val found = mutableListOf<SearchMatch>()
                    val sheets = _excelWorkbook.value?.sheets.orEmpty()
                    sheets.forEach { sheet ->
                        val sortedCells = sheet.cells.values.sortedWith(compareBy({ it.row }, { it.col }))
                        for (cell in sortedCells) {
                            val hit = cell.value.contains(trimmed, ignoreCase = true) ||
                                (cell.formula?.contains(trimmed, ignoreCase = true) == true)
                            if (hit) {
                                found.add(
                                    SearchMatch(
                                        pageIndex = sheet.index,
                                        itemId = "${sheet.index}:${cell.row}:${cell.col}",
                                        preview = cell.value,
                                        sheetIndex = sheet.index,
                                        row = cell.row,
                                        col = cell.col
                                    )
                                )
                            }
                        }
                    }
                    found
                }
            }

            if (activeGen != documentGeneration) return@launch
            _searchMatches.value = matches
            if (matches.isNotEmpty()) {
                val targetIndex = if (!navigateToResult && previousItemId != null) {
                    val existingIdx = matches.indexOfFirst { it.itemId == previousItemId }
                    if (existingIdx >= 0) existingIdx else _activeSearchIndex.value.coerceIn(0, matches.lastIndex)
                } else {
                    0
                }
                _activeSearchIndex.value = targetIndex
                val selected = matches[targetIndex]
                _activeSearchMatch.value = selected
                if (navigateToResult) {
                    navigateToMatch(selected)
                }
            } else {
                _activeSearchIndex.value = -1
                _activeSearchMatch.value = null
            }
        }
    }

    fun nextSearchMatch() {
        val list = _searchMatches.value
        if (list.isEmpty()) return
        val next = (_activeSearchIndex.value + 1) % list.size
        _activeSearchIndex.value = next
        val match = list[next]
        _activeSearchMatch.value = match
        navigateToMatch(match)
    }

    fun prevSearchMatch() {
        val list = _searchMatches.value
        if (list.isEmpty()) return
        val prev = if (_activeSearchIndex.value <= 0) list.lastIndex else _activeSearchIndex.value - 1
        _activeSearchIndex.value = prev
        val match = list[prev]
        _activeSearchMatch.value = match
        navigateToMatch(match)
    }

    private fun navigateToMatch(match: SearchMatch) {
        when (_documentType.value) {
            DocumentType.PDF, DocumentType.DOCX -> setPage(match.pageIndex)
            DocumentType.XLSX -> selectExcelSheet(match.sheetIndex)
        }
    }

    fun selectBlock(block: PdfTextBlock?) {
        _selectedBlock.value = block
    }

    fun applyEdit(
        block: PdfTextBlock,
        newText: String,
        isRemoved: Boolean,
        isBold: Boolean = block.isBold,
        isItalic: Boolean = block.isItalic,
        isUnderline: Boolean = block.isUnderline,
        colorRgb: Int = block.colorRgb,
        fontSizeOverride: Float? = null,
        horizontalAlign: String? = null
    ) {
        if (_isEditing.value || _isSaving.value) return
        val hasStyleChange = isBold != block.isBold ||
            isItalic != block.isItalic ||
            isUnderline != block.isUnderline ||
            colorRgb != block.colorRgb ||
            fontSizeOverride != null ||
            horizontalAlign != null
        if (!isRemoved && newText == block.text && !hasStyleChange) {
            _selectedBlock.value = null
            return
        }

        val activeWorkFile = workingFile ?: return
        val pageIndex = block.pageIndex
        val activeDocumentGeneration = documentGeneration
        _isEditing.value = true

        viewModelScope.launch {
            if (!pageBlocksCache.containsKey(pageIndex)) {
                pageBlocksCache[pageIndex] = engine.extractTextBlocks(pageIndex, activeWorkFile).toMutableList()
            }

            val snapshot = pushUndoSnapshot(activeWorkFile)

            val currentList = pageBlocksCache[pageIndex] ?: mutableListOf()
            val listBeforeEdit = currentList.toList()
            if (isRemoved) {
                currentList.removeAll { it.id == block.id }
            } else {
                val idx = currentList.indexOfFirst { it.id == block.id }
                if (idx != -1) {
                    currentList[idx] = block.copy(
                        text = newText,
                        isBold = isBold,
                        isItalic = isItalic,
                        isUnderline = isUnderline,
                        colorRgb = colorRgb,
                        fontSize = fontSizeOverride ?: block.fontSize
                    )
                }
            }
            pageBlocksCache[pageIndex] = currentList
            publishBlocksMap()
            if (_currentPage.value == pageIndex) {
                _textBlocks.value = currentList.toList()
            }
            _selectedBlock.value = null

            val op = TextEditOperation(
                targetBlock = block,
                newText = newText,
                isRemoved = isRemoved,
                isBold = isBold,
                isItalic = isItalic,
                colorRgb = colorRgb,
                fontSizeOverride = fontSizeOverride,
                isUnderline = isUnderline,
                horizontalAlign = horizontalAlign
            )

            val result = engine.applyEditLive(op, activeWorkFile)

            result.onSuccess { updatedBlock ->
                if (activeDocumentGeneration != documentGeneration) return@onSuccess
                if (!isRemoved && updatedBlock != null) {
                    val activeList = pageBlocksCache[pageIndex] ?: mutableListOf()
                    val idx = activeList.indexOfFirst { it.id == block.id }
                    if (idx != -1) {
                        activeList[idx] = updatedBlock
                    } else {
                        activeList.add(updatedBlock)
                    }
                    pageBlocksCache[pageIndex] = activeList
                    publishBlocksMap()
                    if (_currentPage.value == pageIndex) {
                        _textBlocks.value = activeList.toList()
                    }
                }
                markModified()
                refreshActiveSearchIfNeeded()
                val updatedBitmap = engine.renderPage(pageIndex)
                if (updatedBitmap != null) {
                    putRenderedPage(pageIndex, updatedBitmap)
                }
                if (_currentPage.value == pageIndex) {
                    _pageBitmap.value = updatedBitmap
                }
                postStatus(
                    str(if (isRemoved) R.string.status_text_deleted else R.string.status_text_updated),
                    undoable = snapshot != null
                )
            }.onFailure { err ->
                if (activeDocumentGeneration != documentGeneration) return@onFailure
                discardSnapshot(snapshot)
                pageBlocksCache[pageIndex] = listBeforeEdit.toMutableList()
                publishBlocksMap()
                if (_currentPage.value == pageIndex) {
                    _textBlocks.value = listBeforeEdit
                }
                postStatus(errorText(R.string.err_edit_failed, err))
            }
            _isEditing.value = false
        }
    }

    fun addNewText(
        text: String,
        fontSize: Float = 14f,
        normX: Float = 0.25f,
        normY: Float = 0.5f,
        isBold: Boolean = false,
        isItalic: Boolean = false,
        isUnderline: Boolean = false,
        colorRgb: Int = 0x000000,
        horizontalAlign: String? = null
    ) {
        if (_isEditing.value || _isSaving.value || text.isBlank()) return
        val activeWorkFile = workingFile ?: return
        val pageIndex = _currentPage.value
        val activeDocumentGeneration = documentGeneration
        _isEditing.value = true

        viewModelScope.launch {
            if (!pageBlocksCache.containsKey(pageIndex)) {
                pageBlocksCache[pageIndex] = engine.extractTextBlocks(pageIndex, activeWorkFile).toMutableList()
            }

            val snapshot = pushUndoSnapshot(activeWorkFile)

            val result = engine.addTextLive(
                targetFile = activeWorkFile,
                pageIndex = pageIndex,
                text = text.trim(),
                normX = normX,
                normY = normY,
                fontSize = fontSize,
                isBold = isBold,
                isItalic = isItalic,
                colorRgb = colorRgb,
                isUnderline = isUnderline,
                horizontalAlign = horizontalAlign
            )

            result.onSuccess { newBlock ->
                if (activeDocumentGeneration != documentGeneration) return@onSuccess
                val currentList = pageBlocksCache[pageIndex] ?: mutableListOf()
                currentList.add(newBlock)
                pageBlocksCache[pageIndex] = currentList
                publishBlocksMap()
                if (_currentPage.value == pageIndex) {
                    _textBlocks.value = currentList.toList()
                }
                markModified()
                refreshActiveSearchIfNeeded()

                val updatedBitmap = engine.renderPage(pageIndex)
                if (updatedBitmap != null) {
                    putRenderedPage(pageIndex, updatedBitmap)
                }
                if (_currentPage.value == pageIndex) {
                    _pageBitmap.value = updatedBitmap
                }
                postStatus(str(R.string.status_text_added), undoable = snapshot != null)
            }.onFailure { err ->
                if (activeDocumentGeneration != documentGeneration) return@onFailure
                discardSnapshot(snapshot)
                postStatus(errorText(R.string.err_add_text_failed, err))
            }
            _isEditing.value = false
        }
    }

    fun moveTextBlock(block: PdfTextBlock, newNormX: Float, newNormY: Float) {
        if (_isEditing.value || _isSaving.value) return
        val activeWorkFile = workingFile ?: return
        val pageIndex = block.pageIndex
        val activeDocumentGeneration = documentGeneration
        _isEditing.value = true

        viewModelScope.launch {
            if (!pageBlocksCache.containsKey(pageIndex)) {
                pageBlocksCache[pageIndex] = engine.extractTextBlocks(pageIndex, activeWorkFile).toMutableList()
            }

            val snapshot = pushUndoSnapshot(activeWorkFile)

            val result = engine.moveTextBlockLive(
                targetFile = activeWorkFile,
                block = block,
                newNormX = newNormX,
                newNormY = newNormY
            )

            result.onSuccess { updatedBlock ->
                if (activeDocumentGeneration != documentGeneration) return@onSuccess
                val currentList = pageBlocksCache[pageIndex] ?: mutableListOf()
                val idx = currentList.indexOfFirst { it.id == block.id }
                if (idx != -1) {
                    currentList[idx] = updatedBlock
                }
                pageBlocksCache[pageIndex] = currentList
                publishBlocksMap()
                if (_currentPage.value == pageIndex) {
                    _textBlocks.value = currentList.toList()
                }
                markModified()
                refreshActiveSearchIfNeeded()

                val updatedBitmap = engine.renderPage(pageIndex)
                if (updatedBitmap != null) {
                    putRenderedPage(pageIndex, updatedBitmap)
                }
                if (_currentPage.value == pageIndex) {
                    _pageBitmap.value = updatedBitmap
                }
                postStatus(str(R.string.status_text_moved), undoable = snapshot != null)
            }.onFailure { err ->
                if (activeDocumentGeneration != documentGeneration) return@onFailure
                discardSnapshot(snapshot)
                postStatus(errorText(R.string.err_move_text_failed, err))
            }
            _isEditing.value = false
        }
    }

    fun addNewPage() {
        if (_isEditing.value || _isSaving.value || _isPageLoading.value) return
        val activeWorkFile = workingFile ?: return
        val activeDocumentGeneration = documentGeneration
        val insertAfter = _currentPage.value
        _isEditing.value = true

        viewModelScope.launch {
            val snapshot = pushUndoSnapshot(activeWorkFile)

            val result = engine.addNewPage(activeWorkFile, insertAfter)

            result.onSuccess { newTotalPages ->
                if (activeDocumentGeneration != documentGeneration) return@onSuccess
                _totalPages.value = newTotalPages
                markModified()

                val newCache = mutableMapOf<Int, MutableList<PdfTextBlock>>()
                pageBlocksCache.forEach { (p, list) ->
                    if (p <= insertAfter) {
                        newCache[p] = list
                    } else {
                        newCache[p + 1] = list.map { it.copy(pageIndex = p + 1) }.toMutableList()
                    }
                }
                pageBlocksCache.clear()
                pageBlocksCache.putAll(newCache)
                publishBlocksMap()

                val shiftedBitmaps = renderedPagesCache.entries.associate { (p, bmp) ->
                    val shiftedKey = if (p <= insertAfter) p else p + 1
                    shiftedKey to bmp
                }
                renderedPagesCache.clear()
                renderedPagesCache.putAll(shiftedBitmaps)
                inFlightPages.clear()
                _pageBitmaps.value = renderedPagesCache.toMap()
                _pageAspectRatios.value = engine.getPageAspectRatios()

                val targetPage = (insertAfter + 1).coerceAtMost(newTotalPages - 1)
                _currentPage.value = targetPage
                _selectedBlock.value = null
                _pdfScrollRequest.value = targetPage to System.nanoTime()
                refreshActiveSearchIfNeeded()
                postStatus(str(R.string.status_page_added), undoable = snapshot != null)
                ensurePdfPageLoaded(targetPage)
            }.onFailure { err ->
                if (activeDocumentGeneration != documentGeneration) return@onFailure
                discardSnapshot(snapshot)
                postStatus(errorText(R.string.err_add_page_failed, err))
            }
            _isEditing.value = false
        }
    }

    fun deleteCurrentPage() {
        if (_isEditing.value || _isSaving.value || _isPageLoading.value) return
        if (_totalPages.value <= 1) return
        val activeWorkFile = workingFile ?: return
        val activeDocumentGeneration = documentGeneration
        val targetPage = _currentPage.value
        _isEditing.value = true

        viewModelScope.launch {
            val snapshot = pushUndoSnapshot(activeWorkFile)
            val result = engine.deletePage(activeWorkFile, targetPage)

            result.onSuccess { newTotalPages ->
                if (activeDocumentGeneration != documentGeneration) return@onSuccess
                _totalPages.value = newTotalPages
                markModified()

                val newBlocksCache = mutableMapOf<Int, MutableList<PdfTextBlock>>()
                pageBlocksCache.forEach { (p, list) ->
                    when {
                        p < targetPage -> newBlocksCache[p] = list
                        p > targetPage -> newBlocksCache[p - 1] = list.map { it.copy(pageIndex = p - 1) }.toMutableList()
                    }
                }
                pageBlocksCache.clear()
                pageBlocksCache.putAll(newBlocksCache)
                publishBlocksMap()

                val shiftedBitmaps = renderedPagesCache.entries.mapNotNull { (p, bmp) ->
                    when {
                        p < targetPage -> p to bmp
                        p > targetPage -> (p - 1) to bmp
                        else -> null
                    }
                }.toMap()
                renderedPagesCache.clear()
                renderedPagesCache.putAll(shiftedBitmaps)
                inFlightPages.clear()
                _pageBitmaps.value = renderedPagesCache.toMap()
                _pageAspectRatios.value = engine.getPageAspectRatios()

                val nextPage = targetPage.coerceAtMost(newTotalPages - 1).coerceAtLeast(0)
                _currentPage.value = nextPage
                _selectedBlock.value = null
                _pdfScrollRequest.value = nextPage to System.nanoTime()
                refreshActiveSearchIfNeeded()
                postStatus(str(R.string.status_page_deleted), undoable = snapshot != null)
                ensurePdfPageLoaded(nextPage)
            }.onFailure { err ->
                if (activeDocumentGeneration != documentGeneration) return@onFailure
                discardSnapshot(snapshot)
                postStatus(errorText(R.string.err_delete_page_failed, err))
            }
            _isEditing.value = false
        }
    }

    // --- Word (.docx) Operations ---

    fun updateWordParagraph(
        bodyIndex: Int,
        newText: String,
        isBold: Boolean? = null,
        isItalic: Boolean? = null,
        isUnderline: Boolean? = null,
        alignment: String? = null,
        headingLevel: Int? = null,
        colorHex: String? = null
    ) {
        runWordEdit(R.string.status_paragraph_updated) { file ->
            docxEngine.updateParagraph(
                file = file,
                bodyIndex = bodyIndex,
                newText = newText,
                isBold = isBold,
                isItalic = isItalic,
                isUnderline = isUnderline,
                alignment = alignment,
                headingLevel = headingLevel,
                colorHex = colorHex
            )
        }
    }

    fun deleteWordElement(bodyIndex: Int) {
        runWordEdit(R.string.status_element_deleted) { file ->
            docxEngine.deleteElement(file, bodyIndex)
        }
    }

    fun addWordParagraph(
        text: String,
        insertAfterBodyIndex: Int? = null,
        isBold: Boolean? = null,
        isItalic: Boolean? = null,
        isUnderline: Boolean? = null,
        alignment: String? = null,
        headingLevel: Int? = null,
        colorHex: String? = null
    ) {
        if (text.isBlank()) return
        runWordEdit(R.string.status_paragraph_added) { file ->
            docxEngine.addParagraph(
                file = file,
                text = text.trim(),
                insertAfterBodyIndex = insertAfterBodyIndex,
                isBold = isBold,
                isItalic = isItalic,
                isUnderline = isUnderline,
                alignment = alignment,
                headingLevel = headingLevel,
                colorHex = colorHex
            )
        }
    }

    fun addWordTable(rows: Int = 3, cols: Int = 3) {
        runWordEdit(R.string.status_table_added) { file ->
            docxEngine.addTable(file, rows, cols)
        }
    }

    fun addWordPageBreak() {
        runWordEdit(R.string.status_page_added, scrollToLastPage = true) { file ->
            docxEngine.addPageBreak(file)
        }
    }

    fun updateWordTableCell(bodyIndex: Int, rowIndex: Int, colIndex: Int, newText: String) {
        runWordEdit(R.string.status_table_cell_updated) { file ->
            docxEngine.updateTableCell(file, bodyIndex, rowIndex, colIndex, newText)
        }
    }

    private fun runWordEdit(
        @StringRes successMessageId: Int,
        scrollToLastPage: Boolean = false,
        action: (File) -> Result<WordDocumentData>
    ) {
        if (_isEditing.value || _isSaving.value) return
        val activeWorkFile = workingFile ?: return
        val activeGen = documentGeneration
        _isEditing.value = true

        viewModelScope.launch {
            val snapshot = pushUndoSnapshot(activeWorkFile)
            val result = withContext(Dispatchers.IO) { action(activeWorkFile) }
            result.onSuccess { updated ->
                if (activeGen != documentGeneration) return@onSuccess
                val pageCount = updated.pages.size.coerceAtLeast(1)
                _wordDocument.value = updated
                _totalPages.value = pageCount
                if (scrollToLastPage) {
                    val lastIdx = pageCount - 1
                    _currentPage.value = lastIdx
                    _wordScrollRequest.value = lastIdx to System.nanoTime()
                } else if (_currentPage.value >= pageCount) {
                    _currentPage.value = pageCount - 1
                }
                markModified()
                refreshActiveSearchIfNeeded()
                postStatus(str(successMessageId), undoable = snapshot != null)
            }.onFailure { err ->
                if (activeGen != documentGeneration) return@onFailure
                discardSnapshot(snapshot)
                postStatus(errorText(R.string.err_word_edit, err))
            }
            _isEditing.value = false
        }
    }

    // --- Excel (.xlsx) Operations ---

    fun selectExcelSheet(sheetIndex: Int) {
        val sheets = _excelWorkbook.value?.sheets ?: return
        if (sheetIndex in sheets.indices) {
            _activeSheetIndex.value = sheetIndex
            _currentPage.value = sheetIndex
        }
    }

    fun updateExcelCell(sheetIndex: Int, row: Int, col: Int, newValue: String) {
        runExcelEdit(R.string.status_cell_updated) { file ->
            xlsxEngine.updateCell(file, sheetIndex, row, col, newValue)
        }
    }

    /** Saves a cell's new value (null = unchanged) and formatting (null = unchanged) as one undo step. */
    fun editExcelCell(sheetIndex: Int, row: Int, col: Int, newValue: String?, format: ExcelCellFormat?) {
        if (newValue == null && format == null) return
        runExcelEdit(if (newValue != null) R.string.status_cell_updated else R.string.status_cell_formatted) { file ->
            xlsxEngine.editCell(file, sheetIndex, row, col, newValue, format)
        }
    }

    fun addExcelRow(sheetIndex: Int, afterRow: Int) {
        runExcelEdit(R.string.status_row_added) { file ->
            xlsxEngine.addRow(file, sheetIndex, afterRow)
        }
    }

    fun deleteExcelRow(sheetIndex: Int, row: Int) {
        runExcelEdit(R.string.status_row_deleted) { file ->
            xlsxEngine.deleteRow(file, sheetIndex, row)
        }
    }

    fun addExcelColumn(sheetIndex: Int, afterCol: Int) {
        runExcelEdit(R.string.status_col_added) { file ->
            xlsxEngine.addColumn(file, sheetIndex, afterCol)
        }
    }

    fun deleteExcelColumn(sheetIndex: Int, col: Int) {
        runExcelEdit(R.string.status_col_deleted) { file ->
            xlsxEngine.deleteColumn(file, sheetIndex, col)
        }
    }

    fun addExcelSheet() {
        runExcelEdit(R.string.status_sheet_added, switchToLastSheet = true) { file ->
            xlsxEngine.addSheet(file)
        }
    }

    fun sortExcelColumn(sheetIndex: Int, col: Int, ascending: Boolean) {
        runExcelEdit(R.string.status_sheet_sorted) { file ->
            xlsxEngine.sortByColumn(file, sheetIndex, col, ascending)
        }
    }

    private fun runExcelEdit(
        @StringRes successMessageId: Int,
        switchToLastSheet: Boolean = false,
        action: (File) -> Result<ExcelWorkbookData>
    ) {
        if (_isEditing.value || _isSaving.value) return
        val activeWorkFile = workingFile ?: return
        val activeGen = documentGeneration
        _isEditing.value = true

        viewModelScope.launch {
            val snapshot = pushUndoSnapshot(activeWorkFile)
            val result = withContext(Dispatchers.IO) { action(activeWorkFile) }
            result.onSuccess { updated ->
                if (activeGen != documentGeneration) return@onSuccess
                _excelWorkbook.value = updated
                _totalPages.value = updated.sheets.size
                if (switchToLastSheet && updated.sheets.isNotEmpty()) {
                    _activeSheetIndex.value = updated.sheets.lastIndex
                } else if (_activeSheetIndex.value >= updated.sheets.size) {
                    _activeSheetIndex.value = (updated.sheets.size - 1).coerceAtLeast(0)
                }
                _currentPage.value = _activeSheetIndex.value
                markModified()
                refreshActiveSearchIfNeeded()
                postStatus(str(successMessageId), undoable = snapshot != null)
            }.onFailure { err ->
                if (activeGen != documentGeneration) return@onFailure
                discardSnapshot(snapshot)
                postStatus(errorText(R.string.err_excel_edit, err))
            }
            _isEditing.value = false
        }
    }

    // --- Undo / History ---

    fun undoLastEdit() {
        if (_isEditing.value || _isSaving.value) return
        val activeWorkFile = workingFile ?: return
        if (undoHistory.isEmpty()) return
        val activeDocumentGeneration = documentGeneration
        val docType = _documentType.value
        _isEditing.value = true

        viewModelScope.launch {
            try {
                val lastSnapshot = undoHistory.lastOrNull() ?: return@launch

                when (docType) {
                    DocumentType.PDF -> {
                        val restoredPages = engine.restoreFile(lastSnapshot.file, activeWorkFile)
                        if (activeDocumentGeneration != documentGeneration) {
                            cleanupOrphanedSnapshot(lastSnapshot, activeWorkFile)
                            return@launch
                        }
                        consumeSnapshot(lastSnapshot)
                        _totalPages.value = restoredPages
                        if (_currentPage.value >= restoredPages) {
                            _currentPage.value = (restoredPages - 1).coerceAtLeast(0)
                        }
                        _selectedBlock.value = null
                        renderedPagesCache.clear()
                        inFlightPages.clear()
                        _pageBitmaps.value = emptyMap()
                        pageBlocksCache.clear()
                        lastSnapshot.blocksMap.forEach { (page, list) ->
                            pageBlocksCache[page] = list.map { it.copy() }.toMutableList()
                        }
                        publishBlocksMap()
                        _pageAspectRatios.value = engine.getPageAspectRatios()
                        val page = _currentPage.value
                        val cached = pageBlocksCache[page]
                        _textBlocks.value = cached?.toList() ?: emptyList()
                        _pageBitmap.value = null
                        _pdfScrollRequest.value = page to System.nanoTime()
                        ensurePdfPageLoaded(page)
                        if (page + 1 < restoredPages) {
                            ensurePdfPageLoaded(page + 1)
                        }
                    }
                    DocumentType.DOCX -> {
                        val restoredDoc = withContext(Dispatchers.IO) {
                            lastSnapshot.file.copyTo(activeWorkFile, overwrite = true)
                            docxEngine.parse(activeWorkFile)
                        }
                        if (activeDocumentGeneration != documentGeneration) {
                            cleanupOrphanedSnapshot(lastSnapshot, activeWorkFile)
                            return@launch
                        }
                        consumeSnapshot(lastSnapshot)
                        val pageCount = restoredDoc.pages.size.coerceAtLeast(1)
                        _wordDocument.value = restoredDoc
                        _totalPages.value = pageCount
                        if (_currentPage.value >= pageCount) {
                            _currentPage.value = pageCount - 1
                        }
                    }
                    DocumentType.XLSX -> {
                        val restoredWb = withContext(Dispatchers.IO) {
                            lastSnapshot.file.copyTo(activeWorkFile, overwrite = true)
                            xlsxEngine.parse(activeWorkFile)
                        }
                        if (activeDocumentGeneration != documentGeneration) {
                            cleanupOrphanedSnapshot(lastSnapshot, activeWorkFile)
                            return@launch
                        }
                        consumeSnapshot(lastSnapshot)
                        _excelWorkbook.value = restoredWb
                        _totalPages.value = restoredWb.sheets.size
                        val restoredSheet = lastSnapshot.activeSheetIndex.coerceIn(0, (restoredWb.sheets.size - 1).coerceAtLeast(0))
                        _activeSheetIndex.value = restoredSheet
                        _currentPage.value = restoredSheet
                    }
                }
                postStatus(str(R.string.status_undone))
                refreshActiveSearchIfNeeded()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                postStatus(errorText(R.string.err_undo_failed, e))
            } finally {
                _isEditing.value = false
            }
        }
    }

    private suspend fun cleanupOrphanedSnapshot(snapshot: UndoSnapshot, workFile: File) {
        withContext(Dispatchers.IO) {
            if (workingFile != workFile) workFile.delete()
            snapshot.file.delete()
        }
    }

    private suspend fun consumeSnapshot(snapshot: UndoSnapshot) {
        undoHistory.removeAll { it === snapshot }
        withContext(Dispatchers.IO) { snapshot.file.delete() }
        _canUndo.value = undoHistory.isNotEmpty()
        _editCount.value = (_editCount.value - 1).coerceAtLeast(0)
        _revision.value = snapshot.revision
    }

    private suspend fun pushUndoSnapshot(currentFile: File): UndoSnapshot? {
        val ext = _documentType.value.extension
        val snapshotFile = File(getApplication<Application>().cacheDir, "undo_${System.nanoTime()}.$ext")
        val copied = withContext(Dispatchers.IO) {
            try {
                currentFile.copyTo(snapshotFile, overwrite = true)
                true
            } catch (_: Exception) {
                try { snapshotFile.delete() } catch (_: Exception) {}
                false
            }
        }
        if (!copied) return null

        val blocksCopy = pageBlocksCache.mapValues { (_, list) ->
            list.map { it.copy() }
        }
        val snapshot = UndoSnapshot(
            file = snapshotFile,
            blocksMap = blocksCopy,
            revision = _revision.value,
            activeSheetIndex = _activeSheetIndex.value
        )
        undoHistory.add(snapshot)
        _canUndo.value = true

        while (undoHistory.size > MAX_UNDO_STEPS ||
            (undoHistory.size > 1 && undoHistory.sumOf { it.file.length() } > MAX_UNDO_BYTES)
        ) {
            val oldest = undoHistory.removeAt(0)
            try { oldest.file.delete() } catch (_: Exception) {}
        }
        return snapshot
    }

    private fun discardSnapshot(snapshot: UndoSnapshot?) {
        if (snapshot == null) return
        if (undoHistory.removeAll { it === snapshot }) {
            try { snapshot.file.delete() } catch (_: Exception) {}
        }
        _canUndo.value = undoHistory.isNotEmpty()
    }

    private fun clearUndoHistory() {
        for (s in undoHistory) {
            try { s.file.delete() } catch (_: Exception) {}
        }
        undoHistory.clear()
        _canUndo.value = false
    }

    fun isDocumentOpen(): Boolean = _loadState.value is PdfLoadState.Success

    fun closeDocument() {
        documentGeneration++
        engine.close()
        clearUndoHistory()
        resetPdfCaches()
        workingFile?.let { try { it.delete() } catch (_: Exception) {} }
        workingFile = null
        documentTitle = ""
        resetRevisions()
        resetSearch()
        resetPasswordState()
        _selectedBlock.value = null
        _wordDocument.value = null
        _wordScrollRequest.value = null
        _excelWorkbook.value = null
        _activeSheetIndex.value = 0
        _documentType.value = DocumentType.PDF
        _totalPages.value = 0
        _currentPage.value = 0
        _editCount.value = 0
        _isPageLoading.value = false
        _isEditing.value = false
        _viewerMode.value = ViewerMode.VIEW
        _loadState.value = PdfLoadState.Idle
    }

    private fun sanitizedBaseTitle(): String {
        return documentTitle
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .trim()
            .take(80)
            .ifBlank { str(R.string.default_doc_name) }
    }

    fun suggestedFileName(): String {
        val base = sanitizedBaseTitle()
        val suffix = str(R.string.edited_filename_suffix)
        return "${base}_${suffix}.${_documentType.value.extension}"
    }

    fun suggestedExportFileName(extension: String): String {
        return "${sanitizedBaseTitle()}.${extension}"
    }

    /**
     * Plain "w" does not truncate on some providers (Android 10+), so overwriting a larger
     * existing file would leave trailing bytes and corrupt the saved document.
     */
    private fun openTruncatingOutputStream(destination: Uri): java.io.OutputStream? {
        val resolver = getApplication<Application>().contentResolver
        return try {
            resolver.openOutputStream(destination, "wt")
        } catch (_: IllegalArgumentException) {
            resolver.openOutputStream(destination)
        } catch (_: java.io.FileNotFoundException) {
            resolver.openOutputStream(destination)
        }
    }

    fun exportAsPdfToDestination(destination: Uri) {
        if (_isEditing.value || _isSaving.value) {
            postStatus(str(R.string.status_operation_in_progress))
            return
        }
        val docType = _documentType.value
        val wordDoc = _wordDocument.value
        val workbook = _excelWorkbook.value
        if (docType == DocumentType.DOCX && wordDoc == null) return
        if (docType == DocumentType.XLSX && workbook == null) return
        if (docType == DocumentType.PDF) return

        viewModelScope.launch {
            _isSaving.value = true
            var success = false
            withContext(Dispatchers.IO) {
                try {
                    openTruncatingOutputStream(destination)?.use { output ->
                        when (docType) {
                            DocumentType.DOCX -> DocumentPrintHelper.exportWordToPdf(getApplication(), wordDoc!!, output)
                            DocumentType.XLSX -> DocumentPrintHelper.exportExcelToPdf(getApplication(), workbook!!, output)
                            DocumentType.PDF -> Unit
                        }
                    } ?: throw IllegalStateException(str(R.string.err_save_location))
                    success = true
                } catch (e: Exception) {
                    postStatus(errorText(R.string.err_save_failed, e))
                }
            }
            _isSaving.value = false
            if (success) {
                postStatus(str(R.string.status_exported_pdf))
            }
        }
    }

    fun exportAsCsvToDestination(destination: Uri) {
        if (_isEditing.value || _isSaving.value) {
            postStatus(str(R.string.status_operation_in_progress))
            return
        }
        val sheet = _excelWorkbook.value?.sheets?.getOrNull(_activeSheetIndex.value)
            ?: _excelWorkbook.value?.sheets?.firstOrNull()
            ?: return

        viewModelScope.launch {
            _isSaving.value = true
            var success = false
            withContext(Dispatchers.IO) {
                try {
                    openTruncatingOutputStream(destination)?.use { output ->
                        DocumentPrintHelper.exportExcelSheetToCsv(sheet, output)
                    } ?: throw IllegalStateException(str(R.string.err_save_location))
                    success = true
                } catch (e: Exception) {
                    postStatus(errorText(R.string.err_save_failed, e))
                }
            }
            _isSaving.value = false
            if (success) {
                postStatus(str(R.string.status_exported_csv))
            }
        }
    }

    fun saveEditsToDestination(destination: Uri, onSuccess: () -> Unit) {
        val activeWorkFile = workingFile ?: return
        if (_isEditing.value || _isSaving.value) {
            postStatus(str(R.string.status_operation_in_progress))
            return
        }
        val revisionAtSave = _revision.value
        val docDisplayName = when (_documentType.value) {
            DocumentType.PDF -> str(R.string.doc_type_pdf)
            DocumentType.DOCX -> str(R.string.doc_type_word)
            DocumentType.XLSX -> str(R.string.doc_type_excel)
        }

        viewModelScope.launch {
            _isSaving.value = true
            var success = false
            withContext(Dispatchers.IO) {
                try {
                    openTruncatingOutputStream(destination)?.use { output ->
                        writeDocumentTo(activeWorkFile, output)
                    } ?: throw IllegalStateException(str(R.string.err_save_location))
                    success = true
                } catch (e: Exception) {
                    postStatus(errorText(R.string.err_save_failed, e))
                }
            }
            _isSaving.value = false
            if (success) {
                _savedRevision.value = revisionAtSave
                postStatus(str(R.string.status_file_saved, docDisplayName))
                onSuccess()
            }
        }
    }

    fun getWorkingFileForSharing(): File? = workingFile

    fun prepareShareFile(onReady: (File?) -> Unit) {
        val source = workingFile
        if (source == null) {
            onReady(null)
            return
        }
        if (_isEditing.value || _isSaving.value) {
            postStatus(str(R.string.status_operation_in_progress))
            return
        }
        viewModelScope.launch {
            val shared = withContext(Dispatchers.IO) {
                try {
                    val dir = File(getApplication<Application>().cacheDir, "share")
                    dir.mkdirs()
                    dir.listFiles()?.forEach { it.delete() }
                    val target = File(dir, suggestedFileName())
                    FileOutputStream(target).use { output -> writeDocumentTo(source, output) }
                    target
                } catch (e: Exception) {
                    Log.w(LOG_TAG, "Share copy failed", e)
                    null
                }
            }
            onReady(shared)
        }
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    override fun onCleared() {
        super.onCleared()
        closeDocument()
    }
}
