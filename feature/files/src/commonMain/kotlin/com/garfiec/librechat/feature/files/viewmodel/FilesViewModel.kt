package com.garfiec.librechat.feature.files.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.common.BackendVersion
import com.garfiec.librechat.core.common.identity.cleanServerUrl
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.getOrNull
import com.garfiec.librechat.core.data.datastore.ServerDataStore
import com.garfiec.librechat.core.data.datastore.SettingsDataStore
import com.garfiec.librechat.core.data.pdf.PdfPasswordProtectedException
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.ConversationRepository
import com.garfiec.librechat.core.data.repository.FileRepository
import com.garfiec.librechat.core.logging.redact.LogRedactor
import com.garfiec.librechat.core.model.FileObject
import com.garfiec.librechat.core.model.request.DeleteFileEntry
import com.garfiec.librechat.core.model.response.FileListPage
import com.garfiec.librechat.core.model.response.FileListSortBy
import com.garfiec.librechat.core.model.response.FileUploadConfig
import com.garfiec.librechat.core.model.response.pickerMimeTypes
import com.garfiec.librechat.core.ui.components.PdfPasswordPromptUi
import com.garfiec.librechat.core.ui.media.MediaItem
import com.garfiec.librechat.core.ui.media.MediaPreviewState
import com.garfiec.librechat.core.ui.platform.formatFileSize
import com.garfiec.librechat.feature.files.FileDisplayData
import com.garfiec.librechat.feature.files.FilePreviewDisplayData
import com.garfiec.librechat.feature.files.platform.FileReader
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@Suppress("TooManyFunctions", "LargeClass") // debt: 35 functions
class FilesViewModel(
    private val fileRepository: FileRepository,
    private val configRepository: ConfigRepository,
    private val conversationRepository: ConversationRepository,
    private val fileReader: FileReader,
    private val serverDataStore: ServerDataStore,
    private val settingsDataStore: SettingsDataStore,
    private val ioDispatcher: CoroutineDispatcher,
) : ViewModel() {

    private val _files = MutableStateFlow<List<FileObject>>(emptyList())

    // Type filter is session-local (resets to All on relaunch, by design).
    private val _selectedFilter = MutableStateFlow(FileTypeFilter.ALL)

    // Sort and view mode are optimistic local state (the UI source of truth) written through to
    // DataStore and hydrated from it once in init. They start null ("not yet hydrated"): the default
    // is shown for the brief window until the persisted value loads, and the seed uses
    // update { it ?: ... } so a change made in that window wins over the incoming persisted value.
    private val _sort = MutableStateFlow<SortSpec?>(null)
    private val _viewMode = MutableStateFlow<FileViewMode?>(null)

    private val _transientState = MutableStateFlow(TransientState())

    private val trash = FileTrashController(
        scope = viewModelScope,
        fileRepository = fileRepository,
        listed = _files,
        onNotice = { notice -> updateTransient { copy(notice = notice) } },
        onRestored = { loadFirstPage(refreshing = true) },
    )

    private val catalog = FileCatalogController(
        scope = viewModelScope,
        fileRepository = fileRepository,
        onError = { message -> updateTransient { copy(error = message ?: "Failed to load files") } },
    )

    private val catalogAvailable: StateFlow<Boolean> = configRepository.detectedBackend
        .map { BackendVersion.supportsFeature(it, CATALOG_MIN_VERSION, CATALOG_LANDED) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val trashAvailable: StateFlow<Boolean> = configRepository.detectedBackend
        .map { BackendVersion.supportsFeature(it, TRASH_MIN_VERSION, TRASH_LANDED) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val trashView: Flow<TrashView> = combine(trashAvailable, trash.state, trash.pendingUndo, ::TrashView)

    // Null until the file config loads, so the picker is unrestricted for that first window
    // rather than briefly hiding types the server actually accepts.
    private val _fileConfig = MutableStateFlow<FileUploadConfig?>(null)

    // Combined with the live detected version (not a one-shot read) so a backend-version
    // detection that resolves after the config load still updates the version-gated entries
    // (e.g. .potx at >= 0.8.8-rc1) — mirrors the chat side's reactive gates
    // (FeatureGatesState.backendVersion).
    private val pickerMimeTypes: Flow<List<String>> = combine(
        _fileConfig,
        configRepository.detectedBackendVersion,
    ) { config, serverVersion ->
        config?.pickerMimeTypes(serverVersion = serverVersion) ?: emptyList()
    }

    /** Cache display data by fileId to avoid re-running formatFileSize on every emission. */
    private val displayDataCache = mutableMapOf<String, FileDisplayData>()

    /**
     * Every filter's sorted display list, derived only from the inputs that affect it. Kept
     * separate from [_transientState] so that purely-overlay changes (opening/closing the image
     * viewer, upload progress, selection) don't re-run filter+sort over the whole file list, and
     * from [_selectedFilter] so that swiping between filters doesn't either.
     */
    private val pages: Flow<Pages> = combine(_files, _sort, catalogView()) { files, sortOrNull, catalogState ->
        val sort = sortOrNull ?: DefaultSort
        val byFilter = if (catalogState != null) {
            // The server's order (newest first), each page its own query. A page not answered yet is
            // absent, so the pager draws it loading rather than empty.
            CATALOG_FILTERS.mapNotNull { filter ->
                val list = catalogState.lists[filter]?.takeUnless { it.loading } ?: return@mapNotNull null
                filter to list.files.map { file -> displayDataCache.getOrPut(file.fileId) { file.toDisplayData() } }
            }.toMap()
        } else {
            val sorted = sortFiles(files, sort.field, sort.order)
                .map { file -> displayDataCache.getOrPut(file.fileId) { file.toDisplayData() } }
            FileTypeFilter.entries.associateWith { filter -> sorted.filter { filter.matches(it.type) } }
        }
        Pages(
            files = byFilter,
            hasFiles = files.isNotEmpty(),
            sortField = sort.field,
            sortOrder = sort.order,
            catalog = catalogState,
        )
    }

    /** The catalog's state while the picker searches the server, else null. */
    private fun catalogView(): Flow<CatalogState?> =
        combine(catalog.state, _transientState.map { it.usesCatalog }.distinctUntilChanged()) { state, uses -> state.takeIf { uses } }

    private val displayList: Flow<DisplayList> = combine(pages, _selectedFilter) { pages, filter ->
        val catalogList = pages.catalog?.lists?.get(filter)
        DisplayList(
            files = pages.files[filter].orEmpty(),
            byFilter = pages.files,
            hasFiles = if (pages.catalog != null) catalogList?.files?.isNotEmpty() == true else pages.hasFiles,
            catalog = pages.catalog?.let { CatalogPage(it.query, catalogList ?: CatalogList()) },
            filter = filter,
            sortField = pages.sortField,
            sortOrder = pages.sortOrder,
        )
    }

    val uiState: StateFlow<FilesUiState> = combine(
        displayList,
        _transientState,
        _viewMode,
        pickerMimeTypes,
        trashView,
    ) { list, transient, mode, pickerMimeTypes, trashView ->
        val catalogPage = list.catalog?.list
        FilesUiState(
            displayFiles = list.files,
            filesByFilter = list.byFilter,
            isLoading = catalogPage?.loading ?: transient.isLoading,
            isRefreshing = catalogPage?.refreshing ?: transient.isRefreshing,
            canLoadMore = if (catalogPage != null) {
                catalogPage.nextCursor != null && !catalogPage.loadMoreFailed
            } else {
                transient.nextCursor != null && !transient.loadMoreFailed
            },
            isLoadingMore = catalogPage?.loadingMore ?: transient.isLoadingMore,
            isUploading = transient.isUploading,
            uploadFilename = transient.uploadFilename,
            uploadProgress = transient.uploadProgress,
            error = transient.error,
            selectedFilter = list.filter,
            isSelectionMode = transient.isSelectionMode,
            isPickerMode = transient.isPickerMode,
            selectedFileIds = transient.selectedFileIds,
            sortField = list.sortField,
            sortOrder = list.sortOrder,
            previewFile = transient.previewFile,
            mediaPreview = transient.mediaPreview,
            hasFiles = list.hasFiles,
            viewMode = mode ?: FileViewMode.GRID,
            pdfPasswordPrompt = transient.pdfPasswordPrompt,
            pickerMimeTypes = pickerMimeTypes,
            trashAvailable = trashView.available,
            trash = trashView.page,
            trashUndo = trashView.undo,
            notice = transient.notice,
            catalogSearch = list.catalog?.query,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = FilesUiState(),
    )

    init {
        viewModelScope.launch {
            val field = FileSortField.fromString(settingsDataStore.filesSortField.first())
            val order = FileSortOrder.fromString(settingsDataStore.filesSortOrder.first())
            _sort.update { it ?: SortSpec(field, order) }
        }
        viewModelScope.launch {
            val mode = FileViewMode.fromString(settingsDataStore.filesViewMode.first())
            _viewMode.update { it ?: mode }
        }
        viewModelScope.launch { conversationRepository.filesTrashed.reloadWhileMoving(::refresh) }
        viewModelScope.launch {
            // Best-effort: a config that fails to load just leaves the picker unrestricted.
            _fileConfig.value = fileRepository.getFileConfig().getOrNull()
        }
        viewModelScope.launch {
            trashAvailable.first { it }
            if (!_transientState.value.isPickerMode) trash.loadCount()
        }
        loadFiles()
    }

    fun loadFiles() {
        if (_transientState.value.usesCatalog) return catalog.refresh()
        loadFirstPage(refreshing = false)
    }

    fun refresh() {
        if (_transientState.value.usesCatalog) return catalog.refresh()
        loadFirstPage(refreshing = true)
        if (trashAvailable.value) trash.markStale()
    }

    private var loadMoreJob: Job? = null
    private var firstPageJob: Job? = null

    private fun loadFirstPage(refreshing: Boolean) {
        firstPageJob?.cancel()
        loadMoreJob?.cancel()
        updateTransient {
            if (refreshing) {
                copy(isRefreshing = true, isLoading = false, isLoadingMore = false)
            } else {
                copy(isLoading = true, isRefreshing = false, isLoadingMore = false, error = null)
            }
        }
        firstPageJob = viewModelScope.launch {
            when (val result = fetchFirstPage()) {
                is Result.Success -> {
                    displayDataCache.clear()
                    _files.value = result.data.files
                    updateTransient {
                        copy(
                            isLoading = false,
                            isRefreshing = false,
                            nextCursor = result.data.nextCursor,
                            loadMoreFailed = false,
                            error = null,
                        )
                    }
                }
                is Result.Error -> {
                    updateTransient {
                        copy(
                            isLoading = false,
                            isRefreshing = false,
                            error = result.message ?: if (refreshing) "Failed to refresh files" else "Failed to load files",
                        )
                    }
                }
                is Result.Loading -> { /* no-op */ }
            }
        }
    }

    /** A server older than paging answers the whole list as one page. */
    private suspend fun fetchFirstPage(): Result<FileListPage> {
        if (!pagesList()) {
            return when (val result = fileRepository.getFiles()) {
                is Result.Success -> Result.Success(FileListPage(files = result.data))
                is Result.Error -> result
                is Result.Loading -> result
            }
        }
        // The first page is in the server's order, so wait for the stored sort.
        val sort = _sort.filterNotNull().first()
        return fileRepository.getFilesPage(cursor = null, sortBy = sort.field.serverSortBy(), descending = sort.descending)
    }

    private fun pagesList(): Boolean =
        BackendVersion.supportsFeature(configRepository.detectedBackend.value, PAGED_LIST_MIN_VERSION, PAGED_LIST_LANDED)

    /** Appends the next page; a failure stops paging until the next refresh. */
    fun loadMore() {
        val state = _transientState.value
        if (state.usesCatalog) return catalog.loadMore()
        val cursor = state.nextCursor ?: return
        if (state.isLoadingMore || state.loadMoreFailed || state.isLoading || state.isRefreshing) return
        val sort = _sort.value ?: DefaultSort
        updateTransient { copy(isLoadingMore = true) }
        loadMoreJob = viewModelScope.launch {
            when (val result = fileRepository.getFilesPage(cursor, sort.field.serverSortBy(), sort.descending)) {
                is Result.Success -> {
                    // An upload made since the first page is already at the top.
                    val known = _files.value.mapTo(HashSet()) { it.fileId }
                    _files.value = _files.value + result.data.files.filter { it.fileId !in known }
                    updateTransient { copy(isLoadingMore = false, nextCursor = result.data.nextCursor) }
                }
                is Result.Error -> updateTransient {
                    copy(isLoadingMore = false, loadMoreFailed = true, error = result.message ?: "Failed to load files")
                }
                is Result.Loading -> { /* no-op */ }
            }
        }
    }

    private var uploadJob: Job? = null

    /** The picked PDF behind [FilesUiState.pdfPasswordPrompt], kept out of the UI state. */
    private var pendingPdfRef: Any? = null

    /**
     * Upload a file from a platform-specific file reference.
     * On Android this is a Uri; on iOS it will be an NSURL.
     */
    @OptIn(ExperimentalUuidApi::class)
    fun uploadFile(fileRef: Any, pdfPassword: String? = null) {
        uploadJob?.cancel()
        lateinit var thisJob: Job
        thisJob = viewModelScope.launch(ioDispatcher) {
            val filename = fileReader.getFileName(fileRef) ?: "upload"
            updateTransient {
                copy(
                    isUploading = true,
                    uploadFilename = filename,
                    uploadProgress = null,
                    error = null,
                    pdfPasswordPrompt = null,
                )
            }
            val mimeType = fileReader.getMimeType(fileRef) ?: "application/octet-stream"
            val bytes = fileReader.readBytes(fileRef)
            if (bytes == null) {
                Logger.e { "uploadFile: could not read bytes from file reference" }
                updateTransient {
                    copy(
                        isUploading = false,
                        uploadFilename = "",
                        uploadProgress = null,
                        error = "Could not read file",
                    )
                }
                return@launch
            }

            val fileId = Uuid.random().toString()
            Logger.d {
                "uploadFile: filename=${LogRedactor.redactFileName(filename)}, mimeType=$mimeType, " +
                    "size=${bytes.size}, fileId=$fileId"
            }

            when (val result = fileRepository.uploadFile(
                bytes = bytes,
                filename = filename,
                type = mimeType,
                fileId = fileId,
                endpoint = "agents",
                // Gate progress writes on the launching job: a tardy onProgress
                // from a cancelled upload must not overwrite the new upload's state.
                onProgress = { pct ->
                    if (thisJob.isActive) updateTransient { copy(uploadProgress = pct) }
                },
                pdfPassword = pdfPassword,
            )) {
                is Result.Success -> {
                    Logger.d { "uploadFile: success -- serverFileId=${result.data.fileId}" }
                    _files.value = listOf(result.data) + _files.value
                    updateTransient {
                        copy(
                            isUploading = false,
                            uploadFilename = "",
                            uploadProgress = null,
                        )
                    }
                }
                is Result.Error -> {
                    val locked = result.exception as? PdfPasswordProtectedException
                    if (locked != null) {
                        pendingPdfRef = fileRef
                    } else {
                        Logger.e(result.exception) { "uploadFile: server error -- ${result.message}" }
                    }
                    updateTransient {
                        copy(
                            isUploading = false,
                            uploadFilename = "",
                            uploadProgress = null,
                            error = if (locked != null) null else result.message ?: "Upload failed",
                            pdfPasswordPrompt = locked?.let { PdfPasswordPromptUi(filename, it.incorrectPassword) },
                        )
                    }
                }
                is Result.Loading -> { /* no-op */ }
            }
        }
        uploadJob = thisJob
    }

    /** Uploads the prompted PDF again, decrypting it on-device with [password]. */
    fun submitPdfPassword(password: String) {
        val fileRef = pendingPdfRef ?: return
        pendingPdfRef = null
        uploadFile(fileRef, pdfPassword = password)
    }

    fun dismissPdfPassword() {
        pendingPdfRef = null
        updateTransient { copy(pdfPasswordPrompt = null) }
    }

    fun cancelUpload() {
        uploadJob?.cancel()
        updateTransient {
            copy(
                isUploading = false,
                uploadFilename = "",
                uploadProgress = null,
            )
        }
    }

    fun deleteFile(fileId: String) {
        if (trashAvailable.value) {
            trash.moveToTrash(listOf(fileId))
            return
        }
        viewModelScope.launch {
            // The route drops any entry with a falsy filepath before doing anything else, so a
            // row we cannot name a path for would be filtered away and answered 204 — a silent
            // no-op the list would then render as a successful delete.
            val file = _files.value.find { it.fileId == fileId }
            if (file == null || file.filepath.isBlank()) {
                updateTransient { copy(error = "Failed to delete file") }
                return@launch
            }
            val entry = DeleteFileEntry(fileId = fileId, filepath = file.filepath)
            when (val result = fileRepository.deleteFiles(listOf(entry))) {
                is Result.Success -> {
                    // A partial delete answers 200, so success alone does not mean the file is
                    // gone — dropping the row anyway hides a file that is still on the server.
                    if (fileId in result.data.failedFileIds) {
                        updateTransient { copy(error = result.data.message ?: "Failed to delete file") }
                    } else {
                        _files.value = _files.value.filter { it.fileId != fileId }
                    }
                }
                is Result.Error -> {
                    updateTransient {
                        copy(error = result.message ?: "Failed to delete file")
                    }
                }
                is Result.Loading -> { /* no-op */ }
            }
        }
    }

    fun setCatalogQuery(text: String) = catalog.setQuery(text)

    fun setFilter(filter: FileTypeFilter) {
        _selectedFilter.value = filter
        trash.setVisible(filter == FileTypeFilter.TRASH)
        if (_transientState.value.usesCatalog) catalog.show(filter)
    }

    fun undoTrash(undoId: Long) = trash.undo(undoId)

    fun dropTrashUndo(undoId: Long) = trash.dropUndo(undoId)

    fun restoreTrashed(fileId: String) = trash.restore(fileId)

    fun purgeTrashed(fileId: String) = trash.purge(fileId)

    fun loadMoreTrash() = trash.loadMore()

    fun retryTrash() = trash.load()

    fun dismissNotice() {
        updateTransient { copy(notice = null) }
    }

    fun setSort(field: FileSortField, order: FileSortOrder) {
        val previous = _sort.value ?: DefaultSort
        _sort.value = SortSpec(field, order)
        // A partly loaded list is in the server's order; ask again in the new one.
        val serverOrderChanged = previous.field.serverSortBy() != field.serverSortBy() ||
            previous.order != order
        if (_transientState.value.nextCursor != null && serverOrderChanged) loadFiles()
        viewModelScope.launch {
            settingsDataStore.setFilesSort(field.toStorageString(), order.toStorageString())
        }
    }

    fun toggleViewMode() {
        // Read-then-set is synchronous here (no async gap), so back-to-back taps can't lose a toggle.
        val next = when (_viewMode.value ?: FileViewMode.GRID) {
            FileViewMode.LIST -> FileViewMode.GRID
            FileViewMode.GRID -> FileViewMode.LIST
        }
        _viewMode.value = next
        viewModelScope.launch {
            settingsDataStore.setFilesViewMode(next.toStorageString())
        }
    }

    // File preview

    fun openFilePreview(fileId: String) {
        val file = _files.value.find { it.fileId == fileId } ?: return
        updateTransient { copy(previewFile = file.toPreviewDisplayData()) }
    }

    fun closeFilePreview() {
        updateTransient { copy(previewFile = null) }
    }

    /**
     * Opens the full-screen zoomable image viewer for [fileId]. The swipeable list is the image
     * subset of the grid as it's currently filtered and sorted, in grid order, so paging matches
     * what the user sees behind the viewer.
     */
    fun openImagePreview(fileId: String) {
        // Reuse the already filtered + sorted display list (URLs resolved once in `previewUrl`)
        // instead of re-running filter+sort and re-resolving every URL on the tap. Every page that
        // shows images shows all of them in the same order, so the Images page serves whichever page
        // was tapped, even one swiped to before the selected filter caught up.
        val images = uiState.value.filesByFilter[FileTypeFilter.IMAGES].orEmpty().filter { it.previewUrl != null }
        if (images.isEmpty()) return
        // Dedup by URL: the pager keys pages on url, so duplicate URLs would crash it.
        val items = images
            .map { file ->
                MediaItem(
                    url = file.previewUrl!!,
                    contentDescription = file.filename,
                    filename = file.filename,
                )
            }
            .distinctBy { it.url }
        // Locate the tapped file by its resolved URL within the deduped list.
        val tappedUrl = images.firstOrNull { it.fileId == fileId }?.previewUrl
        val index = items.indexOfFirst { it.url == tappedUrl }.coerceAtLeast(0)
        updateTransient { copy(mediaPreview = MediaPreviewState(items, index)) }
    }

    fun closeMediaPreview() {
        updateTransient { copy(mediaPreview = null) }
    }

    suspend fun downloadFileBytes(fileId: String, userId: String?): ByteArray? {
        if (userId.isNullOrBlank()) {
            Logger.w { "downloadFileBytes: userId is null/blank for fileId=$fileId" }
            return null
        }
        return when (val result = fileRepository.downloadFile(userId, fileId)) {
            is Result.Success -> {
                Logger.d { "downloadFileBytes: success, ${result.data.size} bytes for fileId=$fileId" }
                result.data
            }
            is Result.Error -> {
                Logger.e(result.exception) { "downloadFileBytes: error for fileId=$fileId: ${result.message}" }
                null
            }
            is Result.Loading -> null
        }
    }

    // Multi-select methods

    /**
     * Enters the attachment-picker variant of selection mode: selection starts active and empty,
     * and (unlike [enterSelectionMode]) stays active even when the user deselects everything, so
     * the "Attach" confirm bar never disappears mid-pick. Idempotent — safe to call from a
     * `LaunchedEffect` that re-runs on recomposition.
     */
    fun enterPickerMode() {
        if (_transientState.value.isPickerMode) return
        val usesCatalog = catalogAvailable.value
        updateTransient {
            copy(
                isSelectionMode = true,
                isPickerMode = true,
                selectedFileIds = emptySet(),
                usesCatalog = usesCatalog,
            )
        }
        if (usesCatalog) {
            if (_selectedFilter.value !in CATALOG_FILTERS) _selectedFilter.value = FileTypeFilter.ALL
            catalog.show(_selectedFilter.value)
        }
    }

    /** Returns the full [FileObject]s the user picked, for attaching by reference (no re-upload). */
    fun confirmSelection(): List<FileObject> {
        val selected = _transientState.value.selectedFileIds
        val catalogFiles = catalog.state.value.lists.values.flatMap { it.files }
        return (_files.value + catalogFiles).filter { it.fileId in selected }.distinctBy { it.fileId }
    }

    fun enterEditMode() {
        updateTransient {
            copy(
                isSelectionMode = true,
                selectedFileIds = emptySet(),
            )
        }
    }

    fun enterSelectionMode(fileId: String) {
        updateTransient {
            copy(
                isSelectionMode = true,
                selectedFileIds = setOf(fileId),
            )
        }
    }

    fun exitSelectionMode() {
        updateTransient {
            copy(
                isSelectionMode = false,
                selectedFileIds = emptySet(),
            )
        }
    }

    fun toggleFileSelection(fileId: String) {
        val current = _transientState.value.selectedFileIds
        val updated = if (fileId in current) current - fileId else current + fileId
        // In picker mode selection mode is sticky — emptying the set must not dismiss the
        // "Attach" bar, so only the delete-flow auto-exits when nothing is left.
        if (updated.isEmpty() && !_transientState.value.isPickerMode) {
            updateTransient {
                copy(
                    isSelectionMode = false,
                    selectedFileIds = emptySet(),
                )
            }
        } else {
            updateTransient { copy(selectedFileIds = updated) }
        }
    }

    fun selectAll() {
        // "Select all" adds every currently-visible file to the selection rather than replacing
        // it, so picks made under another filter (selection is sticky across filter changes in
        // picker mode) are not silently dropped.
        val filtered = if (_transientState.value.usesCatalog) {
            catalog.state.value.lists[_selectedFilter.value]?.files.orEmpty()
        } else {
            filterFiles(_files.value, _selectedFilter.value)
        }
        val visibleIds = filtered.map { it.fileId }.toSet()
        updateTransient { copy(selectedFileIds = selectedFileIds + visibleIds) }
    }

    fun deleteSelected() {
        val selectedIds = _transientState.value.selectedFileIds
        if (selectedIds.isEmpty()) return
        if (trashAvailable.value) {
            updateTransient { copy(isSelectionMode = false, selectedFileIds = emptySet()) }
            trash.moveToTrash(selectedIds.toList())
            return
        }

        viewModelScope.launch {
            // Only rows still in the list can be named; a selection is sticky across filter
            // changes and survives a reload, so an id with no row is one nothing can be asked
            // about — counting it as deleted is the same silent success as a blank filepath,
            // which the repository now reports as a failure for every caller.
            val entries = selectedIds.mapNotNull { id ->
                _files.value.find { it.fileId == id }
                    ?.let { DeleteFileEntry(fileId = it.fileId, filepath = it.filepath) }
            }
            if (entries.isEmpty()) {
                updateTransient { copy(error = "Failed to delete files") }
                return@launch
            }
            when (val result = fileRepository.deleteFiles(entries)) {
                is Result.Success -> {
                    // Everything asked for MINUS what the server reported as failed. An older
                    // server names no ids, so the failed set is empty and this evicts the whole
                    // selection, exactly as before.
                    val failed = result.data.failedFileIds.toSet()
                    val removed = entries.map { it.fileId }.toSet() - failed
                    _files.value = _files.value.filter { it.fileId !in removed }
                    updateTransient {
                        copy(
                            isSelectionMode = failed.isNotEmpty(),
                            selectedFileIds = failed,
                            error = if (failed.isEmpty()) {
                                error
                            } else {
                                result.data.message ?: "Failed to delete files"
                            },
                        )
                    }
                }
                is Result.Error -> {
                    updateTransient {
                        copy(error = result.message ?: "Failed to delete files")
                    }
                }
                is Result.Loading -> { /* no-op */ }
            }
        }
    }

    fun dismissError() {
        updateTransient { copy(error = null) }
    }

    // Private helpers

    private fun filterFiles(files: List<FileObject>, filter: FileTypeFilter): List<FileObject> =
        if (filter == FileTypeFilter.ALL) files else files.filter { filter.matches(it.type) }

    private fun sortFiles(
        files: List<FileObject>,
        field: FileSortField,
        order: FileSortOrder,
    ): List<FileObject> {
        val sorted = when (field) {
            FileSortField.NAME -> files.sortedBy { it.displayName.lowercase() }
            // The server pages a date sort by updatedAt, so loaded pages keep its order.
            FileSortField.DATE -> files.sortedBy { it.updatedAt ?: it.createdAt ?: "" }
            FileSortField.SIZE -> files.sortedBy { it.bytes }
            FileSortField.TYPE -> files.sortedBy { it.type }
        }
        return if (order == FileSortOrder.DESCENDING) sorted.reversed() else sorted
    }

    private fun FileObject.buildImagePreviewUrl(): String? {
        if (!type.startsWith("image/")) return null
        return buildFileUrl()
    }

    private fun FileObject.buildFileUrl(): String {
        val baseUrl = cleanServerUrl(serverDataStore.getBaseUrl())
        val url = if (filepath.startsWith("http://") || filepath.startsWith("https://")) {
            filepath
        } else if (filepath.isNotBlank()) {
            "$baseUrl$filepath"
        } else {
            "$baseUrl/api/files/download/${user ?: ""}/$fileId"
        }
        Logger.d { "File URL built for ${LogRedactor.redactFileName(filename)} ($fileId)" }
        return url
    }

    private fun FileObject.toDisplayData(): FileDisplayData {
        return FileDisplayData(
            fileId = fileId,
            filename = displayName,
            type = type,
            formattedSize = formatFileSize(bytes),
            date = updatedAt ?: createdAt,
            previewUrl = buildImagePreviewUrl(),
        )
    }

    private fun FileObject.toPreviewDisplayData(): FilePreviewDisplayData {
        return FilePreviewDisplayData(
            fileId = fileId,
            filename = displayName,
            type = type,
            formattedSize = formatFileSize(bytes),
            createdAt = createdAt,
            source = source,
            userId = user,
        )
    }

    private inline fun updateTransient(crossinline transform: TransientState.() -> TransientState) {
        _transientState.update { it.transform() }
    }
}

private data class Pages(
    val files: Map<FileTypeFilter, List<FileDisplayData>>,
    val hasFiles: Boolean,
    val sortField: FileSortField,
    val sortOrder: FileSortOrder,
    val catalog: CatalogState?,
)

/** The searching picker's field text and the list of the page in view. */
private data class CatalogPage(val query: String, val list: CatalogList)

/**
 * Precomputed filtered + sorted display list, recomputed only when files/filter/sort change.
 * Carries the filter/sort inputs it was built from so the UI-state combine doesn't have to
 * re-subscribe to those flows just to echo them back.
 */
private data class DisplayList(
    val files: List<FileDisplayData>,
    val byFilter: Map<FileTypeFilter, List<FileDisplayData>>,
    val hasFiles: Boolean,
    val catalog: CatalogPage?,
    val filter: FileTypeFilter,
    val sortField: FileSortField,
    val sortOrder: FileSortOrder,
)

/** Sort field + order as one unit so a sort change is a single atomic emission. */
private data class SortSpec(val field: FileSortField, val order: FileSortOrder) {
    val descending: Boolean get() = order == FileSortOrder.DESCENDING
}

/** The server has no type order; a type sort pages by date and sorts what has loaded. */
private fun FileSortField.serverSortBy(): FileListSortBy = when (this) {
    FileSortField.NAME -> FileListSortBy.FILENAME
    FileSortField.SIZE -> FileListSortBy.BYTES
    FileSortField.DATE, FileSortField.TYPE -> FileListSortBy.UPDATED_AT
}

private const val PAGED_LIST_MIN_VERSION = "0.9.0-rc1"
private const val PAGED_LIST_LANDED = "2026-12-03"

private const val CATALOG_MIN_VERSION = "0.9.0-rc1"
private const val CATALOG_LANDED = "2026-11-29"

private const val TRASH_MIN_VERSION = "0.9.0-rc1"
private const val TRASH_LANDED = "2026-11-29"

private val DefaultSort = SortSpec(FileSortField.DATE, FileSortOrder.DESCENDING)

private data class TransientState(
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val isUploading: Boolean = false,
    val uploadFilename: String = "",
    val uploadProgress: Float? = null,
    val error: String? = null,
    val isSelectionMode: Boolean = false,
    val isPickerMode: Boolean = false,
    /** The picker searches the server's catalog (v0.9.0-rc1) instead of filtering the loaded list. */
    val usesCatalog: Boolean = false,
    val selectedFileIds: Set<String> = emptySet(),
    val previewFile: FilePreviewDisplayData? = null,
    val mediaPreview: MediaPreviewState? = null,
    val pdfPasswordPrompt: PdfPasswordPromptUi? = null,
    /** Where the next page starts; null once the list is whole. */
    val nextCursor: String? = null,
    val isLoadingMore: Boolean = false,
    val loadMoreFailed: Boolean = false,
    val notice: FilesNotice? = null,
)

private data class TrashView(val available: Boolean, val page: TrashUiState, val undo: TrashUndo?)

/** Waits between reloads while the server still moves deleted chats' files: 10 s, then 60 s, after the delete. */
private val PENDING_TRASH_REFRESH_MS = listOf(10_000L, 50_000L)

private suspend fun Flow<Boolean>.reloadWhileMoving(reload: () -> Unit) = collectLatest { pending ->
    reload()
    if (!pending) return@collectLatest
    PENDING_TRASH_REFRESH_MS.forEach { wait ->
        delay(wait)
        reload()
    }
}
