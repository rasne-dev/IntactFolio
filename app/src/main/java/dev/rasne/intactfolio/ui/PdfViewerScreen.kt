package dev.rasne.intactfolio.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PostAdd
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import dev.rasne.intactfolio.R
import dev.rasne.intactfolio.core.AppLanguage
import dev.rasne.intactfolio.core.AppThemeMode
import dev.rasne.intactfolio.core.DocumentPrintHelper
import dev.rasne.intactfolio.model.DocumentType
import dev.rasne.intactfolio.model.PdfLoadState
import dev.rasne.intactfolio.model.ViewerMode
import dev.rasne.intactfolio.ui.components.AddTextDialog
import dev.rasne.intactfolio.ui.components.CompactTextFormatRow
import dev.rasne.intactfolio.ui.components.ExcelWorkbookView
import dev.rasne.intactfolio.ui.components.OnboardingScreen
import dev.rasne.intactfolio.ui.components.PdfDocumentScrollView
import dev.rasne.intactfolio.ui.components.TextEditDialog
import dev.rasne.intactfolio.ui.components.WordDocumentView
import dev.rasne.intactfolio.ui.components.colorRgbToHex
import kotlinx.coroutines.launch

private const val PRIVACY_POLICY_URL = "https://rasne-dev.github.io/IntactFolio/privacy-policy"

