package com.kevinmok.bssh

import android.app.Activity
import android.os.Bundle
import android.widget.FrameLayout

/** GitHub dark canvas, the app's base colour until the terminal view lands. */
internal val BACKGROUND_COLOR: Int = 0xFF0D1117.toInt()

/** Placeholder screen: a black surface the terminal view will later fill. */
class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this).apply {
            setBackgroundColor(BACKGROUND_COLOR)
        }
        setContentView(root)
    }
}
