@file:Suppress("DEPRECATION")

package com.macwap.rasel.rdxTextView

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.os.Build
import android.text.Html
import android.text.SpannableStringBuilder
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.text.style.URLSpan
import android.util.AttributeSet
import android.view.View
import android.widget.TextView
import androidx.annotation.RequiresApi

@SuppressLint("AppCompatCustomView")
class RDxTextView(context: Context, attrs: AttributeSet? = null) : TextView(context,attrs) {

    companion object {
        private const val DEFAULT_COLOR = Color.RED

    }

    private var onRDxClick: ((RDxLinkItem) -> Unit)? = null
    private val modes = mutableSetOf<Mode?>()
    var defaultModeColor = DEFAULT_COLOR
    var mentionModeColor: Int? = null
    var hashTagModeColor: Int? = null
    var userBbModeColor: Int? = null
    var emailModeColor: Int? = null
    var phoneModeColor: Int? = null
    var urlModeColor: Int? = null
    var urlBbModeColor: Int? = null

    /** Images never grow taller than this many px (0 = no limit). */
    var maxImageHeight: Int = 0

    private var imageGetter: GlideImageGetter? = null

    private fun newImageGetter(): GlideImageGetter {
        imageGetter?.clear()
        return GlideImageGetter(this).also { imageGetter = it }
    }

    /** An image finished loading: lay the same text out again (do NOT re-parse it). */
    internal fun relayoutImages() {
        val current = text ?: return
        super.setText(current, BufferType.SPANNABLE)
        movementMethod = LinkMovementMethod.getInstance()
    }

    override fun onDetachedFromWindow() {
        imageGetter?.clear()
        super.onDetachedFromWindow()
    }

    init {
        highlightColor = Color.TRANSPARENT
    }

    @RequiresApi(Build.VERSION_CODES.FROYO)
    override fun setText(text: CharSequence?, type: BufferType) {
        if (text?.isEmpty() == true || modes.isNullOrEmpty()) {
            super.setText(text, type)
            return
        }

        val html: String? = bbCode(text)
        // Text with nothing HTML in it (no tag, no entity, no line break or doubled space that HTML would fold) comes out of the HTML parser
        // unchanged: it is taken as it is, without the parser and an image getter (a card's text is mostly this).
        val plain = html != null && html.none { it == '<' || it == '&' || it == '\n' || it == '\r' || it == '\t' } && !html.contains("  ")
        val sequence: CharSequence = if (plain) html else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            Html.fromHtml(
                html,
                Html.FROM_HTML_MODE_LEGACY,
                newImageGetter(),
                null
            )
        } else {
            Html.fromHtml(html, newImageGetter(), null)
        }


        val strBuilder = SpannableStringBuilder(sequence)
        val urls: Array<URLSpan> = strBuilder.getSpans(0, sequence.length, URLSpan::class.java)
        for (span in urls) {

            makeLinkClickable(strBuilder, span)
        }

        if (modes.contains(ModeHashtag)) linkRemainingHashtags(strBuilder)

        // A tap on an image reports it as a ModeBBImg item (originalText = the image url).
        for (img in strBuilder.getSpans(0, strBuilder.length, android.text.style.ImageSpan::class.java)) {
            val src = img.source ?: continue
            if (src == "ic_verified.png" || src.startsWith("data:")) continue
            val s = strBuilder.getSpanStart(img)
            val e = strBuilder.getSpanEnd(img)
            strBuilder.setSpan(object : ClickableSpan() {
                override fun updateDrawState(ds: TextPaint) { ds.isUnderlineText = false }
                override fun onClick(widget: View) {
                    onRDxClick?.invoke(RDxLinkItem(s, e, src, "", "", "", ModeBBImg))
                }
            }, s, e, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }


       movementMethod = LinkMovementMethod.getInstance()
        super.setText(strBuilder, type)
       movementMethod = LinkMovementMethod.getInstance()

    }

