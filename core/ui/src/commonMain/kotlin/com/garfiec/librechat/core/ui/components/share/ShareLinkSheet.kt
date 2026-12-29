package com.garfiec.librechat.core.ui.components.share

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.garfiec.librechat.core.model.acl.AclState
import com.garfiec.librechat.core.model.share.ArtifactsOption
import com.garfiec.librechat.core.model.share.FilesOption
import com.garfiec.librechat.core.model.share.ProjectChatShareState
import com.garfiec.librechat.core.model.share.ShareAudience
import com.garfiec.librechat.core.model.share.ShareSheetBusy
import com.garfiec.librechat.core.model.share.ShareSheetError
import com.garfiec.librechat.core.model.share.ShareSheetState
import com.garfiec.librechat.core.ui.components.AdaptiveAlertDialog
import com.garfiec.librechat.core.ui.components.AdaptiveButton
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveConfirmation
import com.garfiec.librechat.core.ui.components.AdaptiveDialog
import com.garfiec.librechat.core.ui.components.AdaptiveFilledTonalButton
import com.garfiec.librechat.core.ui.components.AdaptiveIconButton
import com.garfiec.librechat.core.ui.components.AdaptiveModalBottomSheet
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedButton
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedTextField
import com.garfiec.librechat.core.ui.components.AdaptiveSwitch
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.LowProfileDragHandle
import com.garfiec.librechat.core.ui.components.PlatformBackHandler
import com.garfiec.librechat.core.ui.components.acl.AclSharingActions
import com.garfiec.librechat.core.ui.components.acl.AclSharingSection
import com.garfiec.librechat.core.ui.components.clearFocusOnTap
import com.garfiec.librechat.core.ui.media.rememberShareText
import com.garfiec.librechat.core.ui.platform.FullScreenBrightness
import com.garfiec.librechat.core.ui.resources.Res
import com.garfiec.librechat.core.ui.resources.acl_back
import com.garfiec.librechat.core.ui.resources.acl_public_anyone
import com.garfiec.librechat.core.ui.resources.acl_public_signed_in
import com.garfiec.librechat.core.ui.resources.cd_loading
import com.garfiec.librechat.core.ui.resources.error_banner_retry
import com.garfiec.librechat.core.ui.resources.share_sheet_artifacts_closed
import com.garfiec.librechat.core.ui.resources.share_sheet_audience_anyone
import com.garfiec.librechat.core.ui.resources.share_sheet_audience_people_added
import com.garfiec.librechat.core.ui.resources.share_sheet_audience_signed_in
import com.garfiec.librechat.core.ui.resources.share_sheet_cancel
import com.garfiec.librechat.core.ui.resources.share_sheet_cannot_create
import com.garfiec.librechat.core.ui.resources.share_sheet_confirm_delete_message
import com.garfiec.librechat.core.ui.resources.share_sheet_confirm_delete_title
import com.garfiec.librechat.core.ui.resources.share_sheet_confirm_update_keeps_url
import com.garfiec.librechat.core.ui.resources.share_sheet_confirm_update_new_url
import com.garfiec.librechat.core.ui.resources.share_sheet_confirm_update_title
import com.garfiec.librechat.core.ui.resources.share_sheet_copied
import com.garfiec.librechat.core.ui.resources.share_sheet_copy
import com.garfiec.librechat.core.ui.resources.share_sheet_create
import com.garfiec.librechat.core.ui.resources.share_sheet_delete
import com.garfiec.librechat.core.ui.resources.share_sheet_error_busy
import com.garfiec.librechat.core.ui.resources.share_sheet_error_content_blocked
import com.garfiec.librechat.core.ui.resources.share_sheet_error_forbidden
import com.garfiec.librechat.core.ui.resources.share_sheet_error_generic
import com.garfiec.librechat.core.ui.resources.share_sheet_error_network
import com.garfiec.librechat.core.ui.resources.share_sheet_error_no_messages
import com.garfiec.librechat.core.ui.resources.share_sheet_error_not_found
import com.garfiec.librechat.core.ui.resources.share_sheet_error_rate_limited
import com.garfiec.librechat.core.ui.resources.share_sheet_error_target_not_saved
import com.garfiec.librechat.core.ui.resources.share_sheet_hide_qr
import com.garfiec.librechat.core.ui.resources.share_sheet_include_artifacts
import com.garfiec.librechat.core.ui.resources.share_sheet_include_artifacts_description
import com.garfiec.librechat.core.ui.resources.share_sheet_include_files
import com.garfiec.librechat.core.ui.resources.share_sheet_include_files_description
import com.garfiec.librechat.core.ui.resources.share_sheet_include_files_on_update
import com.garfiec.librechat.core.ui.resources.share_sheet_manage_access
import com.garfiec.librechat.core.ui.resources.share_sheet_preview
import com.garfiec.librechat.core.ui.resources.share_sheet_qr_close
import com.garfiec.librechat.core.ui.resources.share_sheet_qr_description
import com.garfiec.librechat.core.ui.resources.share_sheet_qr_full_screen
import com.garfiec.librechat.core.ui.resources.share_sheet_qr_scan_hint
import com.garfiec.librechat.core.ui.resources.share_sheet_reduced_note
import com.garfiec.librechat.core.ui.resources.share_sheet_share
import com.garfiec.librechat.core.ui.resources.share_sheet_show_qr
import com.garfiec.librechat.core.ui.resources.share_sheet_snapshot_note
import com.garfiec.librechat.core.ui.resources.share_sheet_title
import com.garfiec.librechat.core.ui.resources.share_sheet_update
import io.github.alexzhirkevich.qrose.rememberQrCodePainter
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

