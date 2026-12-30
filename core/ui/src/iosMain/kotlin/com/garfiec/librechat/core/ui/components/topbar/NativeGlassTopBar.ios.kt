package com.garfiec.librechat.core.ui.components.topbar

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.uikit.LocalUIViewController
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.ui.theme.LocalDarkTheme
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSizeMake
import platform.Foundation.NSClassFromString
import platform.UIKit.NSDirectionalRectEdgeTrailing
import platform.UIKit.NSFontAttributeName
import platform.UIKit.NSLineBreakByTruncatingTail
import platform.UIKit.UIAction
import platform.UIKit.UIActivityIndicatorView
import platform.UIKit.UIActivityIndicatorViewStyleMedium
import platform.UIKit.UIAlertAction
import platform.UIKit.UIAlertActionStyleCancel
import platform.UIKit.UIAlertActionStyleDefault
import platform.UIKit.UIAlertController
import platform.UIKit.UIAlertControllerStyleAlert
import platform.UIKit.UIBarButtonItem
import platform.UIKit.UIBarButtonItemStyle
import platform.UIKit.UIButton
import platform.UIKit.UIButtonConfiguration
import platform.UIKit.UIColor
import platform.UIKit.UIContentSizeCategoryLarge
import platform.UIKit.UIControlEventTouchUpInside
import platform.UIKit.UIDeferredMenuElement
import platform.UIKit.UIFont
import platform.UIKit.UIFontWeightSemibold
import platform.UIKit.UIImage
import platform.UIKit.UIImageSymbolConfiguration
import platform.UIKit.UIKeyInputProtocol
import platform.UIKit.UILargeContentViewerInteraction
import platform.UIKit.UIMenu
import platform.UIKit.UIMenuElementAttributesDestructive
import platform.UIKit.UIMenuElementAttributesDisabled
import platform.UIKit.UIMenuElementState
import platform.UIKit.UIMenuOptionsDisplayInline
import platform.UIKit.UINavigationBar
import platform.UIKit.UINavigationItem
import platform.UIKit.UINavigationItemStyle
import platform.UIKit.UITextField
import platform.UIKit.UIUserInterfaceStyle
import platform.UIKit.UIView
import platform.UIKit.UIViewAutoresizingFlexibleHeight
import platform.UIKit.UIViewAutoresizingFlexibleWidth
import platform.UIKit.UIViewController
import platform.UIKit.accessibilityLabel
import platform.UIKit.addInteraction
import platform.UIKit.labelColor
import platform.UIKit.largeContentTitle
import platform.UIKit.showsLargeContentViewer
import platform.UIKit.systemRedColor
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import kotlin.math.abs

/** Until the bar reports its own height (it can differ by device and iOS release). */
private const val INITIAL_BAR_HEIGHT = 52f

/** Differs from every real height, so the next layout pass reports whatever it measures. */
private const val UNREPORTED_HEIGHT = -1.0

/** The system navigation title's size, which it keeps at every Dynamic Type setting. */
private const val TITLE_POINT_SIZE = 17.0

/** Between a text action's leading glyph and its label. */
private const val TEXT_ACTION_IMAGE_PADDING = 4.0

/** ObjC superclass of CMP's `InteropWrappingView`, the view that owns an interop view's touches. */
private const val INTEROP_WRAPPER_CLASS = "CMPInteropWrappingView"
private const val INTEROP_WRAPPER_MAX_DEPTH = 4

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal actual fun NativeGlassTopBar(spec: AdaptiveTopBarSpec, modifier: Modifier) {
    val host = LocalUIViewController.current
    val latestSpec = rememberUpdatedState(spec)
    val gate = LocalNativeOverlayGate.current
    var bounds by remember { mutableStateOf<Rect?>(null) }
    val hidden by remember(gate) { derivedStateOf { gate.hides(bounds) } }
    val touchable = !gate.suppressed
    val page = LocalSlidingPage.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val view = remember { NativeBarRef() }
    var clipShift by remember { mutableIntStateOf(0) }
    val dark = LocalDarkTheme.current
    val accent = MaterialTheme.colorScheme.primary
    val snapshot = remember(spec) { spec.snapshot() }
    var barHeight by remember { mutableFloatStateOf(INITIAL_BAR_HEIGHT) }

    Column(modifier = modifier) {
        Spacer(Modifier.windowInsetsTopHeight(WindowInsets.statusBars))
        UIKitView(
            factory = { NativeBarContainer(latestSpec, host) { barHeight = it }.also { bar -> view.bar = bar } },
            update = { it.apply(snapshot, hidden, touchable, dark, accent) },
            // The two offsets cancel out, moving only the clip between them. Read while placing, so
            // the clip keeps up with the sliding page.
            modifier = Modifier
                .fillMaxWidth()
                .height(barHeight.dp)
                .onGloballyPositioned { bounds = it.boundsInRoot() }
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints)
                    layout(placeable.width, placeable.height) {
                        coordinates?.let { clipShift = page?.barClipShift(it, rtl) ?: 0 }
                        view.bar?.setClipped(clipShift != 0)
                        placeable.place(clipShift, 0)
                    }
                }
                .clipToBounds()
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints)
                    layout(placeable.width, placeable.height) { placeable.place(-clipShift, 0) }
                },
            properties = UIKitInteropProperties(isNativeAccessibilityEnabled = true, placedAsOverlay = true),
        )
    }
}

