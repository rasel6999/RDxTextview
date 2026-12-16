package com.macwap.rasel.rdxTextView

import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.Animatable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.text.Html
import android.util.Base64
import androidx.appcompat.content.res.AppCompatResources
import com.bumptech.glide.Glide
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.request.transition.Transition
import com.macwap.rasel.R

/**
 * Loads the images of an `<img>` tag (BBCode `[img]` and raw HTML) with Glide: cached, off the main
 * thread, animated GIFs work, and every image is scaled to the TextView's width (never wider than
 * the text area, never taller than [RDxTextView.maxImageHeight]). Until an image arrives a neutral
 * 16:9 placeholder box holds its place so the text does not jump; a failed image collapses to nothing.
 * Requests are cancelled when the text changes or the view detaches.
 */
internal class GlideImageGetter(private val textView: RDxTextView) : Html.ImageGetter {

    private val targets = mutableListOf<CustomTarget<Drawable>>()

    /** A drawable whose real content is swapped in once Glide has it. */
    private class SlotDrawable : Drawable() {
        var content: Drawable? = null
        override fun draw(canvas: Canvas) { content?.draw(canvas) }
        override fun setAlpha(alpha: Int) { content?.alpha = alpha }
        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) { content?.colorFilter = colorFilter }
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    override fun getDrawable(source: String): Drawable {
        val context = textView.context

        if (source.startsWith("data:image")) {
            return try {
                val data = Base64.decode(source.substringAfter("base64,"), Base64.DEFAULT)
                val bitmap = BitmapFactory.decodeByteArray(data, 0, data.size)
                BitmapDrawable(context.resources, bitmap).also { fit(it, it.intrinsicWidth, it.intrinsicHeight) }
            } catch (e: Exception) {
                emptyDrawable()
            }
        }

        if (source == "ic_verified.png") {
            val icon = AppCompatResources.getDrawable(context, R.drawable.ic_verified) ?: return emptyDrawable()
            val size = (textView.textSize * 1.1f).toInt()
            icon.setBounds(0, 0, size, size)
            return icon
        }

        val slot = SlotDrawable()
        val width = availableWidth()
        val placeholder = ColorDrawable(Color.parseColor("#14000000"))
        slot.content = placeholder
        slot.setBounds(0, 0, width, (width * 9f / 16f).toInt())
        placeholder.bounds = slot.bounds

        val target = object : CustomTarget<Drawable>() {
            override fun onResourceReady(resource: Drawable, transition: Transition<in Drawable>?) {
                fit(resource, resource.intrinsicWidth, resource.intrinsicHeight)
                resource.callback = object : Drawable.Callback {
                    override fun invalidateDrawable(who: Drawable) = textView.invalidate()
                    override fun scheduleDrawable(who: Drawable, what: Runnable, time: Long) = textView.postDelayed(what, time - android.os.SystemClock.uptimeMillis()).let { }
                    override fun unscheduleDrawable(who: Drawable, what: Runnable) { textView.removeCallbacks(what) }
                }
                slot.content = resource
                slot.bounds = resource.bounds
                if (resource is Animatable) resource.start()
                textView.relayoutImages()
            }

            override fun onLoadFailed(errorDrawable: Drawable?) {
                slot.content = null
                slot.setBounds(0, 0, 0, 0)
                textView.relayoutImages()
            }

            override fun onLoadCleared(placeholder: Drawable?) {
                (slot.content as? Animatable)?.stop()
            }
        }
        targets.add(target)
        Glide.with(context.applicationContext).load(source).into(target)
        return slot
    }

    fun clear() {
        val context = textView.context.applicationContext
        targets.forEach { try { Glide.with(context).clear(it) } catch (e: Exception) { } }
        targets.clear()
    }

    /** Width the images may use: the text area, or a screen-based guess before the first layout. */
    private fun availableWidth(): Int {
        val w = textView.width - textView.paddingLeft - textView.paddingRight
        if (w > 0) return w
        val screen = textView.resources.displayMetrics.widthPixels
        return (screen - 48 * textView.resources.displayMetrics.density).toInt()
    }

    /** Scales [d] down to the text width and the max height, keeping its aspect ratio. */
    private fun fit(d: Drawable, iw: Int, ih: Int) {
        if (iw <= 0 || ih <= 0) {
            d.bounds = Rect(0, 0, 0, 0)
            return
        }
        var scale = minOf(1f, availableWidth().toFloat() / iw)
        val maxH = textView.maxImageHeight
        if (maxH > 0 && ih * scale > maxH) scale = maxH.toFloat() / ih
        d.setBounds(0, 0, (iw * scale).toInt().coerceAtLeast(1), (ih * scale).toInt().coerceAtLeast(1))
    }

    private fun emptyDrawable(): Drawable = ColorDrawable(Color.TRANSPARENT).also { it.setBounds(0, 0, 0, 0) }
}
