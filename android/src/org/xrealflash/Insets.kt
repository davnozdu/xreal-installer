package org.xrealflash

import android.view.View
import android.view.WindowInsets

/**
 * targetSdk 35 draws every window edge-to-edge, so a layout without a bar offset slides under the
 * status bar (the title collides with the notification row). Padding the root by the system-bar
 * insets keeps the content where the user expects it, on all three screens.
 */
fun View.applySystemBarInsets() {
    val baseTop = paddingTop
    val baseBottom = paddingBottom
    setOnApplyWindowInsetsListener { view, insets ->
        val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        view.setPadding(view.paddingLeft, baseTop + bars.top, view.paddingRight, baseBottom + bars.bottom)
        insets
    }
    requestApplyInsets()
}

/**
 * Same, but the bottom padding also follows the on-screen keyboard. With targetSdk 35 the
 * window is edge-to-edge, so `adjustResize` no longer shrinks it by itself: the keyboard
 * simply covers the input field unless the view pads itself by the IME inset.
 */
fun View.applySystemBarAndImeInsets() {
    val baseTop = paddingTop
    val baseBottom = paddingBottom
    setOnApplyWindowInsetsListener { view, insets ->
        val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        val ime = insets.getInsets(WindowInsets.Type.ime()).bottom
        view.setPadding(view.paddingLeft, baseTop + bars.top, view.paddingRight, baseBottom + maxOf(bars.bottom, ime))
        insets
    }
    requestApplyInsets()
}