    /**
     * Safety net run on the FINISHED text: every `#word` that is not already inside a link gets the
     * hashtag colour and a click. The HTML-regex passes above can swallow a hashtag link (e.g. when a
     * later pattern rewrites the generated tag), which left hashtags plain black.
     */
    private fun linkRemainingHashtags(sb: SpannableStringBuilder) {
        val text = sb.toString()
        val matcher = java.util.regex.Pattern.compile("(?<![\\p{L}\\p{N}_&/#])#([\\p{L}\\p{N}_]{1,60})").matcher(text)
        while (matcher.find()) {
            val start = matcher.start()
            val end = matcher.end()
            if (sb.getSpans(start, end, ClickableSpan::class.java).isNotEmpty()) continue
            val tag = matcher.group(1) ?: continue
            if (tag.all { it.isDigit() }) continue          // "#1", "#2024" are not tags
            sb.setSpan(object : ClickableSpan() {
                override fun updateDrawState(tp: TextPaint) {
                    tp.isUnderlineText = false
                    tp.color = hashTagModeColor ?: defaultModeColor
                }

                override fun onClick(widget: View) {
                    val item = RDxLinkItem(start, end, "#$tag", "", tag, "#$tag", ModeHashtag)
                    postDelayed({ onRDxClick?.invoke(item) }, 10)
                }
            }, start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    fun addMode(vararg modes: Mode) {
        this.modes.addAll(modes)
    }


    @RequiresApi(Build.VERSION_CODES.FROYO)
    private fun bbCode(string: CharSequence?): String? {
        var text = string
        // A pass is run only if the text holds what the pass looks for ("@", "#", "[url=", "http"...): every regex over a text that cannot match
        // was time spent for nothing, and a card ran ten of them.
        val all = string?.toString().orEmpty()
        val hasAt = all.indexOf('@') >= 0
        val hasBracket = all.indexOf('[') >= 0
        modes.forEach { mode ->
            val skip = when (mode) {
                ModeMention, ModeEmail -> !hasAt
                ModeHashtag -> all.indexOf('#') < 0
                ModeBBUser -> !hasBracket || !all.contains("[user=")
                ModeBBUrl -> !hasBracket || !all.contains("[url=")
                ModePost -> !hasBracket || !all.contains("[post=")
                ModePage -> !hasBracket || !all.contains("[page=")
                ModeGroup -> !hasBracket || !all.contains("[group=")
                ModeBBImg -> !hasBracket || !all.contains("[img]")
                ModeBBCode -> !hasBracket
                ModeUrl -> !(all.contains("http") || all.contains("www.") || all.contains("pic."))
                ModeImageDisable -> !all.contains("<img")
                else -> false
            }
            if (skip) return@forEach

            when (mode) {

                ModeMention -> {
                    text = text?.replace(MENTION_PATTERN) {
                        "<a href=\"mention://{${it.value}},{${it.groupValues[1]}},{${it.value}}\">${it.value}</a>"
                    }
                }
                ModeBBUser -> {
                    text = text?.replace(BB_USER_PATTERN) {
                        "<a href=\"user://{${it.value}},{${it.groupValues[1]}},{${it.groupValues[2]}}\">${it.groupValues[2]}</a>"
                    }
                }
                ModeHashtag -> {
                    text = text?.replace(HASH_TAG_PATTERN) {
                        "<a href=\"hashtag://{${it.value}},{${it.groupValues[1]}},{${it.value}}\">${it.value}</a>"
                    }
                }
                ModeBBUrl -> {
                    text = text?.replace(BB_URL_PATTERN) {
                        "<a href=\"bbUrl://{${it.value}},{${it.groupValues[1]}},{${it.groupValues[2]}}\">${it.groupValues[2]}</a>"
                    }
                }
                ModeUrl -> {
                    // group 1 is the space or mark before the link: it stays outside, or the href starts with it (" https://") and the tap misses
                    text = text?.replace(URL_PATTERN) {
                        "${it.groupValues[1]}<a href=\"${it.groupValues[2]}\">${it.groupValues[2]}</a>"
                    }
                }
                ModeEmail -> {
                    text = text?.replace(EMAIL_PATTERN.toRegex()) {
                        "<a href=\"email://{${it.value}}\">${it.value}</a>"
                    }

                }
                ModePhone -> {
                    text = text?.replace(PHONE_PATTERN) {
                        "<a href=\"phone://{${it.value}}\">${it.value}</a>"
                    }

                }
                ModeImageDisable -> {
                    text = text?.replace(IMAGE_PATTERN) { "&empty;" }

                }
                ModePost -> {
                    text = text?.replace(BB_POST_PATTERN) {
                        "<a href=\"bbPost://{${it.value}},{${it.groupValues[1]}},{${it.groupValues[2]}}\">${it.groupValues[2]}</a>"
                    }
            }
                ModePage -> {
                    text = text?.replace(BB_PAGE_PATTERN) {
                        "<a href=\"bbPage://{${it.value}},{${it.groupValues[1]}},{${it.groupValues[2]}}\">${it.groupValues[2]}</a>"
                    }
            }
                ModeGroup -> {
                    text = text?.replace(BB_GROUP_PATTERN) {
                        "<a href=\"bbGroup://{${it.value}},{${it.groupValues[1]}},{${it.groupValues[2]}}\">${it.groupValues[2]}</a>"
                    }
            }
                ModeBBCode -> {
                    text = text?.replace(BB_BOLD_PATTERN) { "<b>${it.groupValues[1]}</b>" }
                    text = text?.replace(BB_ITALIC_PATTERN) { "<i>${it.groupValues[1]}</i>" }
                    text = text?.replace(BB_UNDERLINE_PATTERN) { "<u>${it.groupValues[1]}</u>" }
                    text =
                        text?.replace(BB_QUOTE_PATTERN) { "<blockquote>${it.groupValues[1]}</blockquote>" }
                    text = text?.replace(BB_BIG_PATTERN) { "<big>${it.groupValues[1]}</big>" }
                    text = text?.replace("[br]", "<br/>")
                    text = text?.replace(BB_COLOR_PATTERN) { "<font color=\"${it.groupValues[1]}\">${it.groupValues[2]}</font>" }



                }
                ModeBBImg -> {
                    text = text?.replace(IMG_URL_PATTERN) {
                        "<img src=\"${it.groupValues[1]}\"/>"
                    }
                }
                else -> {

                }
            }
        }

        return text?.toString()
    }


    private fun makeLinkClickable(strBuilder: SpannableStringBuilder, span: URLSpan?) {
        val start: Int = strBuilder.getSpanStart(span)
        val end: Int = strBuilder.getSpanEnd(span)
        val flags: Int = strBuilder.getSpanFlags(span)
        val clickable: ClickableSpan = object : ClickableSpan() {

            override fun updateDrawState(tp: TextPaint) {
                tp.isUnderlineText = false

                when (span?.url?.substringBefore("://")) {
                    "mention" -> {
                        tp.color = mentionModeColor ?: defaultModeColor
                    }
                    "hashtag" -> {
                        tp.color = hashTagModeColor ?: defaultModeColor

                    }
                    "user" -> {
                        tp.color = userBbModeColor ?: defaultModeColor

                    }
                    "bbUrl" -> {
                        tp.color = urlBbModeColor ?: defaultModeColor

                    }
                    "bbPage" -> {
                    tp.color = urlBbModeColor ?: defaultModeColor

                }
                    "bbGroup" -> {
                    tp.color = urlBbModeColor ?: defaultModeColor

                }
                    "bbPost" -> {
                    tp.color = urlBbModeColor ?: defaultModeColor

                }
                    "http", "https" -> {
                        tp.color = urlModeColor ?: defaultModeColor

                    }
                    "email" -> {
                        tp.color = emailModeColor ?: defaultModeColor

                    }
                    "phone" -> {
                        tp.color = phoneModeColor ?: defaultModeColor

                    }
                    else -> {
                        tp.color = urlModeColor ?: defaultModeColor

                    }
                }

            }

            override fun onClick(widget: View) {
                var value1 = ""
                var value2 = ""
                var value3 = ""
                val type = span?.url?.substringBefore("://")
                var index = span?.url?.substringAfter("://")
                if (index?.length !in 0..2) {
                    index = index?.substring(1, index.length - 1)

                }
                val array = index?.split("},{")?.toTypedArray()
                val autoLinkItem: RDxLinkItem
                when (array?.size) {
                    0 -> {
                    }
                    1 -> {
                        value1 = array[0]
                    }
                    2 -> {
                        value1 = array[0]
                        value2 = array[1]

                    }
                    3 -> {
                        value1 = array[0]
                        value2 = array[1]
                        value3 = array[2]
                    }
                    else -> {


                        value1 = array?.get(0) ?: ""
                        value2 = array?.get(1) ?: ""
                        value3 = array?.get(2) ?: ""
                    }

                }


                when (type) {
                    "mention" -> {
                        autoLinkItem =
                            RDxLinkItem(start, end, value1, "", value2, value3, ModeMention)
                    }
                    "hashtag" -> {
                        autoLinkItem =
                            RDxLinkItem(start, end, value1, "", value2, value3, ModeHashtag)
                    }
                    "user" -> {
                        autoLinkItem =
                            RDxLinkItem(start, end, value1, "", value2, value3, ModeBBUser)
                    }
                    "http", "https" -> {
                        autoLinkItem = RDxLinkItem(start, end, span.url, "", "", "", ModeUrl)

                    }
                    "bbUrl" -> {
                        autoLinkItem =
                            RDxLinkItem(start, end, value1, "", value2, value3, ModeBBUrl)

                    }
                    "bbPost" -> {
                    autoLinkItem =
                        RDxLinkItem(start, end, value1, "", value2, value3, ModePost)

                }
                    "bbGroup" -> {
                    autoLinkItem =
                        RDxLinkItem(start, end, value1, "", value2, value3, ModeGroup)

                }
                    "bbPage" -> {
                    autoLinkItem =
                        RDxLinkItem(start, end, value1, "", value2, value3, ModePage)

                }
                    "email" -> {
                        autoLinkItem = RDxLinkItem(start, end, value1, "", "", value1, ModeEmail)

                    }
                    "phone" -> {
                        autoLinkItem = RDxLinkItem(start, end, value1, "", "", value1, ModePhone)

                    }
                    else -> {
                        val url = span?.url.orEmpty()
                        autoLinkItem = if (url.startsWith("www.", true) || url.startsWith("pic.", true))
                            RDxLinkItem(start, end, "http://$url", "", "", "", ModeUrl)
                        else RDxLinkItem(start, end, span?.url, "", "", "", null)

                    }
                }
                postDelayed({ onRDxClick?.invoke(autoLinkItem) }, 10)

            }
        }
        strBuilder.setSpan(clickable, start, end, flags)
        strBuilder.removeSpan(span)
    }

    fun onRDxClick(body: (RDxLinkItem) -> Unit) {
        onRDxClick = body
    }


}