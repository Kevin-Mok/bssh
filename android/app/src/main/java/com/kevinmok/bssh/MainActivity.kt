package com.kevinmok.bssh

import android.app.Activity
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.kevinmok.bssh.daemon.DaemonClient
import com.kevinmok.bssh.daemon.DaemonException
import com.kevinmok.bssh.terminal.Screen
import com.kevinmok.bssh.terminal.TerminalController
import com.termux.terminal.TerminalSession
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient
import java.io.File
import java.io.IOException

/** GitHub dark canvas, the app's base colour. */
internal val BACKGROUND_COLOR: Int = 0xFF0D1117.toInt()

/** GitHub's primary text colour for the header. */
private val FOREGROUND_COLOR: Int = 0xFFF0F6FC.toInt()

/** GitHub's muted text colour for the status line. */
private val MUTED_COLOR: Int = 0xFF8B949E.toInt()

private const val LOG_TAG = "BSSH"

/** A paired device's token, exactly as `bssh pair` writes it. */
private val TOKEN_PATTERN: Regex = Regex("[0-9a-f]{64}")

/**
 * One live daemon session in a [TerminalView], with a header that reports the
 * session and a button that detaches. The daemon connection is opened off the
 * UI thread; the view is attached once the session exists.
 */
class MainActivity : Activity() {

    private lateinit var terminalView: TerminalView
    private lateinit var statusView: TextView

    private var client: DaemonClient? = null
    private var controller: TerminalController? = null

    /** Output arrived on the attach thread; repaint on the UI thread. */
    private val screen = object : Screen {
        override fun redraw(session: TerminalSession) {
            terminalView.post { terminalView.onScreenUpdated() }
        }
    }

    /** Keys go to the view's default handling; only its hooks are supplied. */
    private val terminalClient = object : TerminalViewClient {
        override fun onScale(scale: Float): Float = scale

        override fun onSingleTapUp(e: MotionEvent) = Unit

        override fun shouldBackButtonBeMappedToEscape(): Boolean = false

        override fun shouldEnforceCharBasedInput(): Boolean = true

        override fun shouldUseCtrlSpaceWorkaround(): Boolean = false

        override fun isTerminalViewSelected(): Boolean = true

        override fun copyModeChanged(copyMode: Boolean) = Unit

        override fun onKeyDown(keyCode: Int, e: KeyEvent, session: TerminalSession): Boolean = false

        override fun onKeyUp(keyCode: Int, e: KeyEvent): Boolean = false

        override fun onLongPress(event: MotionEvent): Boolean = false

        override fun readControlKey(): Boolean = false

        override fun readAltKey(): Boolean = false

        override fun readShiftKey(): Boolean = false

        override fun readFnKey(): Boolean = false

        override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession): Boolean = false

        override fun onEmulatorSet() = Unit

        override fun logError(tag: String, message: String) {
            Log.e(tag, message)
        }

        override fun logWarn(tag: String, message: String) {
            Log.w(tag, message)
        }

        override fun logInfo(tag: String, message: String) {
            Log.i(tag, message)
        }

        override fun logDebug(tag: String, message: String) {
            Log.d(tag, message)
        }

        override fun logVerbose(tag: String, message: String) {
            Log.v(tag, message)
        }

        override fun logStackTraceWithMessage(tag: String, message: String, e: Exception) {
            Log.e(tag, message, e)
        }

        override fun logStackTrace(tag: String, e: Exception) {
            Log.e(tag, "stack trace", e)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setBackgroundColor(BACKGROUND_COLOR)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        header.addView(TextView(this).apply {
            text = getString(R.string.app_name)
            setTextColor(FOREGROUND_COLOR)
            textSize = 16f
        })
        statusView = TextView(this).apply {
            text = "Connecting..."
            setTextColor(MUTED_COLOR)
            textSize = 13f
            maxLines = 1
        }
        header.addView(
            statusView,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        header.addView(Button(this).apply {
            text = "Disconnect"
            setOnClickListener { disconnect() }
        })

        terminalView = TerminalView(this, null).apply {
            setBackgroundColor(BACKGROUND_COLOR)
            setTextSize((12 * resources.displayMetrics.density).toInt())
            setTerminalViewClient(terminalClient)
            isFocusable = true
            isFocusableInTouchMode = true
        }

        root.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(
            terminalView,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        setContentView(root)

        val newClient = DaemonClient(BuildConfig.BSSH_HOST, BuildConfig.BSSH_PORT, deviceToken())
        client = newClient
        val newController = TerminalController(newClient, screen, onEnd = { error -> showDisconnected(error) })
        controller = newController

        Thread({
            try {
                val id = newController.connect()
                val pid = runCatching { newClient.list().firstOrNull { it.id == id }?.pid }.getOrNull()
                runOnUiThread {
                    val session = newController.session ?: return@runOnUiThread
                    terminalView.attachSession(session)
                    statusView.text = if (pid != null) "session $id pid=$pid" else "session $id"
                    terminalView.requestFocus()
                    getSystemService(InputMethodManager::class.java)
                        ?.showSoftInput(terminalView, InputMethodManager.SHOW_IMPLICIT)
                }
            } catch (t: Throwable) {
                showDisconnected(t)
            }
        }, "bssh-connect").start()
    }

    override fun onDestroy() {
        disconnect()
        super.onDestroy()
    }

    private fun disconnect() {
        controller?.disconnect()
        controller = null
        statusView.text = "Disconnected"
    }

    private fun showDisconnected(error: Throwable?) {
        if (error != null) Log.w(LOG_TAG, "session ended", error)
        val text = if (error is DaemonException && error.code == "unauthorized") {
            "Not paired"
        } else {
            "Disconnected"
        }
        runOnUiThread {
            if (!isDestroyed) statusView.text = text
        }
    }

    /** The device token from this app's private storage, or null when absent or malformed. */
    private fun deviceToken(): String? {
        val token = try {
            File(filesDir, "device.token").readText().trim()
        } catch (e: IOException) {
            return null
        }
        return if (TOKEN_PATTERN.matches(token)) token else null
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