private const val COPIED_FEEDBACK_MS = 2_000L
private const val DISABLED_ROW_ALPHA = 0.38f

private val QrSize = 192.dp
private val QrShape = RoundedCornerShape(12.dp)
private val FullScreenQrMaxSize = 480.dp

private const val PAGE_SWAP_MS = 250

/**
 * The share sheet. It renders [state] and reports taps; the host's controller does the lookup and the writes.
 *
 * Copy feedback and errors render inside the sheet, since a snackbar would sit behind its scrim.
 * [onCopy] writes the link to the clipboard (the host owns the clipboard); the sheet shows "Copied".
 * Share… opens the system share sheet with the link. Update and Delete ask first.
 *
 * The sheet has a second page, Manage access, shown while [access] is open on a link that offers
 * it: [onManageAccess] asks the host to open it, [onCloseAccess] to go back. On Android back
 * returns to the share page; iOS has the page's back arrow.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareLinkSheet(
    state: ShareSheetState,
    onDismiss: () -> Unit,
    onCreate: () -> Unit,
    onUpdate: () -> Unit,
    onDelete: () -> Unit,
    onIncludeFilesChange: (Boolean) -> Unit,
    onCopy: (url: String) -> Unit,
    onRetry: () -> Unit,
    onPreview: (() -> Unit)? = null,
    onManageAccess: () -> Unit = {},
    access: AclState = AclState.Closed,
    accessActions: AclSharingActions = AclSharingActions.None,
    onCloseAccess: () -> Unit = {},
    projectChat: ProjectChatShareState = ProjectChatShareState.Hidden,
    projectChatActions: ProjectChatShareActions = ProjectChatShareActions.None,
    onIncludeArtifactsChange: (Boolean) -> Unit = {},
) {
    if (state == ShareSheetState.Closed) return
    val onAccessPage = access != AclState.Closed && ShareSheetControls.of(state).manageAccess
    AdaptiveModalBottomSheet(
        onDismissRequest = onDismiss,
        // Open in full, as the glass panel does: the Linked page is taller than half a phone, so a
        // partial start would hide Preview, Manage access and Delete below the fold on Material.
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        // The sheet is its own layer, so the app root's clearFocusOnTap never sees its taps.
        modifier = Modifier.clearFocusOnTap(),
        dragHandle = { LowProfileDragHandle() },
    ) {
        // Inside the sheet: on Android its content is its own window, so an outer handler never
        // sees back. Takes precedence over back-to-dismiss so the access page pops to the share page.
        PlatformBackHandler(enabled = onAccessPage, onBack = onCloseAccess)
        AnimatedContent(
            targetState = onAccessPage,
            transitionSpec = {
                val direction = if (targetState) 1 else -1
                val fade = tween<Float>(PAGE_SWAP_MS)
                (slideInHorizontally(tween(PAGE_SWAP_MS)) { width -> direction * width } + fadeIn(fade))
                    .togetherWith(slideOutHorizontally(tween(PAGE_SWAP_MS)) { width -> -direction * width } + fadeOut(fade))
                    .using(SizeTransform { _, _ -> tween(PAGE_SWAP_MS) })
            },
            label = "shareSheetPage",
        ) { accessPage ->
            if (accessPage) {
                ManageAccessPage(
                    audience = (state as? ShareSheetState.Linked)?.audience ?: ShareAudience.SIGNED_IN,
                    access = access,
                    actions = accessActions,
                    onBack = onCloseAccess,
                )
            } else {
                ShareLinkSheetContent(
                    state = state,
                    onCreate = onCreate,
                    onUpdate = onUpdate,
                    onDelete = onDelete,
                    onIncludeFilesChange = onIncludeFilesChange,
                    onCopy = onCopy,
                    onRetry = onRetry,
                    onPreview = onPreview,
                    onManageAccess = onManageAccess,
                    projectChat = projectChat,
                    projectChatActions = projectChatActions,
                    onIncludeArtifactsChange = onIncludeArtifactsChange,
                )
            }
        }
    }
}

/**
 * The Manage access page: a back row, then who can open the link. The public switch is worded as
 * the server's policy: anyone with the link, or anyone signed in to the server.
 */