private class CreateDocumentWithMime : ActivityResultContract<Pair<String, String>, Uri?>() {
    override fun createIntent(context: Context, input: Pair<String, String>): Intent {
        val (mimeType, fileName) = input
        return Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(mimeType)
            .putExtra(Intent.EXTRA_TITLE, fileName)
    }

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? {
        return if (resultCode == Activity.RESULT_OK) intent?.data else null
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfViewerScreen(
    viewModel: PdfViewModel,
    themeMode: AppThemeMode,
    onThemeModeChange: (AppThemeMode) -> Unit,
    language: AppLanguage,
    onLanguageChange: (AppLanguage) -> Unit,
    showOnboarding: Boolean,
    onCompleteOnboarding: () -> Unit,
    onShowOnboarding: () -> Unit
) {
    val context = LocalContext.current
    val loadState by viewModel.loadState.collectAsState()
    val documentType by viewModel.documentType.collectAsState()
    val documentSessionId by viewModel.documentSessionId.collectAsState()
    val viewerMode by viewModel.viewerMode.collectAsState()
    val currentPage by viewModel.currentPage.collectAsState()
    val totalPages by viewModel.totalPages.collectAsState()
    val pageBitmaps by viewModel.pageBitmaps.collectAsState()
    val pageBlocksMap by viewModel.pageBlocksMap.collectAsState()
    val pageAspectRatios by viewModel.pageAspectRatios.collectAsState()
    val pdfScrollRequest by viewModel.pdfScrollRequest.collectAsState()
    val textBlocks by viewModel.textBlocks.collectAsState()
    val selectedBlock by viewModel.selectedBlock.collectAsState()
    val wordDocument by viewModel.wordDocument.collectAsState()
    val wordScrollRequest by viewModel.wordScrollRequest.collectAsState()
    val excelWorkbook by viewModel.excelWorkbook.collectAsState()
    val activeSheetIndex by viewModel.activeSheetIndex.collectAsState()
    val canUndo by viewModel.canUndo.collectAsState()
    val editCount by viewModel.editCount.collectAsState()
    val isSaving by viewModel.isSaving.collectAsState()
    val isPageLoading by viewModel.isPageLoading.collectAsState()
    val isEditing by viewModel.isEditing.collectAsState()
    val statusMessage by viewModel.statusMessage.collectAsState()
    val statusUndoable by viewModel.statusUndoable.collectAsState()
    val hasUnsavedChanges by viewModel.hasUnsavedChanges.collectAsState()
    val isSearchOpen by viewModel.isSearchOpen.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val searchMatches by viewModel.searchMatches.collectAsState()
    val activeSearchIndex by viewModel.activeSearchIndex.collectAsState()
    val activeSearchMatch by viewModel.activeSearchMatch.collectAsState()
    val pendingIncomingUri by viewModel.pendingIncomingUri.collectAsState()
    val passwordPrompt by viewModel.passwordPrompt.collectAsState()

    if (showOnboarding && loadState is PdfLoadState.Idle) {
        OnboardingScreen(onFinish = onCompleteOnboarding)
        return
    }

    var showTextListSheet by remember { mutableStateOf(false) }
    var showAddTextDialog by remember { mutableStateOf(false) }
    var showAddWordParagraphDialog by remember { mutableStateOf(false) }
    var showDeletePageDialog by remember { mutableStateOf(false) }
    var showGoToPageDialog by remember { mutableStateOf(false) }
    var showThemeDialog by remember { mutableStateOf(false) }
    var showLanguageDialog by remember { mutableStateOf(false) }

    val snackbarHostState = remember { SnackbarHostState() }
    val uiScope = rememberCoroutineScope()

    var pendingLeaveAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var afterSaveAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    val requestLeave: (() -> Unit) -> Unit = { action ->
        if (loadState is PdfLoadState.Success && hasUnsavedChanges) {
            pendingLeaveAction = action
        } else {
            action()
        }
    }

    LaunchedEffect(pendingIncomingUri) {
        val incoming = pendingIncomingUri ?: return@LaunchedEffect
        viewModel.clearPendingIncomingUri()
        requestLeave { viewModel.openFromUri(incoming) }
    }

    BackHandler(enabled = loadState !is PdfLoadState.Idle) {
        if (isSaving) return@BackHandler
        if (isSearchOpen) {
            viewModel.closeSearch()
        } else {
            requestLeave { viewModel.closeDocument() }
        }
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { viewModel.openFromUri(it) }
    }

    val saveFileLauncher = rememberLauncherForActivityResult(
        contract = CreateDocumentWithMime()
    ) { destinationUri ->
        if (destinationUri != null) {
            viewModel.saveEditsToDestination(destinationUri) {
                val next = afterSaveAction
                afterSaveAction = null
                next?.invoke()
            }
        } else {
            afterSaveAction = null
        }
    }

    val exportPdfLauncher = rememberLauncherForActivityResult(
        contract = CreateDocumentWithMime()
    ) { destinationUri ->
        if (destinationUri != null) {
            viewModel.exportAsPdfToDestination(destinationUri)
        }
    }

    val exportCsvLauncher = rememberLauncherForActivityResult(
        contract = CreateDocumentWithMime()
    ) { destinationUri ->
        if (destinationUri != null) {
            viewModel.exportAsCsvToDestination(destinationUri)
        }
    }

    val undoLabel = stringResource(R.string.action_undo)
    LaunchedEffect(statusMessage) {
        val message = statusMessage ?: return@LaunchedEffect
        val offerUndo = statusUndoable && canUndo
        viewModel.clearStatusMessage()
        uiScope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            val result = snackbarHostState.showSnackbar(
                message = message,
                actionLabel = if (offerUndo) undoLabel else null,
                duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) {
                viewModel.undoLastEdit()
            }
        }
    }

    val docTypeLabel = when (documentType) {
        DocumentType.PDF -> stringResource(R.string.doc_type_pdf)
        DocumentType.DOCX -> stringResource(R.string.doc_type_word)
        DocumentType.XLSX -> stringResource(R.string.doc_type_excel)
    }

    val openPrivacyPolicy: () -> Unit = {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(PRIVACY_POLICY_URL))
            context.startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(context, context.getString(R.string.error_browser_open), Toast.LENGTH_SHORT).show()
        }
    }

    val bgColor = MaterialTheme.colorScheme.surfaceContainerLow

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                navigationIcon = {
                    if (loadState is PdfLoadState.Success) {
                        IconButton(
                            onClick = { requestLeave { viewModel.closeDocument() } },
                            enabled = !isSaving
                        ) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.cd_close_document))
                        }
                    }
                },
                title = {
                    Column {
                        Text(
                            text = if (loadState is PdfLoadState.Success) {
                                (loadState as PdfLoadState.Success).title
                            } else {
                                stringResource(R.string.app_name)
                            },
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (loadState is PdfLoadState.Success) {
                            val subtitle = when {
                                viewerMode == ViewerMode.EDIT -> stringResource(R.string.mode_edit_badge, docTypeLabel)
                                documentType == DocumentType.PDF -> stringResource(R.string.page_indicator, currentPage + 1, totalPages)
                                documentType == DocumentType.DOCX -> stringResource(R.string.word_page_indicator, currentPage + 1, totalPages)
                                documentType == DocumentType.XLSX -> {
                                    val sheetName = excelWorkbook?.sheets?.getOrNull(activeSheetIndex)?.name
                                        ?: stringResource(R.string.sheet_fallback_name, activeSheetIndex + 1)
                                    stringResource(R.string.excel_sheet_indicator, sheetName)
                                }
                                else -> ""
                            }
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = if (viewerMode == ViewerMode.EDIT) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }
                },
                actions = {
                    if (loadState is PdfLoadState.Success) {
                        IconButton(
                            onClick = {
                                if (isSearchOpen) viewModel.closeSearch() else viewModel.openSearch()
                            },
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = stringResource(R.string.cd_search_doc),
                                tint = if (isSearchOpen) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                }
                            )
                        }

                        AnimatedVisibility(visible = canUndo) {
                            IconButton(
                                onClick = { viewModel.undoLastEdit() },
                                enabled = !isEditing && !isPageLoading && !isSaving,
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = stringResource(R.string.cd_undo))
                            }
                        }

                        FilledTonalButton(
                            onClick = { viewModel.toggleViewerMode() },
                            enabled = !isEditing && !isSaving,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            colors = if (viewerMode == ViewerMode.EDIT) {
                                ButtonDefaults.filledTonalButtonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                )
                            } else {
                                ButtonDefaults.filledTonalButtonColors()
                            }
                        ) {
                            Icon(
                                imageVector = if (viewerMode == ViewerMode.EDIT) Icons.Default.Visibility else Icons.Default.Edit,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(if (viewerMode == ViewerMode.EDIT) R.string.mode_read else R.string.mode_edit),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }

                        var menuExpanded by remember { mutableStateOf(false) }
                        Box {
                            IconButton(
                                onClick = { menuExpanded = true },
                                modifier = Modifier.size(40.dp)
                            ) {
                                if (editCount > 0) {
                                    BadgedBox(badge = { Badge { Text("$editCount") } }) {
                                        Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.cd_more_options))
                                    }
                                } else {
                                    Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.cd_more_options))
                                }
                            }
                            DropdownMenu(
                                expanded = menuExpanded,
                                onDismissRequest = { menuExpanded = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.menu_open_another)) },
                                    leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null) },
                                    onClick = {
                                        menuExpanded = false
                                        requestLeave { filePicker.launch(DocumentType.supportedMimeTypes) }
                                    },
                                    enabled = !isEditing && !isSaving
                                )
                                HorizontalDivider()
                                if (viewerMode == ViewerMode.EDIT) {
                                    when (documentType) {
                                        DocumentType.PDF -> {
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.menu_add_text)) },
                                                leadingIcon = { Icon(Icons.Default.TextFields, contentDescription = null) },
                                                onClick = {
                                                    menuExpanded = false
                                                    showAddTextDialog = true
                                                },
                                                enabled = !isEditing && !isSaving
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.menu_add_page)) },
                                                leadingIcon = { Icon(Icons.Default.PostAdd, contentDescription = null) },
                                                onClick = {
                                                    menuExpanded = false
                                                    viewModel.addNewPage()
                                                },
                                                enabled = !isEditing && !isSaving && !isPageLoading
                                            )
                                            DropdownMenuItem(
                                                text = {
                                                    Text(
                                                        text = stringResource(R.string.menu_delete_page),
                                                        color = if (totalPages > 1) {
                                                            MaterialTheme.colorScheme.error
                                                        } else {
                                                            MaterialTheme.colorScheme.onSurfaceVariant
                                                        }
                                                    )
                                                },
                                                leadingIcon = {
                                                    Icon(
                                                        Icons.Default.Delete,
                                                        contentDescription = null,
                                                        tint = if (totalPages > 1) {
                                                            MaterialTheme.colorScheme.error
                                                        } else {
                                                            MaterialTheme.colorScheme.onSurfaceVariant
                                                        }
                                                    )
                                                },
                                                onClick = {
                                                    menuExpanded = false
                                                    showDeletePageDialog = true
                                                },
                                                enabled = totalPages > 1 && !isEditing && !isSaving && !isPageLoading
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.menu_page_texts)) },
                                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.List, contentDescription = null) },
                                                onClick = {
                                                    menuExpanded = false
                                                    showTextListSheet = true
                                                }
                                            )
                                        }
                                        DocumentType.DOCX -> {
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.menu_add_paragraph)) },
                                                leadingIcon = { Icon(Icons.Default.TextFields, contentDescription = null) },
                                                onClick = {
                                                    menuExpanded = false
                                                    showAddWordParagraphDialog = true
                                                },
                                                enabled = !isEditing && !isSaving
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.menu_add_table)) },
                                                leadingIcon = { Icon(Icons.Default.TableChart, contentDescription = null) },
                                                onClick = {
                                                    menuExpanded = false
                                                    viewModel.addWordTable()
                                                },
                                                enabled = !isEditing && !isSaving
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.menu_add_page)) },
                                                leadingIcon = { Icon(Icons.Default.PostAdd, contentDescription = null) },
                                                onClick = {
                                                    menuExpanded = false
                                                    viewModel.addWordPageBreak()
                                                },
                                                enabled = !isEditing && !isSaving
                                            )
                                        }
                                        DocumentType.XLSX -> {
                                            val activeSheet = excelWorkbook?.sheets?.getOrNull(activeSheetIndex)
                                            val lastDataRow = activeSheet?.cells?.keys?.maxOfOrNull { it.first } ?: 1
                                            val lastDataCol = activeSheet?.cells?.keys?.maxOfOrNull { it.second } ?: 0
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.menu_add_row_end)) },
                                                leadingIcon = { Icon(Icons.Default.Add, contentDescription = null) },
                                                onClick = {
                                                    menuExpanded = false
                                                    viewModel.addExcelRow(activeSheetIndex, lastDataRow)
                                                },
                                                enabled = !isEditing && !isSaving
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.menu_add_col_end)) },
                                                leadingIcon = { Icon(Icons.Default.GridOn, contentDescription = null) },
                                                onClick = {
                                                    menuExpanded = false
                                                    viewModel.addExcelColumn(activeSheetIndex, lastDataCol)
                                                },
                                                enabled = !isEditing && !isSaving
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.menu_add_sheet)) },
                                                leadingIcon = { Icon(Icons.Default.PostAdd, contentDescription = null) },
                                                onClick = {
                                                    menuExpanded = false
                                                    viewModel.addExcelSheet()
                                                },
                                                enabled = !isEditing && !isSaving
                                            )
                                        }
                                    }
                                }
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.menu_save_device)) },
                                    leadingIcon = { Icon(Icons.Default.Download, contentDescription = null) },
                                    onClick = {
                                        menuExpanded = false
                                        saveFileLauncher.launch(documentType.mimeType to viewModel.suggestedFileName())
                                    },
                                    enabled = !isEditing && !isSaving
                                )
                                if (documentType == DocumentType.DOCX || documentType == DocumentType.XLSX) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.menu_export_pdf)) },
                                        leadingIcon = { Icon(Icons.Default.SaveAlt, contentDescription = null) },
                                        onClick = {
                                            menuExpanded = false
                                            exportPdfLauncher.launch(
                                                "application/pdf" to viewModel.suggestedExportFileName("pdf")
                                            )
                                        },
                                        enabled = !isEditing && !isSaving
                                    )
                                }
                                if (documentType == DocumentType.XLSX) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.menu_export_csv)) },
                                        leadingIcon = { Icon(Icons.Default.TableChart, contentDescription = null) },
                                        onClick = {
                                            menuExpanded = false
                                            exportCsvLauncher.launch(
                                                "text/csv" to viewModel.suggestedExportFileName("csv")
                                            )
                                        },
                                        enabled = !isEditing && !isSaving
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.menu_print)) },
                                    leadingIcon = { Icon(Icons.Default.Print, contentDescription = null) },
                                    onClick = {
                                        menuExpanded = false
                                        val jobTitle = (loadState as? PdfLoadState.Success)?.title
                                            ?: context.getString(R.string.app_name)
                                        try {
                                            when (documentType) {
                                                DocumentType.PDF -> {
                                                    val pdfFile = viewModel.getWorkingFileForSharing()
                                                    if (pdfFile != null && pdfFile.exists()) {
                                                        DocumentPrintHelper.printPdf(context, pdfFile, jobTitle, totalPages)
                                                    } else {
                                                        Toast.makeText(
                                                            context,
                                                            context.getString(R.string.error_print_missing),
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                    }
                                                }
                                                DocumentType.DOCX -> {
                                                    val doc = wordDocument
                                                    if (doc != null) {
                                                        DocumentPrintHelper.printWord(context, doc, jobTitle)
                                                    } else {
                                                        Toast.makeText(
                                                            context,
                                                            context.getString(R.string.error_print_missing),
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                    }
                                                }
                                                DocumentType.XLSX -> {
                                                    val wb = excelWorkbook
                                                    if (wb != null) {
                                                        DocumentPrintHelper.printExcel(context, wb, activeSheetIndex, jobTitle)
                                                    } else {
                                                        Toast.makeText(
                                                            context,
                                                            context.getString(R.string.error_print_missing),
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                    }
                                                }
                                            }
                                        } catch (_: Exception) {
                                            Toast.makeText(
                                                context,
                                                context.getString(R.string.error_print_start),
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    },
                                    enabled = !isEditing && !isSaving
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.menu_share)) },
                                    leadingIcon = { Icon(Icons.Default.Share, contentDescription = null) },
                                    onClick = {
                                        menuExpanded = false
                                        viewModel.prepareShareFile { shareFile ->
                                            if (shareFile != null && shareFile.exists()) {
                                                try {
                                                    val uri = FileProvider.getUriForFile(
                                                        context,
                                                        "${context.packageName}.fileprovider",
                                                        shareFile
                                                    )
                                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                        type = documentType.mimeType
                                                        putExtra(Intent.EXTRA_STREAM, uri)
                                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                    }
                                                    context.startActivity(
                                                        Intent.createChooser(
                                                            shareIntent,
                                                            context.getString(R.string.share_chooser_title)
                                                        )
                                                    )
                                                } catch (_: Exception) {
                                                    Toast.makeText(
                                                        context,
                                                        context.getString(R.string.error_share_start),
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                            } else {
                                                Toast.makeText(
                                                    context,
                                                    context.getString(R.string.error_share_missing),
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        }
                                    },
                                    enabled = !isEditing && !isSaving
                                )
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.menu_theme)) },
                                    leadingIcon = { Icon(Icons.Default.DarkMode, contentDescription = null) },
                                    onClick = {
                                        menuExpanded = false
                                        showThemeDialog = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.menu_language)) },
                                    leadingIcon = { Icon(Icons.Default.Language, contentDescription = null) },
                                    onClick = {
                                        menuExpanded = false
                                        showLanguageDialog = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.menu_privacy_policy)) },
                                    leadingIcon = { Icon(Icons.Default.PrivacyTip, contentDescription = null) },
                                    onClick = {
                                        menuExpanded = false
                                        openPrivacyPolicy()
                                    }
                                )
                            }
                        }
                    } else {
                        IconButton(onClick = { filePicker.launch(DocumentType.supportedMimeTypes) }) {
                            Icon(Icons.Default.FolderOpen, contentDescription = stringResource(R.string.cd_open_document))
                        }
                        var homeMenuExpanded by remember { mutableStateOf(false) }
                        Box {
                            IconButton(onClick = { homeMenuExpanded = true }) {
                                Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.cd_more_options))
                            }
                            DropdownMenu(
                                expanded = homeMenuExpanded,
                                onDismissRequest = { homeMenuExpanded = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.menu_theme)) },
                                    leadingIcon = { Icon(Icons.Default.DarkMode, contentDescription = null) },
                                    onClick = {
                                        homeMenuExpanded = false
                                        showThemeDialog = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.menu_language)) },
                                    leadingIcon = { Icon(Icons.Default.Language, contentDescription = null) },
                                    onClick = {
                                        homeMenuExpanded = false
                                        showLanguageDialog = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.home_show_intro)) },
                                    leadingIcon = { Icon(Icons.Default.Info, contentDescription = null) },
                                    onClick = {
                                        homeMenuExpanded = false
                                        onShowOnboarding()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.menu_privacy_policy)) },
                                    leadingIcon = { Icon(Icons.Default.PrivacyTip, contentDescription = null) },
                                    onClick = {
                                        homeMenuExpanded = false
                                        openPrivacyPolicy()
                                    }
                                )
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        floatingActionButton = {
            if (loadState is PdfLoadState.Success && viewerMode == ViewerMode.EDIT && !isSaving) {
                when (documentType) {
                    DocumentType.PDF -> {
                        ExtendedFloatingActionButton(
                            onClick = { if (!isEditing && !isSaving) showAddTextDialog = true },
                            icon = { Icon(Icons.Default.Add, contentDescription = null) },
                            text = { Text(stringResource(R.string.fab_add_text)) },
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                    DocumentType.DOCX -> {
                        ExtendedFloatingActionButton(
                            onClick = { if (!isEditing && !isSaving) showAddWordParagraphDialog = true },
                            icon = { Icon(Icons.Default.Add, contentDescription = null) },
                            text = { Text(stringResource(R.string.fab_add_paragraph)) },
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                    DocumentType.XLSX -> Unit
                }
            }
        },
        bottomBar = {
            if (loadState is PdfLoadState.Success) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 3.dp
                ) {
                    when (documentType) {
                        DocumentType.PDF -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .navigationBarsPadding()
                                    .padding(horizontal = 16.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = { viewModel.setPage(currentPage - 1) },
                                        enabled = currentPage > 0 && !isPageLoading && !isEditing
                                    ) {
                                        Icon(Icons.Default.ChevronLeft, contentDescription = stringResource(R.string.cd_prev_page))
                                    }

                                    TextButton(
                                        onClick = { showGoToPageDialog = true },
                                        enabled = totalPages > 1 && !isPageLoading && !isEditing,
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        Text(
                                            text = "${currentPage + 1} / $totalPages",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }

                                    IconButton(
                                        onClick = { viewModel.setPage(currentPage + 1) },
                                        enabled = currentPage < totalPages - 1 && !isPageLoading && !isEditing
                                    ) {
                                        Icon(Icons.Default.ChevronRight, contentDescription = stringResource(R.string.cd_next_page))
                                    }
                                }

                                if (viewerMode == ViewerMode.EDIT) {
                                    FilledTonalButton(
                                        onClick = { viewModel.addNewPage() },
                                        enabled = !isEditing && !isPageLoading,
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        Icon(Icons.Default.PostAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(stringResource(R.string.btn_add_page), fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                        DocumentType.DOCX -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .navigationBarsPadding()
                                    .padding(horizontal = 16.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = { viewModel.setPage(currentPage - 1) },
                                        enabled = currentPage > 0 && !isEditing
                                    ) {
                                        Icon(Icons.Default.ChevronLeft, contentDescription = stringResource(R.string.cd_prev_page))
                                    }

                                    TextButton(
                                        onClick = { showGoToPageDialog = true },
                                        enabled = totalPages > 1 && !isEditing,
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        Text(
                                            text = "${currentPage + 1} / $totalPages",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }

                                    IconButton(
                                        onClick = { viewModel.setPage(currentPage + 1) },
                                        enabled = currentPage < totalPages - 1 && !isEditing
                                    ) {
                                        Icon(Icons.Default.ChevronRight, contentDescription = stringResource(R.string.cd_next_page))
                                    }
                                }

                                if (viewerMode == ViewerMode.EDIT) {
                                    FilledTonalButton(
                                        onClick = { viewModel.addWordPageBreak() },
                                        enabled = !isEditing,
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        Icon(Icons.Default.PostAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(stringResource(R.string.btn_add_page), fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                        DocumentType.XLSX -> {
                            val sheetsCount = excelWorkbook?.sheets?.size ?: 1
                            val activeSheet = excelWorkbook?.sheets?.getOrNull(activeSheetIndex)
                            val lastDataRow = activeSheet?.cells?.keys?.maxOfOrNull { it.first } ?: 1
                            val lastDataCol = activeSheet?.cells?.keys?.maxOfOrNull { it.second } ?: 0
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .navigationBarsPadding()
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = stringResource(R.string.sheet_counter, activeSheetIndex + 1, sheetsCount),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (viewerMode == ViewerMode.EDIT) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        FilledTonalButton(
                                            onClick = { viewModel.addExcelRow(activeSheetIndex, lastDataRow) },
                                            enabled = !isEditing,
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                        ) {
                                            Text(stringResource(R.string.btn_add_row_short), fontSize = 12.sp)
                                        }
                                        FilledTonalButton(
                                            onClick = { viewModel.addExcelColumn(activeSheetIndex, lastDataCol) },
                                            enabled = !isEditing,
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                        ) {
                                            Text(stringResource(R.string.btn_add_col_short), fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(bgColor),
            contentAlignment = Alignment.Center
        ) {
            when (val state = loadState) {
                is PdfLoadState.Idle -> {
                    WelcomeHomeScreen(
                        onOpenFile = { filePicker.launch(DocumentType.supportedMimeTypes) },
                        onCreateBlank = { docType -> viewModel.createBlankDocument(docType) },
                        onOpenPrivacyPolicy = openPrivacyPolicy
                    )
                }

                is PdfLoadState.Loading -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator()
                        Text(stringResource(R.string.loading_document), style = MaterialTheme.typography.bodyMedium)
                    }
                }

                is PdfLoadState.Error -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier.padding(32.dp)
                    ) {
                        Icon(
                            Icons.Default.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(56.dp)
                        )
                        Text(
                            text = state.message,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
                        ) {
                            OutlinedButton(
                                onClick = { viewModel.closeDocument() },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                modifier = Modifier.weight(1f, fill = false)
                            ) {
                                Text(
                                    text = stringResource(R.string.btn_go_home),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Button(
                                onClick = { filePicker.launch(DocumentType.supportedMimeTypes) },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                modifier = Modifier.weight(1f, fill = false)
                            ) {
                                Text(
                                    text = stringResource(R.string.btn_open_different),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                is PdfLoadState.Success -> {
                    Column(modifier = Modifier.fillMaxSize()) {
                        AnimatedVisibility(visible = isSearchOpen) {
                            val searchFocusRequester = remember { FocusRequester() }
                            LaunchedEffect(isSearchOpen) {
                                if (isSearchOpen) {
                                    try { searchFocusRequester.requestFocus() } catch (_: Exception) {}
                                }
                            }
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                tonalElevation = 2.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    OutlinedTextField(
                                        value = searchQuery,
                                        onValueChange = { viewModel.updateSearchQuery(it) },
                                        placeholder = { Text(stringResource(R.string.search_placeholder), maxLines = 1) },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                        keyboardActions = KeyboardActions(onSearch = { viewModel.nextSearchMatch() }),
                                        modifier = Modifier
                                            .weight(1f)
                                            .focusRequester(searchFocusRequester)
                                    )
                                    val counterText = when {
                                        searchQuery.isBlank() -> ""
                                        searchMatches.isEmpty() -> stringResource(R.string.search_no_results)
                                        else -> stringResource(R.string.search_counter, activeSearchIndex + 1, searchMatches.size)
                                    }
                                    if (counterText.isNotEmpty()) {
                                        Text(
                                            text = counterText,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1
                                        )
                                    }
                                    IconButton(
                                        onClick = { viewModel.prevSearchMatch() },
                                        enabled = searchMatches.isNotEmpty(),
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.KeyboardArrowUp,
                                            contentDescription = stringResource(R.string.cd_prev_match)
                                        )
                                    }
                                    IconButton(
                                        onClick = { viewModel.nextSearchMatch() },
                                        enabled = searchMatches.isNotEmpty(),
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.KeyboardArrowDown,
                                            contentDescription = stringResource(R.string.cd_next_match)
                                        )
                                    }
                                    IconButton(
                                        onClick = { viewModel.closeSearch() },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Close,
                                            contentDescription = stringResource(R.string.cd_close_search)
                                        )
                                    }
                                }
                            }
                        }

                        AnimatedVisibility(visible = viewerMode == ViewerMode.EDIT) {
                            val hintText = stringResource(
                                when (documentType) {
                                    DocumentType.PDF -> R.string.hint_edit_pdf
                                    DocumentType.DOCX -> R.string.hint_edit_docx
                                    DocumentType.XLSX -> R.string.hint_edit_xlsx
                                }
                            )
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Icon(
                                        Icons.Default.TouchApp,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = hintText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }

                        AnimatedVisibility(visible = isEditing && !isPageLoading) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }

                        AnimatedVisibility(visible = isPageLoading) {
                            Column {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                Text(
                                    text = stringResource(R.string.page_preparing),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                                )
                            }
                        }

                        Box(modifier = Modifier.weight(1f)) {
                            when (documentType) {
                                DocumentType.PDF -> {
                                    if (totalPages > 0) {
                                        PdfDocumentScrollView(
                                            documentSessionId = documentSessionId,
                                            totalPages = totalPages,
                                            pageBitmaps = pageBitmaps,
                                            pageBlocksMap = pageBlocksMap,
                                            pageAspectRatios = pageAspectRatios,
                                            viewerMode = viewerMode,
                                            scrollToPageRequest = pdfScrollRequest,
                                            highlightedBlockId = activeSearchMatch?.itemId,
                                            onRequestPage = { pageIndex ->
                                                viewModel.ensurePdfPageLoaded(pageIndex)
                                            },
                                            onVisiblePageChanged = { pageIndex ->
                                                viewModel.onPdfVisiblePageChanged(pageIndex)
                                            },
                                            onBlockClick = { block ->
                                                if (!isEditing && !isSaving) viewModel.selectBlock(block)
                                            },
                                            onBlockMoved = { block, newNormX, newNormY ->
                                                viewModel.moveTextBlock(block, newNormX, newNormY)
                                            }
                                        )
                                    }
                                }
                                DocumentType.DOCX -> {
                                    wordDocument?.let { doc ->
                                        WordDocumentView(
                                            documentSessionId = documentSessionId,
                                            document = doc,
                                            viewerMode = viewerMode,
                                            isEditing = isEditing || isSaving,
                                            scrollToPageRequest = wordScrollRequest,
                                            highlightedElementId = activeSearchMatch?.itemId,
                                            onVisiblePageChanged = { viewModel.onWordVisiblePageChanged(it) },
                                            onUpdateParagraph = { bodyIndex, newText, isBold, isItalic, isUnderline, alignment, headingLevel, colorHex ->
                                                viewModel.updateWordParagraph(
                                                    bodyIndex = bodyIndex,
                                                    newText = newText,
                                                    isBold = isBold,
                                                    isItalic = isItalic,
                                                    isUnderline = isUnderline,
                                                    alignment = alignment,
                                                    headingLevel = headingLevel,
                                                    colorHex = colorHex
                                                )
                                            },
                                            onDeleteElement = { bodyIndex ->
                                                viewModel.deleteWordElement(bodyIndex)
                                            },
                                            onUpdateTableCell = { bodyIndex, rowIndex, colIndex, newText ->
                                                viewModel.updateWordTableCell(bodyIndex, rowIndex, colIndex, newText)
                                            }
                                        )
                                    }
                                }
                                DocumentType.XLSX -> {
                                    excelWorkbook?.let { workbook ->
                                        ExcelWorkbookView(
                                            documentSessionId = documentSessionId,
                                            workbook = workbook,
                                            activeSheetIndex = activeSheetIndex,
                                            viewerMode = viewerMode,
                                            isEditing = isEditing || isSaving,
                                            highlightedCell = activeSearchMatch
                                                ?.takeIf { it.sheetIndex == activeSheetIndex }
                                                ?.let { it.row to it.col },
                                            onSelectSheet = { viewModel.selectExcelSheet(it) },
                                            onUpdateCell = { sheetIdx, row, col, newValue ->
                                                viewModel.updateExcelCell(sheetIdx, row, col, newValue)
                                            },
                                            onEditCell = { sheetIdx, row, col, newValue, format ->
                                                viewModel.editExcelCell(sheetIdx, row, col, newValue, format)
                                            },
                                            onAddRow = { sheetIdx, afterRow ->
                                                viewModel.addExcelRow(sheetIdx, afterRow)
                                            },
                                            onDeleteRow = { sheetIdx, row ->
                                                viewModel.deleteExcelRow(sheetIdx, row)
                                            },
                                            onAddColumn = { sheetIdx, afterCol ->
                                                viewModel.addExcelColumn(sheetIdx, afterCol)
                                            },
                                            onDeleteColumn = { sheetIdx, col ->
                                                viewModel.deleteExcelColumn(sheetIdx, col)
                                            },
                                            onAddSheet = { viewModel.addExcelSheet() },
                                            onSortColumn = { sheetIdx, col, asc ->
                                                viewModel.sortExcelColumn(sheetIdx, col, asc)
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (isSaving) {
                Surface(
                    color = Color.Black.copy(alpha = 0.5f),
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {}
                        )
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Card(
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                        ) {
                            Row(
                                modifier = Modifier.padding(24.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(28.dp))
                                Text(stringResource(R.string.saving_document, docTypeLabel))
                            }
                        }
                    }
                }
            }
        }
    }

    if (showThemeDialog) {
        val options = listOf(
            AppThemeMode.SYSTEM to stringResource(R.string.theme_system),
            AppThemeMode.LIGHT to stringResource(R.string.theme_light),
            AppThemeMode.DARK to stringResource(R.string.theme_dark)
        )
        AlertDialog(
            onDismissRequest = { showThemeDialog = false },
            title = { Text(stringResource(R.string.theme_dialog_title)) },
            text = {
                Column {
                    options.forEach { (mode, label) ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onThemeModeChange(mode)
                                    showThemeDialog = false
                                }
                                .padding(vertical = 8.dp)
                        ) {
                            RadioButton(
                                selected = themeMode == mode,
                                onClick = {
                                    onThemeModeChange(mode)
                                    showThemeDialog = false
                                }
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(text = label, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showThemeDialog = false }) {
                    Text(stringResource(R.string.action_close))
                }
            }
        )
    }

    if (showLanguageDialog) {
        val options = listOf(
            AppLanguage.SYSTEM to stringResource(R.string.language_system),
            AppLanguage.TURKISH to stringResource(R.string.language_turkish),
            AppLanguage.ENGLISH to stringResource(R.string.language_english)
        )
        AlertDialog(
            onDismissRequest = { showLanguageDialog = false },
            title = { Text(stringResource(R.string.language_dialog_title)) },
            text = {
                Column {
                    options.forEach { (lang, label) ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showLanguageDialog = false
                                    onLanguageChange(lang)
                                }
                                .padding(vertical = 8.dp)
                        ) {
                            RadioButton(
                                selected = language == lang,
                                onClick = {
                                    showLanguageDialog = false
                                    onLanguageChange(lang)
                                }
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(text = label, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showLanguageDialog = false }) {
                    Text(stringResource(R.string.action_close))
                }
            }
        )
    }

    pendingLeaveAction?.let { leaveAction ->
        AlertDialog(
            onDismissRequest = { pendingLeaveAction = null },
            icon = { Icon(Icons.Default.Warning, contentDescription = null) },
            title = { Text(stringResource(R.string.dialog_unsaved_title)) },
            text = { Text(stringResource(R.string.dialog_unsaved_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingLeaveAction = null
                        afterSaveAction = leaveAction
                        saveFileLauncher.launch(documentType.mimeType to viewModel.suggestedFileName())
                    }
                ) { Text(stringResource(R.string.action_save), maxLines = 1) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { pendingLeaveAction = null }) {
                        Text(stringResource(R.string.action_cancel), maxLines = 1)
                    }
                    TextButton(
                        onClick = {
                            pendingLeaveAction = null
                            leaveAction()
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                    ) {
                        Text(
                            text = stringResource(R.string.action_discard_continue),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        )
    }

    if (showGoToPageDialog) {
        var pageInput by remember { mutableStateOf((currentPage + 1).toString()) }
        val targetPage = pageInput.toIntOrNull()
        val isValidPage = targetPage != null && targetPage in 1..totalPages
        val focusRequester = remember { FocusRequester() }
        val goToPage = {
            if (isValidPage && targetPage != null) {
                showGoToPageDialog = false
                viewModel.setPage(targetPage - 1)
            }
        }
        LaunchedEffect(Unit) {
            try { focusRequester.requestFocus() } catch (_: Exception) {}
        }
        AlertDialog(
            onDismissRequest = { showGoToPageDialog = false },
            title = { Text(stringResource(R.string.dialog_goto_page_title)) },
            text = {
                val showError = pageInput.isNotEmpty() && !isValidPage
                OutlinedTextField(
                    value = pageInput,
                    onValueChange = { pageInput = it.filter(Char::isDigit).take(6) },
                    label = { Text(stringResource(R.string.dialog_goto_page_label, totalPages)) },
                    singleLine = true,
                    isError = showError,
                    supportingText = if (showError) {
                        { Text(stringResource(R.string.dialog_goto_page_error, totalPages)) }
                    } else {
                        null
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { goToPage() }),
                    modifier = Modifier.focusRequester(focusRequester)
                )
            },
            confirmButton = {
                TextButton(onClick = { goToPage() }, enabled = isValidPage) {
                    Text(stringResource(R.string.action_go))
                }
            },
            dismissButton = {
                TextButton(onClick = { showGoToPageDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    passwordPrompt?.let { prompt ->
        var passwordInput by remember { mutableStateOf("") }
        var passwordVisible by remember { mutableStateOf(false) }
        val focusRequester = remember { FocusRequester() }
        val submit = {
            if (passwordInput.isNotEmpty() && !prompt.checking) viewModel.submitPdfPassword(passwordInput)
        }
        LaunchedEffect(Unit) {
            try { focusRequester.requestFocus() } catch (_: Exception) {}
        }
        AlertDialog(
            onDismissRequest = { if (!prompt.checking) viewModel.cancelPdfPassword() },
            title = { Text(stringResource(R.string.dialog_pdf_password_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.dialog_pdf_password_message), style = MaterialTheme.typography.bodyMedium)
                    OutlinedTextField(
                        value = passwordInput,
                        onValueChange = { passwordInput = it },
                        label = { Text(stringResource(R.string.dialog_pdf_password_label)) },
                        singleLine = true,
                        enabled = !prompt.checking,
                        isError = prompt.wrongPassword,
                        supportingText = if (prompt.wrongPassword) {
                            { Text(stringResource(R.string.dialog_pdf_password_wrong)) }
                        } else {
                            null
                        },
                        visualTransformation = if (passwordVisible) {
                            androidx.compose.ui.text.input.VisualTransformation.None
                        } else {
                            androidx.compose.ui.text.input.PasswordVisualTransformation()
                        },
                        trailingIcon = {
                            IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                Icon(
                                    imageVector = if (passwordVisible) {
                                        Icons.Default.VisibilityOff
                                    } else {
                                        Icons.Default.Visibility
                                    },
                                    contentDescription = stringResource(
                                        if (passwordVisible) R.string.cd_hide_password else R.string.cd_show_password
                                    )
                                )
                            }
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submit() }),
                        modifier = Modifier.fillMaxWidth().focusRequester(focusRequester)
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { submit() }, enabled = passwordInput.isNotEmpty() && !prompt.checking) {
                    if (prompt.checking) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Text(stringResource(R.string.action_unlock))
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.cancelPdfPassword() }, enabled = !prompt.checking) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    selectedBlock?.let { block ->
        TextEditDialog(
            block = block,
            onDismiss = { viewModel.selectBlock(null) },
            onSaveEdit = { newText, isRemoved, isBold, isItalic, isUnderline, colorRgb, fontSizeOverride, horizontalAlign ->
                viewModel.applyEdit(
                    block = block,
                    newText = newText,
                    isRemoved = isRemoved,
                    isBold = isBold,
                    isItalic = isItalic,
                    isUnderline = isUnderline,
                    colorRgb = colorRgb,
                    fontSizeOverride = fontSizeOverride,
                    horizontalAlign = horizontalAlign
                )
            }
        )
    }

    if (showAddTextDialog) {
        AddTextDialog(
            onDismiss = { showAddTextDialog = false },
            onAddText = { text, fontSize, isBold, isItalic, isUnderline, colorRgb, horizontalAlign ->
                showAddTextDialog = false
                viewModel.addNewText(
                    text = text,
                    fontSize = fontSize,
                    isBold = isBold,
                    isItalic = isItalic,
                    isUnderline = isUnderline,
                    colorRgb = colorRgb,
                    horizontalAlign = horizontalAlign
                )
            }
        )
    }

    if (showDeletePageDialog) {
        AlertDialog(
            onDismissRequest = { showDeletePageDialog = false },
            icon = { Icon(Icons.Default.Delete, contentDescription = null) },
            title = { Text(stringResource(R.string.dialog_delete_page_title)) },
            text = { Text(stringResource(R.string.dialog_delete_page_body, currentPage + 1)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeletePageDialog = false
                        viewModel.deleteCurrentPage()
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { showDeletePageDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    if (showAddWordParagraphDialog) {
        var paragraphInput by remember { mutableStateOf("") }
        var isBold by remember { mutableStateOf(false) }
        var isItalic by remember { mutableStateOf(false) }
        var isUnderline by remember { mutableStateOf(false) }
        var headingLevel by remember { mutableIntStateOf(0) }
        var alignment by remember { mutableStateOf("left") }
        var colorRgb by remember { mutableIntStateOf(0x000000) }
        val focusRequester = remember { FocusRequester() }
        LaunchedEffect(Unit) {
            try { focusRequester.requestFocus() } catch (_: Exception) {}
        }
        AlertDialog(
            onDismissRequest = { showAddWordParagraphDialog = false },
            title = { Text(stringResource(R.string.dialog_add_paragraph_title)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = paragraphInput,
                        onValueChange = { paragraphInput = it },
                        label = { Text(stringResource(R.string.dialog_add_paragraph_label)) },
                        minLines = 3,
                        maxLines = 6,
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
                        styles.forEach { (lvl, lbl) ->
                            FilterChip(
                                selected = headingLevel == lvl,
                                onClick = { headingLevel = lvl },
                                label = { Text(lbl, maxLines = 1) }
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
                        aligns.forEach { (key, lbl) ->
                            FilterChip(
                                selected = alignment == key,
                                onClick = { alignment = key },
                                label = { Text(lbl, maxLines = 1) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showAddWordParagraphDialog = false
                        viewModel.addWordParagraph(
                            text = paragraphInput,
                            isBold = isBold,
                            isItalic = isItalic,
                            isUnderline = isUnderline,
                            alignment = alignment,
                            headingLevel = headingLevel,
                            colorHex = colorRgbToHex(colorRgb)
                        )
                    },
                    enabled = paragraphInput.isNotBlank()
                ) { Text(stringResource(R.string.action_add)) }
            },
            dismissButton = {
                TextButton(onClick = { showAddWordParagraphDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    if (showTextListSheet) {
        ModalBottomSheet(
            onDismissRequest = { showTextListSheet = false }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 12.dp)
            ) {
                Text(
                    text = stringResource(R.string.sheet_page_texts_title, textBlocks.size),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(bottom = 12.dp)
                )

                if (textBlocks.isEmpty()) {
                    Text(
                        text = stringResource(R.string.sheet_page_texts_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 420.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(textBlocks, key = { it.id }) { block ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showTextListSheet = false
                                        viewModel.selectBlock(block)
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = block.text,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Icon(
                                        Icons.Default.Edit,
                                        contentDescription = stringResource(R.string.cd_edit),
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun WelcomeHomeScreen(
    onOpenFile: () -> Unit,
    onCreateBlank: (DocumentType) -> Unit,
    onOpenPrivacyPolicy: () -> Unit
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(76.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.Description,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(38.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold
            )

            Spacer(modifier = Modifier.height(8.dp))

            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.tertiaryContainer
            ) {
                Text(
                    text = stringResource(R.string.home_badge),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = stringResource(R.string.home_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 12.dp)
            )

            Spacer(modifier = Modifier.height(26.dp))

            Button(
                onClick = onOpenFile,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Default.FolderOpen, contentDescription = null)
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = stringResource(R.string.home_pick_document),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = stringResource(R.string.home_create_new_title),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { onCreateBlank(DocumentType.PDF) },
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.PostAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.doc_type_pdf), maxLines = 1, softWrap = false)
                }
                OutlinedButton(
                    onClick = { onCreateBlank(DocumentType.DOCX) },
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.doc_type_word), maxLines = 1, softWrap = false)
                }
                OutlinedButton(
                    onClick = { onCreateBlank(DocumentType.XLSX) },
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.GridOn, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.doc_type_excel), maxLines = 1, softWrap = false)
                }
            }

            Spacer(modifier = Modifier.height(22.dp))

            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    FeatureRow(
                        icon = Icons.Default.Visibility,
                        text = stringResource(R.string.home_feature_offline)
                    )
                    FeatureRow(
                        icon = Icons.Default.TouchApp,
                        text = stringResource(R.string.home_feature_edit)
                    )
                    FeatureRow(
                        icon = Icons.Default.SaveAlt,
                        text = stringResource(R.string.home_feature_save)
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            TextButton(onClick = onOpenPrivacyPolicy) {
                Icon(
                    imageVector = Icons.Default.PrivacyTip,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.menu_privacy_policy),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun FeatureRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
