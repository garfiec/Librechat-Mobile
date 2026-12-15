# feature:files

## Screen
`FilesScreen` -- sealed interface `FilesRoute : NavKey` with single route `Files` (`@Serializable` data object). Lists uploaded files with upload and delete actions.

## ViewModel
`FilesViewModel` depends on `FileRepository` and application `Context` (for content resolver).

### State
`FilesUiState`: `files: List<FileObject>`, `isLoading`, `isRefreshing`, `isUploading`, `error`

### Operations
| Action | Method | Notes |
|--------|--------|-------|
| Load | `loadFiles()` | `FileRepository.getFiles()` |
| Refresh | `refresh()` | Same endpoint, sets `isRefreshing` |
| Upload | `uploadFile(uri)` | Reads bytes via ContentResolver, gets filename from `OpenableColumns.DISPLAY_NAME`, calls `FileRepository.uploadFile(bytes, filename, mimeType)` |
| Delete | `deleteFile(fileId)` | `FileRepository.deleteFiles(listOf(fileId))`, removes from local list |

## Upload Flow
1. User picks file via SAF (`ActivityResultContracts.GetContent`)
2. `ContentResolver` reads bytes and resolves filename + MIME type
3. Multipart upload via `FilesApi` in `:core:network`
4. New file prepended to list on success

## Image Viewing
- `FullscreenImageViewer` (in `feature:chat/components/`) provides pinch-to-zoom and pan
- Image URLs: `/api/files/download/:userId/:file_id` for server files
- Loaded via Coil `AsyncImage` with placeholder and error states

## Data Layer
- `FileRepository` in `:core:data` wraps `FilesApi` from `:core:network`
- API endpoints: `GET /api/files` (list), `POST /api/files` (upload, multipart), `DELETE /api/files` (batch delete)

## Spec Notes (not yet implemented)
- Multi-select mode for bulk deletion
- File preview on tap (non-image files)

### File Type Filtering
- `FilesScreen` renders an `AdaptiveTabRow` (All, Images, Documents, Audio, Video) in the top bar's
  `belowBar` slot, transparent, so the list scrolls under it and the bar (see "Scrolling under the
  bars" in `core/ui/CLAUDE.md`)
- Filters by MIME type prefix (`FileTypeFilter.matches`). One `HorizontalPager` page per filter, so
  the user can swipe between them as in Settings; the pager owns the filter and `setFilter` follows
  its settled page. `FilesUiState.filesByFilter` carries every page's list, since a page is drawn
  while it is swiped in, before it's selected; `displayFiles` is the selected page's list.
- `FileTypeFilter.TRASH` is the last page, present only while `FilesUiState.trashAvailable` and never
  in picker mode; read the page list from `FilesUiState.filters`, never `FileTypeFilter.entries`.
- On a server with `GET /api/files/catalog` the picker searches the server (`FilesUiState.catalogSearch`
  non-null): its pages are `CATALOG_FILTERS`, each `FileCatalogController`'s own query, and the paged
  Files list never feeds them; Select all and Attach read the catalog's lists.

### Upload Progress
- `UploadProgressCard` — animated card with filename, LinearProgressIndicator, cancel button
- Replaces the old fullscreen CircularProgressIndicator overlay
- `FilesViewModel` tracks `uploadProgress` and `uploadFilename` in state
- Cancel via stored upload Job reference