@Composable
internal fun ManageAccessPage(
    audience: ShareAudience,
    access: AclState,
    actions: AclSharingActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AdaptiveIconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Res.string.acl_back))
            }
            Spacer(Modifier.width(4.dp))
            Text(
                text = stringResource(Res.string.share_sheet_manage_access),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
        }
        AclSharingSection(
            state = access,
            publicLabel = stringResource(
                if (audience == ShareAudience.ANYONE) Res.string.acl_public_anyone else Res.string.acl_public_signed_in,
            ),
            actions = actions,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
    }
}

/** The sheet's page, without the sheet: what [ShareLinkSheet] shows, and what previews render. */
@Composable
fun ShareLinkSheetContent(
    state: ShareSheetState,
    onCreate: () -> Unit,
    onUpdate: () -> Unit,
    onDelete: () -> Unit,
    onIncludeFilesChange: (Boolean) -> Unit,
    onCopy: (url: String) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    onPreview: (() -> Unit)? = null,
    onManageAccess: () -> Unit = {},
    projectChat: ProjectChatShareState = ProjectChatShareState.Hidden,
    projectChatActions: ProjectChatShareActions = ProjectChatShareActions.None,
    onIncludeArtifactsChange: (Boolean) -> Unit = {},
) {
    val controls = ShareSheetControls.of(state)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 16.dp),
    ) {
        Text(
            text = stringResource(Res.string.share_sheet_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .padding(horizontal = 24.dp, vertical = 8.dp)
                .semantics { heading() },
        )
        ProjectChatShareSection(state = projectChat, actions = projectChatActions)
        when {
            controls.progress -> LoadingBody()
            controls.retry -> FailedBody(error = controls.error, onRetry = onRetry)
            controls.create -> NoLinkBody(controls, onCreate, onIncludeFilesChange, onIncludeArtifactsChange)
            controls.url != null -> LinkedBody(
                controls = controls,
                url = controls.url,
                updateKeepsUrl = (state as? ShareSheetState.Linked)?.updateKeepsUrl ?: true,
                actions = LinkedActions(
                    onUpdate,
                    onDelete,
                    onIncludeFilesChange,
                    onCopy,
                    onPreview,
                    onManageAccess,
                    onIncludeArtifactsChange,
                ),
            )
        }
    }
}

@Immutable
private class LinkedActions(
    val onUpdate: () -> Unit,
    val onDelete: () -> Unit,
    val onIncludeFilesChange: (Boolean) -> Unit,
    val onCopy: (String) -> Unit,
    val onPreview: (() -> Unit)?,
    val onManageAccess: () -> Unit,
    val onIncludeArtifactsChange: (Boolean) -> Unit,
)

@Composable
private fun LoadingBody() {
    val description = stringResource(Res.string.cd_loading)
    Box(
        modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        AdaptiveCircularProgressIndicator()
    }
}

@Composable
private fun FailedBody(error: ShareSheetError?, onRetry: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)) {
        Text(
            text = errorText(error ?: ShareSheetError.Generic),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.size(16.dp))
        AdaptiveOutlinedButton(onClick = onRetry, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(Res.string.error_banner_retry))
        }
    }
}

