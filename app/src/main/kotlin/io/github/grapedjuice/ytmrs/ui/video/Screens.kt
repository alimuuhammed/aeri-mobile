package io.github.grapedjuice.ytmrs.ui.video

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Who shows the video right now. As one page makes way for another both do for a moment, in either
 * order, so each only speaks for itself: the picture is wanted while there is any.
 */
internal class Screens {
    private val shown = HashSet<Any>()
    private val _any = MutableStateFlow(false)

    /** Somebody shows it. */
    val any: StateFlow<Boolean> = _any.asStateFlow()

    fun show(who: Any) {
        shown += who
        _any.value = true
    }

    fun hide(who: Any) {
        shown -= who
        _any.value = shown.isNotEmpty()
    }
}