private class NativeBarRef {
    var bar: NativeBarContainer? = null
}

/**
 * The lambda-free part of a spec: what the UIKit items show. Rebuilding bar items dismisses an open
 * menu, so they are rebuilt only when this changes. Menu *contents* are left out on purpose — menus
 * are built from the latest spec each time they open.
 */
internal data class BarSnapshot(
    val navSymbol: String?,
    val navLabel: String?,
    val titleText: String?,
    val titleSubtitle: String?,
    val titleStyle: BarTitleStyle,
    val titleAlignment: BarTitleAlignment,
    val titleTappable: Boolean,
    val actions: List<ActionSnapshot>,
)

internal data class ActionSnapshot(
    val id: String,
    val kind: String,
    val symbol: String,
    val label: String,
    val checked: Boolean,
    val tint: BarTint,
    val enabled: Boolean,
    val busy: Boolean = false,
    val checkedTint: Color? = null,
    /** A text action's leading glyph colour ([BarAction.Text.iconTint]). */
    val iconTint: Color? = null,
    val accessibilityLabel: String? = null,
)

internal fun AdaptiveTopBarSpec.snapshot() = BarSnapshot(
    navSymbol = navigation?.icon?.sfSymbol,
    navLabel = navigation?.contentDescription,
    titleText = title.text,
    titleSubtitle = title.subtitle,
    titleStyle = title.style,
    titleAlignment = title.alignment,
    titleTappable = title.onClick != null || title.rename != null,
    actions = actions.mapNotNull { action ->
        when (action) {
            is BarAction.Icon -> ActionSnapshot(
                action.id, "icon", action.icon.sfSymbol, action.label, false, action.tint, action.enabled && !action.busy,
                busy = action.busy,
            )
            is BarAction.Text -> ActionSnapshot(
                action.id, "text", action.leadingIcon?.sfSymbol.orEmpty(), action.label, false, BarTint.DEFAULT, action.enabled,
                iconTint = action.iconTint,
                accessibilityLabel = action.accessibilityLabel,
            )
            is BarAction.Toggle -> ActionSnapshot(
                action.id, "toggle",
                if (action.checked) action.iconOn.sfSymbol else action.iconOff.sfSymbol,
                action.label, action.checked, BarTint.DEFAULT, true,
                checkedTint = action.checkedTint,
            )
            is BarAction.Menu -> ActionSnapshot(action.id, "menu", action.icon.sfSymbol, action.label, false, BarTint.DEFAULT, true)
            is BarAction.Custom -> null
        }
    },
)