@Composable
private fun NoLinkBody(
    controls: ShareSheetControls,
    onCreate: () -> Unit,
    onIncludeFilesChange: (Boolean) -> Unit,
    onIncludeArtifactsChange: (Boolean) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        controls.audience?.let { AudienceLine(it) }
        controls.error?.let { ErrorLine(it) }
        controls.files?.let { files ->
            FilesSwitchRow(
                files = files,
                appliesOnUpdate = false,
                enabled = controls.enabled,
                onChange = onIncludeFilesChange,
            )
        }
        controls.artifacts?.let { ArtifactsSwitchRow(it, appliesOnUpdate = false, controls.enabled, onIncludeArtifactsChange) }
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)) {
            AdaptiveButton(onClick = onCreate, enabled = controls.createEnabled, modifier = Modifier.fillMaxWidth()) {
                ButtonLabel(stringResource(Res.string.share_sheet_create), busy = controls.busy == ShareSheetBusy.CREATING)
            }
            if (controls.cannotCreateReason) {
                Text(
                    text = stringResource(Res.string.share_sheet_cannot_create),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun LinkedBody(
    controls: ShareSheetControls,
    url: String,
    updateKeepsUrl: Boolean,
    actions: LinkedActions,
) {
    var confirm by remember { mutableStateOf<Confirm?>(null) }
    // Shown by default, as on web; the row hides it to shorten the sheet.
    var showQr by rememberSaveable { mutableStateOf(true) }
    val shareText = rememberShareText()

    Column(modifier = Modifier.fillMaxWidth()) {
        when {
            controls.snapshotNote -> NoteLine(stringResource(Res.string.share_sheet_snapshot_note))
            controls.reducedNote -> NoteLine(stringResource(Res.string.share_sheet_reduced_note))
        }
        controls.error?.let { ErrorLine(it) }
        ShareUrlField(url = url, enabled = controls.enabled, onCopy = { actions.onCopy(url) })
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AdaptiveButton(onClick = { shareText(url, null) }, enabled = controls.enabled, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(Res.string.share_sheet_share))
            }
            if (controls.update) {
                AdaptiveFilledTonalButton(
                    onClick = { confirm = Confirm.UPDATE },
                    enabled = controls.enabled,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    ButtonLabel(stringResource(Res.string.share_sheet_update), busy = controls.busy == ShareSheetBusy.UPDATING)
                }
            }
        }
        if (controls.qrCode) {
            SheetRow(
                icon = Icons.Outlined.QrCode2,
                label = stringResource(if (showQr) Res.string.share_sheet_hide_qr else Res.string.share_sheet_show_qr),
                onClick = { showQr = !showQr },
            )
            if (showQr) QrCode(url)
        }
        controls.files?.let { files ->
            FilesSwitchRow(
                files = files,
                appliesOnUpdate = controls.filesAppliesOnUpdate,
                enabled = controls.enabled,
                onChange = actions.onIncludeFilesChange,
            )
        }
        controls.artifacts?.let { ArtifactsSwitchRow(it, appliesOnUpdate = true, controls.enabled, actions.onIncludeArtifactsChange) }
        // Opens the shared-chat viewer on the owner's own link; hidden where the host has no viewer.
        val onPreview = actions.onPreview
        if (controls.preview && onPreview != null) {
            // Held while an Update or Delete runs: opening it would close the sheet, drop the result and
            // show a link that is being replaced or revoked.
            SheetRow(
                icon = Icons.AutoMirrored.Outlined.OpenInNew,
                label = stringResource(Res.string.share_sheet_preview),
                onClick = onPreview,
                enabled = controls.enabled,
            )
        }
        // Opens the Manage access page: role SHARE plus the SHARE bit on this link's ACL.
        if (controls.manageAccess) {
            SheetRow(
                icon = Icons.Outlined.Group,
                label = stringResource(Res.string.share_sheet_manage_access),
                onClick = actions.onManageAccess,
                enabled = controls.enabled,
            )
        }
        if (controls.delete) {
            SheetRow(
                icon = Icons.Outlined.DeleteOutline,
                label = stringResource(Res.string.share_sheet_delete),
                onClick = { confirm = Confirm.DELETE },
                enabled = controls.enabled,
                busy = controls.busy == ShareSheetBusy.DELETING,
                color = MaterialTheme.colorScheme.error,
            )
        }

        when (confirm) {
            Confirm.UPDATE -> ConfirmDialog(
                title = stringResource(Res.string.share_sheet_confirm_update_title),
                message = stringResource(
                    if (updateKeepsUrl) Res.string.share_sheet_confirm_update_keeps_url else Res.string.share_sheet_confirm_update_new_url,
                ),
                confirmLabel = stringResource(Res.string.share_sheet_update),
                destructive = !updateKeepsUrl,
                onConfirm = {
                    confirm = null
                    actions.onUpdate()
                },
                onDismiss = { confirm = null },
            )
            Confirm.DELETE -> AdaptiveConfirmation(
                title = stringResource(Res.string.share_sheet_confirm_delete_title),
                text = { Text(stringResource(Res.string.share_sheet_confirm_delete_message)) },
                confirmLabel = stringResource(Res.string.share_sheet_delete),
                cancelLabel = stringResource(Res.string.share_sheet_cancel),
                onConfirm = {
                    confirm = null
                    actions.onDelete()
                },
                onDismiss = { confirm = null },
            )
            null -> Unit
        }
    }
}

private enum class Confirm { UPDATE, DELETE }

/** A shared address with its Copy, which says so in place: a sheet covers the screen's snackbar. */
@Composable
fun ShareUrlField(url: String, enabled: Boolean, onCopy: () -> Unit, modifier: Modifier = Modifier) {
    var copyTaps by remember { mutableIntStateOf(0) }
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copyTaps) {
        if (copyTaps > 0) {
            copied = true
            delay(COPIED_FEEDBACK_MS)
            copied = false
        }
    }
    AdaptiveOutlinedTextField(
        value = url,
        onValueChange = {},
        readOnly = true,
        singleLine = true,
        modifier = modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
        trailingIcon = {
            // Held mid-change: on servers where Update issues a new URL, the old one is about to stop working.
            AdaptiveIconButton(
                onClick = {
                    onCopy()
                    copyTaps++
                },
                enabled = enabled,
            ) {
                Icon(
                    imageVector = if (copied) Icons.Default.Check else Icons.Outlined.ContentCopy,
                    contentDescription = stringResource(Res.string.share_sheet_copy),
                    // IconButton already dims LocalContentColor while disabled.
                    tint = if (copied) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                )
            }
        },
        supportingText = if (copied) {
            {
                Text(
                    text = stringResource(Res.string.share_sheet_copied),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        } else {
            null
        },
    )
}

@Composable
private fun QrCode(url: String) {
    var fullScreen by rememberSaveable { mutableStateOf(false) }
    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        // White in both themes on purpose: a scanner needs dark modules on a light quiet zone.
        Surface(
            color = Color.White,
            shape = QrShape,
            modifier = Modifier.clickable(
                onClickLabel = stringResource(Res.string.share_sheet_qr_full_screen),
                onClick = { fullScreen = true },
            ),
        ) {
            Image(
                painter = rememberQrCodePainter(url),
                contentDescription = stringResource(Res.string.share_sheet_qr_description),
                modifier = Modifier.padding(16.dp).size(QrSize),
            )
        }
    }
    if (fullScreen) FullScreenQrCode(url = url, onDismiss = { fullScreen = false })
}

/** The QR code filling the screen at full brightness, for a phone across the table to scan. A tap anywhere closes it. */
@Composable
private fun FullScreenQrCode(url: String, onDismiss: () -> Unit) {
    AdaptiveDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        FullScreenBrightness()
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.White)
                .clickable(onClickLabel = stringResource(Res.string.share_sheet_qr_close), onClick = onDismiss)
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Image(
                painter = rememberQrCodePainter(url),
                contentDescription = stringResource(Res.string.share_sheet_qr_description),
                modifier = Modifier.widthIn(max = FullScreenQrMaxSize).fillMaxWidth().aspectRatio(1f),
            )
            Spacer(Modifier.size(16.dp))
            Text(
                text = stringResource(Res.string.share_sheet_qr_scan_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = Color.Black,
            )
        }
    }
}

