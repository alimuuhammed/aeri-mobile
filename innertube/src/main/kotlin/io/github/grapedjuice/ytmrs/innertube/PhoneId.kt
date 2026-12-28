package io.github.grapedjuice.ytmrs.innertube

/**
 * The ids of songs that are files on this phone. The dot keeps them apart from YouTube's ids, which
 * never have one, so nothing that checks for a video id takes one for a song others can play.
 */
object PhoneId {
    private const val PREFIX = "phone."

    fun of(media: Long): String = PREFIX + media

    /** The number the phone's media store has the file [id] stands for by; null for any other song. */
    fun media(id: String): Long? = if (id.startsWith(PREFIX)) id.substring(PREFIX.length).toLongOrNull() else null
}

/** A file on this phone, and not one of YouTube's songs. */
val Track.onPhone: Boolean get() = PhoneId.media(id) != null