@OptIn(ExperimentalForeignApi::class)
private class NativeBarContainer(
    private val spec: State<AdaptiveTopBarSpec>,
    private val host: UIViewController,
    private val onHeight: (Float) -> Unit,
) : UIView(frame = CGRectMake(0.0, 0.0, 400.0, INITIAL_BAR_HEIGHT.toDouble())) {

    private val bar = UINavigationBar(frame = bounds)
    private val item = UINavigationItem(title = "")
    private var applied: BarSnapshot? = null
    private var appliedDark: Boolean? = null
    private var appliedAccent: Color? = null
    private var reportedHeight = INITIAL_BAR_HEIGHT.toDouble()
    private var loggedMissingWrapper = false

    init {
        backgroundColor = UIColor.clearColor
        opaque = false
        bar.autoresizingMask = UIViewAutoresizingFlexibleWidth or UIViewAutoresizingFlexibleHeight
        bar.setItems(listOf(item), animated = false)
        addSubview(bar)
    }

    override fun layoutSubviews() {
        super.layoutSubviews()
        val width = bounds.useContents { size.width }
        val fitted = bar.sizeThatFits(CGSizeMake(width, 1000.0)).useContents { height }
        if (fitted > 0 && abs(fitted - reportedHeight) > 0.5) {
            reportedHeight = fitted
            // Not inline: this runs inside UIKit's layout pass, and writing Compose state here can
            // start a Compose layout while nodes are being detached (#533). The next main-queue turn
            // is outside both passes.
            dispatch_async(dispatch_get_main_queue()) {
                if (window != null) {
                    onHeight(fitted.toFloat())
                } else if (reportedHeight == fitted) {
                    // Dropped: forget it so the next layout pass after reattaching reports again.
                    reportedHeight = UNREPORTED_HEIGHT
                }
            }
        }
    }

    /** CMP sizes an overlay's wrapper to its Compose clip but lets the view draw past it. */
    fun setClipped(clipped: Boolean) {
        interopWrapper()?.clipsToBounds = clipped
    }

    fun apply(snapshot: BarSnapshot, hidden: Boolean, touchable: Boolean, dark: Boolean, accent: Color) {
        val targetAlpha = if (hidden) 0.0 else 1.0
        if (alpha != targetAlpha) UIView.animateWithDuration(0.2) { alpha = targetAlpha }
        userInteractionEnabled = touchable
        // Overlay interop views are UIKit subviews above the canvas, hit-tested by UIKit alone, so
        // Compose z-order can't route a touch past them. Disabling only this view still leaves CMP's
        // wrapper catching taps over the bar's strip — dead buttons on whatever covers the bar.
        interopWrapper()?.userInteractionEnabled = touchable
        if (dark != appliedDark) {
            overrideUserInterfaceStyle = if (dark) {
                UIUserInterfaceStyle.UIUserInterfaceStyleDark
            } else {
                UIUserInterfaceStyle.UIUserInterfaceStyleLight
            }
            appliedDark = dark
        }
        if (accent != appliedAccent) {
            bar.tintColor = accent.toUIColor()
            appliedAccent = accent
        }
        if (snapshot != applied) {
            rebuild(snapshot)
            applied = snapshot
        }
    }

    /** CMP's wrapper around this view; matched by class so an extra host layer can't hide it. */
    private fun interopWrapper(): UIView? {
        val wrapperClass = NSClassFromString(INTEROP_WRAPPER_CLASS)
        var view = superview
        repeat(INTEROP_WRAPPER_MAX_DEPTH) {
            val candidate = view ?: return@repeat
            if (wrapperClass != null && candidate.isKindOfClass(wrapperClass)) return candidate
            view = candidate.superview
        }
        if (superview != null && !loggedMissingWrapper) {
            loggedMissingWrapper = true
            Logger.w { "$INTEROP_WRAPPER_CLASS not found above the glass bar; covered taps may not land" }
        }
        return null
    }

    private fun rebuild(snapshot: BarSnapshot) {
        item.leftBarButtonItem = snapshot.navSymbol?.let { symbol ->
            UIBarButtonItem(
                primaryAction = UIAction.actionWithTitle(
                    title = snapshot.navLabel.orEmpty(),
                    image = UIImage.systemImageNamed(symbol),
                    identifier = null,
                    handler = { _ -> spec.value.navigation?.onClick?.invoke() },
                ),
            )
        }

        item.style = when (snapshot.titleAlignment) {
            BarTitleAlignment.CENTER -> UINavigationItemStyle.UINavigationItemStyleNavigator
            BarTitleAlignment.LEADING, BarTitleAlignment.FILL -> UINavigationItemStyle.UINavigationItemStyleEditor
        }
        val text = snapshot.titleText
        if (text != null && (snapshot.titleTappable || snapshot.titleStyle == BarTitleStyle.CHIP)) {
            item.title = null
            item.titleView = titleButton(text, chevron = snapshot.titleStyle == BarTitleStyle.CHIP)
        } else {
            item.titleView = null
            item.title = text
        }
        item.subtitle = snapshot.titleSubtitle

        // UIKit lays right-hand items out from the trailing edge inward.
        item.rightBarButtonItems = snapshot.actions.reversed().map { barButton(it) }
    }

    private fun titleButton(text: String, chevron: Boolean): UIButton {
        // Pinned the way the system title is: a button follows Dynamic Type and outgrows the fixed bar,
        // so the size stays at 17pt and the large content viewer (long press) shows it bigger.
        val font = UIFont.systemFontOfSize(TITLE_POINT_SIZE, weight = UIFontWeightSemibold)
        val configuration = UIButtonConfiguration.plainButtonConfiguration().apply {
            title = text
            // A configuration title wraps by default, and the bar clips the extra lines.
            titleLineBreakMode = NSLineBreakByTruncatingTail
            titleTextAttributesTransformer = { attributes ->
                HashMap<Any?, Any?>(attributes ?: emptyMap<Any?, Any?>()).apply { put(NSFontAttributeName, font) }
            }
            baseForegroundColor = UIColor.labelColor
            if (chevron) {
                image = UIImage.systemImageNamed("chevron.down")
                preferredSymbolConfigurationForImage = UIImageSymbolConfiguration.configurationWithFont(font)
                imagePlacement = NSDirectionalRectEdgeTrailing
                imagePadding = 4.0
            }
        }
        val button = UIButton.buttonWithConfiguration(configuration, primaryAction = null)
        // Caps the trait the configuration reads too, in case it scales the given font itself.
        button.maximumContentSizeCategory = UIContentSizeCategoryLarge
        button.showsLargeContentViewer = true
        button.largeContentTitle = text
        button.addInteraction(UILargeContentViewerInteraction())
        button.addAction(
            UIAction.actionWithTitle(title = text, image = null, identifier = null) { _ -> onTitleTapped() },
            forControlEvents = UIControlEventTouchUpInside,
        )
        return button
    }

    private fun onTitleTapped() {
        val title = spec.value.title
        title.onClick?.let {
            it()
            return
        }
        title.rename?.let { presentRename(it) }
    }

    private fun barButton(action: ActionSnapshot): UIBarButtonItem {
        if (action.busy) return busyBarButton(action.label, bar.tintColor)
        val image = if (action.symbol.isEmpty()) null else UIImage.systemImageNamed(action.symbol)
        if (action.kind == "text" && image != null) return labelledGlyphButton(action, image)
        return when (action.kind) {
            "menu" -> UIBarButtonItem(
                image = image,
                style = UIBarButtonItemStyle.UIBarButtonItemStylePlain,
                target = null,
                action = null,
            ).apply {
                accessibilityLabel = action.label
                menu = UIMenu.menuWithTitle(
                    title = "",
                    children = listOf(
                        UIDeferredMenuElement.elementWithUncachedProvider { completion ->
                            releaseIdleFocus()
                            completion?.invoke(menuChildren(action.id))
                        },
                    ),
                )
            }

            else -> UIBarButtonItem(
                primaryAction = UIAction.actionWithTitle(
                    title = action.label,
                    // A text action is a title-only item; an image would turn it into an icon button.
                    image = image.takeIf { action.kind != "text" },
                    identifier = null,
                    handler = { _ -> invokeAction(action.id) },
                ),
            ).apply {
                enabled = action.enabled
                selected = action.checked
                when {
                    action.tint == BarTint.DESTRUCTIVE -> tintColor = UIColor.systemRedColor
                    action.checked -> tintColor = action.checkedTint?.toUIColor() ?: bar.tintColor
                }
            }
        }
    }

    /**
     * A text action with a leading glyph (the chat's pull request chip). A bar item shows an image or
     * a title, never both, so this one is a button. UIKit can't draw the corner dot, so the
     * accessibility label carries what the tints say.
     */
    private fun labelledGlyphButton(action: ActionSnapshot, image: UIImage): UIBarButtonItem {
        val font = UIFont.systemFontOfSize(TITLE_POINT_SIZE)
        val glyphTint = action.iconTint?.toUIColor()
        val configuration = UIButtonConfiguration.plainButtonConfiguration().apply {
            title = action.label
            titleLineBreakMode = NSLineBreakByTruncatingTail
            titleTextAttributesTransformer = { attributes ->
                HashMap<Any?, Any?>(attributes ?: emptyMap<Any?, Any?>()).apply { put(NSFontAttributeName, font) }
            }
            this.image = image
            preferredSymbolConfigurationForImage = UIImageSymbolConfiguration.configurationWithFont(font)
            imagePadding = TEXT_ACTION_IMAGE_PADDING
            baseForegroundColor = UIColor.labelColor
            if (glyphTint != null) imageColorTransformer = { _ -> glyphTint }
        }
        val label = action.accessibilityLabel ?: action.label
        val button = UIButton.buttonWithConfiguration(configuration, primaryAction = null)
        button.maximumContentSizeCategory = UIContentSizeCategoryLarge
        button.enabled = action.enabled
        button.accessibilityLabel = label
        button.addAction(
            UIAction.actionWithTitle(title = action.label, image = null, identifier = null) { _ -> invokeAction(action.id) },
            forControlEvents = UIControlEventTouchUpInside,
        )
        return UIBarButtonItem(customView = button).apply { accessibilityLabel = label }
    }

    private fun invokeAction(id: String) {
        when (val action = spec.value.actions.firstOrNull { it.id == id }) {
            is BarAction.Icon -> action.onClick()
            is BarAction.Toggle -> action.onCheckedChange(!action.checked)
            is BarAction.Text -> action.onClick()
            is BarAction.Menu, is BarAction.Custom, null -> Unit
        }
    }

    /**
     * iOS 27 reloads the first responder's keyboard as a menu opens, and Compose always leaves one of
     * its own views as first responder, so the menu would bring up a keyboard nobody asked for. A
     * text field keeps its focus. Twice, because resigning can hand focus to Compose's root view.
     */
    private fun releaseIdleFocus() {
        repeat(2) {
            val focused = window?.firstResponder() ?: return
            if (focused is UIKeyInputProtocol) return
            focused.resignFirstResponder()
        }
    }

    private fun UIView.firstResponder(): UIView? =
        if (isFirstResponder()) this else subviews.firstNotNullOfOrNull { (it as? UIView)?.firstResponder() }

    private fun menuChildren(menuId: String): List<Any?> {
        val menu = spec.value.actions.firstOrNull { it.id == menuId } as? BarAction.Menu ?: return emptyList()
        // Destructive items form a group of their own, as in the drawn menu.
        val groups = menu.sections.flatMap { section -> section.items.partition { !it.destructive }.toList() }
        return groups.filter { it.isNotEmpty() }.map { items ->
            UIMenu.menuWithTitle(
                title = "",
                image = null,
                identifier = null,
                options = UIMenuOptionsDisplayInline,
                children = items.map { menuItem ->
                    UIAction.actionWithTitle(
                        title = menuItem.label,
                        // Without icons, as every Liquid Glass menu (AdaptiveDropdownMenuItem).
                        image = null,
                        identifier = null,
                        handler = { _ -> findMenuItem(menuId, menuItem.id)?.onClick?.invoke() },
                    ).apply {
                        if (menuItem.checked) state = UIMenuElementState.UIMenuElementStateOn
                        attributes = (if (menuItem.destructive) UIMenuElementAttributesDestructive else 0uL) or
                            (if (menuItem.enabled) 0uL else UIMenuElementAttributesDisabled)
                        menuItem.subtitle?.let { subtitle = it }
                    }
                },
            )
        }
    }

    // Looked up again at tap time: the spec may have changed while the menu was open.
    private fun findMenuItem(menuId: String, itemId: String): BarMenuItem? =
        (spec.value.actions.firstOrNull { it.id == menuId } as? BarAction.Menu)
            ?.sections?.flatMap { it.items }?.firstOrNull { it.id == itemId }

    private fun presentRename(rename: BarRename) {
        val alert = UIAlertController.alertControllerWithTitle(
            title = rename.dialogTitle,
            message = null,
            preferredStyle = UIAlertControllerStyleAlert,
        )
        alert.addTextFieldWithConfigurationHandler { field -> field?.text = rename.initial }
        alert.addAction(UIAlertAction.actionWithTitle(rename.cancelLabel, UIAlertActionStyleCancel, null))
        alert.addAction(
            UIAlertAction.actionWithTitle(rename.confirmLabel, UIAlertActionStyleDefault) { _ ->
                val typed = (alert.textFields?.firstOrNull() as? UITextField)?.text?.trim()
                if (!typed.isNullOrEmpty() && typed != rename.initial) {
                    // Re-read: the rename belongs to whatever conversation is on screen now.
                    spec.value.title.rename?.onCommit?.invoke(typed)
                }
            },
        )
        var top: UIViewController = host
        while (true) top = top.presentedViewController ?: break
        top.presentViewController(alert, animated = true, completion = null)
    }
}

/**
 * A busy icon action: a spinner where the icon was, as the Compose bars draw it. The indicator
 * takes no touches, so the action can't fire again while it runs.
 */
internal fun busyBarButton(label: String, tint: UIColor?): UIBarButtonItem {
    val indicator = UIActivityIndicatorView(activityIndicatorStyle = UIActivityIndicatorViewStyleMedium).apply {
        tint?.let { color = it }
        accessibilityLabel = label
        startAnimating()
    }
    return UIBarButtonItem(customView = indicator).apply { accessibilityLabel = label }
}

private fun Color.toUIColor(): UIColor =
    UIColor.colorWithRed(red.toDouble(), green.toDouble(), blue.toDouble(), alpha.toDouble())