@Composable
private fun AudienceLine(audience: ShareAudience) {
    val (icon, text) = when (audience) {
        ShareAudience.ANYONE -> Icons.Outlined.Public to Res.string.share_sheet_audience_anyone
        ShareAudience.SIGNED_IN -> Icons.Outlined.Lock to Res.string.share_sheet_audience_signed_in
        ShareAudience.PEOPLE_ADDED -> Icons.Outlined.PersonOutline to Res.string.share_sheet_audience_people_added
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(
            text = stringResource(text),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun NoteLine(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
    )
}

@Composable
private fun ErrorLine(error: ShareSheetError) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 8.dp)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            Icons.Outlined.ErrorOutline,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = errorText(error),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun FilesSwitchRow(
    files: FilesOption,
    appliesOnUpdate: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(value = files.includeFiles, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(Res.string.share_sheet_include_files),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            val description = stringResource(Res.string.share_sheet_include_files_description)
            Text(
                text = if (appliesOnUpdate) {
                    description + " " + stringResource(Res.string.share_sheet_include_files_on_update)
                } else {
                    description
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(16.dp))
        AdaptiveSwitch(checked = files.includeFiles, onCheckedChange = null, enabled = enabled)
    }
}

/** Readers of the shared chat may open its library artifacts; off until turned on. */
@Composable
private fun ArtifactsSwitchRow(
    option: ArtifactsOption,
    appliesOnUpdate: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
) {
    val canShare = enabled && option.allowed > 0
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(value = option.include, enabled = canShare, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(Res.string.share_sheet_include_artifacts, option.allowed),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            val description = stringResource(Res.string.share_sheet_include_artifacts_description)
            val closed = option.shown - option.allowed
            Text(
                text = listOfNotNull(
                    description,
                    stringResource(Res.string.share_sheet_include_files_on_update).takeIf { appliesOnUpdate },
                    if (closed > 0) pluralStringResource(Res.plurals.share_sheet_artifacts_closed, closed, closed) else null,
                ).joinToString(" "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(16.dp))
        AdaptiveSwitch(checked = option.include, onCheckedChange = null, enabled = canShare)
    }
}

@Composable
private fun SheetRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    busy: Boolean = false,
    color: Color = MaterialTheme.colorScheme.onSurface,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // A held row reads as held, not as a tap that does nothing; its spinner stays full strength.
        val contentAlpha = Modifier.alpha(if (enabled) 1f else DISABLED_ROW_ALPHA)
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (color == MaterialTheme.colorScheme.onSurface) MaterialTheme.colorScheme.onSurfaceVariant else color,
            modifier = contentAlpha,
        )
        Spacer(Modifier.width(16.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = color,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).then(contentAlpha),
        )
        if (busy) AdaptiveCircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
    }
}

