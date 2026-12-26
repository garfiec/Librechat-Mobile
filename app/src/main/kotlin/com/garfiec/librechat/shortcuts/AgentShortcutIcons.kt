package com.garfiec.librechat.shortcuts

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.ui.graphics.toArgb
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.garfiec.librechat.core.common.extensions.firstGrapheme
import com.garfiec.librechat.core.ui.components.avatarColorForSeed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Renders bitmaps for agent launcher shortcuts, Direct Share icons, and home-screen widget tiles.
 *
 * Launcher shortcuts render full-bleed `324x324` adaptive icons with NO app badge drawn on top:
 * Android 8+ composites the Switchboard badge automatically onto pinned and dynamic shortcuts.
 */
object AgentShortcutIcons {
    /** Adaptive-icon canvas edge in px (xxhdpi), matching ArtifactShortcutHelper. */
    private const val SHORTCUT_ICON_SIZE_PX = 324
    private const val WIDGET_AVATAR_SIZE_PX = 128
    private const val AVATAR_FETCH_TIMEOUT_MS = 2_500L
    private const val GLYPH_SIZE_RATIO = 0.42f

    suspend fun renderShortcutBitmap(
        context: Context,
        agentId: String,
        label: String,
        avatarUrl: String? = null,
        emoji: String? = null,
    ): Bitmap = withContext(Dispatchers.Default) {
        val customEmoji = emoji?.trim()?.takeIf { it.isNotEmpty() }
        if (customEmoji != null) {
            return@withContext renderGlyphBitmap(
                seed = agentId,
                glyph = customEmoji,
                sizePx = SHORTCUT_ICON_SIZE_PX,
                bold = false,
            )
        }
        val fetched = avatarUrl?.takeIf { it.isNotBlank() }?.let { url ->
            fetchAvatarBitmap(context, url, SHORTCUT_ICON_SIZE_PX)
        }
        if (fetched != null) {
            return@withContext centerCropBitmap(fetched, SHORTCUT_ICON_SIZE_PX)
        }
        val initial = label.trim().firstGrapheme().uppercase().ifBlank { "A" }
        renderGlyphBitmap(
            seed = agentId,
            glyph = initial,
            sizePx = SHORTCUT_ICON_SIZE_PX,
            bold = true,
        )
    }

    /** Renders a circular avatar or monogram bitmap suitable for RemoteViews widget tiles. */
    suspend fun renderWidgetAvatarBitmap(
        context: Context,
        agentId: String,
        label: String,
        avatarUrl: String? = null,
    ): Bitmap = withContext(Dispatchers.Default) {
        val square = avatarUrl?.takeIf { it.isNotBlank() }
            ?.let { fetchAvatarBitmap(context, it, WIDGET_AVATAR_SIZE_PX) }
            ?.let { centerCropBitmap(it, WIDGET_AVATAR_SIZE_PX) }
            ?: renderGlyphBitmap(
                seed = agentId,
                glyph = label.trim().firstGrapheme().uppercase().ifBlank { "A" },
                sizePx = WIDGET_AVATAR_SIZE_PX,
                bold = true,
            )
        clipCircle(square)
    }

    private suspend fun fetchAvatarBitmap(context: Context, url: String, sizePx: Int): Bitmap? =
        withTimeoutOrNull(AVATAR_FETCH_TIMEOUT_MS) {
            runCatching {
                val loader = SingletonImageLoader.get(context.applicationContext)
                val request = ImageRequest.Builder(context.applicationContext)
                    .data(url)
                    .size(sizePx, sizePx)
                    .scale(coil3.size.Scale.FILL)
                    .allowHardware(false)
                    .build()
                val result = loader.execute(request) as? SuccessResult ?: return@runCatching null
                result.image.toBitmap()
            }.getOrNull()
        }

    internal fun renderGlyphBitmap(
        seed: String,
        glyph: String,
        sizePx: Int,
        bold: Boolean,
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(avatarColorForSeed(seed).toArgb())

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            textSize = sizePx * GLYPH_SIZE_RATIO
            if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val centerY = sizePx / 2f - (paint.descent() + paint.ascent()) / 2f
        canvas.drawText(glyph, sizePx / 2f, centerY, paint)
        return bitmap
    }

    private fun centerCropBitmap(source: Bitmap, sizePx: Int): Bitmap {
        val output = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val side = minOf(source.width, source.height).coerceAtLeast(1)
        val left = (source.width - side) / 2
        val top = (source.height - side) / 2
        val srcRect = Rect(left, top, left + side, top + side)
        val dstRect = RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat())
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(source, srcRect, dstRect, paint)
        return output
    }

    private fun clipCircle(source: Bitmap): Bitmap {
        val size = minOf(source.width, source.height)
        val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val radius = size / 2f
        canvas.drawCircle(radius, radius, radius, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        canvas.drawBitmap(source, 0f, 0f, paint)
        return output
    }
}