@Composable
private fun ButtonLabel(text: String, busy: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (busy) {
            AdaptiveCircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                color = LocalContentColor.current,
                strokeWidth = 2.dp,
            )
            Spacer(Modifier.width(8.dp))
        }
        Text(text)
    }
}

@Composable
private fun ConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    destructive: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AdaptiveAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            AdaptiveTextButton(onClick = onConfirm) {
                Text(
                    text = confirmLabel,
                    color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                )
            }
        },
        dismissButton = {
            AdaptiveTextButton(onClick = onDismiss) { Text(stringResource(Res.string.share_sheet_cancel)) }
        },
    )
}

@Composable
private fun errorText(error: ShareSheetError): String = when (error) {
    ShareSheetError.Network -> stringResource(Res.string.share_sheet_error_network)
    ShareSheetError.Forbidden -> stringResource(Res.string.share_sheet_error_forbidden)
    ShareSheetError.NotFound -> stringResource(Res.string.share_sheet_error_not_found)
    ShareSheetError.RateLimited -> stringResource(Res.string.share_sheet_error_rate_limited)
    ShareSheetError.Busy -> stringResource(Res.string.share_sheet_error_busy)
    ShareSheetError.TargetNotSaved -> stringResource(Res.string.share_sheet_error_target_not_saved)
    ShareSheetError.NoMessages -> stringResource(Res.string.share_sheet_error_no_messages)
    is ShareSheetError.ContentBlocked -> listOfNotNull(
        stringResource(Res.string.share_sheet_error_content_blocked),
        error.serverMessage?.takeIf { it.isNotBlank() },
    ).joinToString("\n")
    ShareSheetError.Generic -> stringResource(Res.string.share_sheet_error_generic)
}
