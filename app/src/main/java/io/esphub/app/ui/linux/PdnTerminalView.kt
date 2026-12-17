package io.esphub.app.ui.linux

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalOutput
import com.termux.terminal.TerminalRenderer
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import id.or.oo.pr.engine.PdnTerminalSession
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import kotlin.math.ceil
import kotlin.math.max

/** Termux VT renderer connected to PDN's PTY instead of Termux's process session. */
class PdnTerminalView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs), TerminalSessionClient {
    private val fontSizePx = 15f * resources.displayMetrics.scaledDensity
    private val renderer = TerminalRenderer(fontSizePx.toInt(), Typeface.MONOSPACE)
    private val writer = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "esphub-terminal-input").apply { isDaemon = true }
    }
    private val output = object : TerminalOutput() {
        override fun write(data: ByteArray, offset: Int, count: Int) {
            val bytes = data.copyOfRange(offset, offset + count)
            writer.execute { writeFully(bytes) }
        }

        override fun titleChanged(oldTitle: String?, newTitle: String?) = onTitleChanged(newTitle)
        override fun onCopyTextToClipboard(text: String) = copy(text)
        override fun onPasteTextFromClipboard() = paste()
        override fun onBell() = performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
        override fun onColorsChanged() = postInvalidateOnAnimation()
    }
    private var emulator: TerminalEmulator? = null
    private var pdnSession: PdnTerminalSession? = null
    private val pendingOutput = ArrayDeque<ByteArray>()
    private var scrollOffset = 0
    private var lastTouchY = 0f
    private var touchStartY = 0f
    private var controlModifier = false
    private var altModifier = false
    var onTitleChanged: (String?) -> Unit = {}
    var onTerminalSizeChanged: (Int, Int) -> Unit = { _, _ -> }

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        setBackgroundColor(Color.rgb(15, 19, 25))
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO
    }

    fun attach(session: PdnTerminalSession) {
        if (pdnSession === session) return
        pdnSession = session
        requestFocus()
        showSoftInput()
        resizeToView()
    }

    fun feed(data: ByteArray) {
        val terminal = emulator
        if (terminal == null) {
            if (pendingOutput.sumOf { it.size } + data.size <= 256 * 1024) pendingOutput.addLast(data.copyOf())
            return
        }
        terminal.append(data, data.size)
        postInvalidateOnAnimation()
        scrollOffset = 0
    }

    fun detach() {
        pdnSession = null
        emulator = null
        writer.shutdown()
    }

    fun send(text: String) {
        val bytes = text.toByteArray(StandardCharsets.UTF_8)
        output.write(bytes, 0, bytes.size)
    }

    fun toggleControl() { controlModifier = !controlModifier }
    fun toggleAlt() { altModifier = !altModifier }

    fun sendEscape() = send("\u001b")
    fun sendTab() = send("\t")
    fun sendArrow(direction: String) {
        val suffix = when (direction) {
            "up" -> "A"
            "down" -> "B"
            "right" -> "C"
            else -> "D"
        }
        send("\u001b[$suffix")
    }

    fun pasteFromClipboard() = paste()

    private fun sendUserText(text: String) {
        val output = StringBuilder(text.length + 1)
        if (altModifier) output.append('\u001b')
        text.forEach { char ->
            val upper = char.uppercaseChar()
            output.append(if (controlModifier && upper in '@'..'_') (upper.code - 64).toChar() else char)
        }
        send(output.toString())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val terminal = emulator ?: return
        val topRow = if (terminal.isAlternateBufferActive) 0 else -scrollOffset
        renderer.render(terminal, canvas, topRow, -1, -1, -1, -1)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        resizeToView()
    }

    private fun resizeToView() {
        if (width <= 0 || height <= 0) return
        val columns = max(2, (width / renderer.fontWidth).toInt())
        val rows = max(2, (height / renderer.fontLineSpacing).toInt())
        val existing = emulator
        if (existing == null) {
            emulator = TerminalEmulator(
                output,
                columns,
                rows,
                ceil(renderer.fontWidth).toInt(),
                renderer.fontLineSpacing,
                TerminalEmulator.DEFAULT_TERMINAL_TRANSCRIPT_ROWS,
                this,
            )
        } else if (existing.columns != columns || existing.rows != rows) {
            existing.resize(columns, rows, ceil(renderer.fontWidth).toInt(), renderer.fontLineSpacing)
        }
        emulator?.let { terminal ->
            while (pendingOutput.isNotEmpty()) {
                val bytes = pendingOutput.removeFirst()
                terminal.append(bytes, bytes.size)
            }
        }
        runCatching { pdnSession?.resize(rows, columns) }
        onTerminalSizeChanged(rows, columns)
        invalidate()
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_NONE
        outAttrs.inputType = android.text.InputType.TYPE_CLASS_TEXT or
            android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
            android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        return object : BaseInputConnection(this, false) {
            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                text?.let { sendUserText(it.toString()) }
                return true
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                if (beforeLength > 0) send("\u007f")
                return true
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean = this@PdnTerminalView.onKeyDown(event.keyCode, event)
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val sequence = when (keyCode) {
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> "\r"
            KeyEvent.KEYCODE_DEL -> "\u007f"
            KeyEvent.KEYCODE_TAB -> "\t"
            KeyEvent.KEYCODE_ESCAPE -> "\u001b"
            KeyEvent.KEYCODE_DPAD_UP -> "\u001b[A"
            KeyEvent.KEYCODE_DPAD_DOWN -> "\u001b[B"
            KeyEvent.KEYCODE_DPAD_RIGHT -> "\u001b[C"
            KeyEvent.KEYCODE_DPAD_LEFT -> "\u001b[D"
            KeyEvent.KEYCODE_MOVE_HOME -> "\u001b[H"
            KeyEvent.KEYCODE_MOVE_END -> "\u001b[F"
            KeyEvent.KEYCODE_PAGE_UP -> "\u001b[5~"
            KeyEvent.KEYCODE_PAGE_DOWN -> "\u001b[6~"
            else -> null
        }
        if (sequence != null) {
            send(sequence)
            return true
        }
        val unicode = event.unicodeChar
        if (unicode != 0) {
            val code = if (event.isCtrlPressed && unicode in 0x40..0x7f) unicode and 0x1f else unicode
            sendUserText(String(Character.toChars(code)))
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { lastTouchY = event.y; touchStartY = event.y }
            MotionEvent.ACTION_MOVE -> {
                val terminal = emulator ?: return true
                val delta = (lastTouchY - event.y) / renderer.fontLineSpacing
                if (kotlin.math.abs(delta) >= 1f) {
                    val maxScroll = if (terminal.isAlternateBufferActive) 0 else terminal.screen.activeTranscriptRows
                    scrollOffset = (scrollOffset + delta.toInt()).coerceIn(0, maxScroll)
                    lastTouchY = event.y
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                if (kotlin.math.abs(touchStartY - event.y) < renderer.fontLineSpacing) scrollOffset = 0
                requestFocus()
                performClick()
                invalidate()
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        showSoftInput()
        return true
    }

    private fun showSoftInput() {
        post { (context.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
            .showSoftInput(this, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT) }
    }

    private fun writeFully(bytes: ByteArray) {
        var offset = 0
        while (offset < bytes.size) {
            val count = try { pdnSession?.write(bytes.copyOfRange(offset, bytes.size)) ?: return }
            catch (_: IOException) { return }
            if (count > 0) offset += count else try { Thread.sleep(5) } catch (_: InterruptedException) { return }
        }
    }

    private fun copy(text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("terminal", text))
    }

    private fun paste() {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() ?: return
        send(text)
    }

    override fun onTextChanged(changedSession: TerminalSession) = invalidate()
    override fun onTitleChanged(changedSession: TerminalSession) = Unit
    override fun onSessionFinished(finishedSession: TerminalSession) = Unit
    override fun onCopyTextToClipboard(session: TerminalSession, text: String) = copy(text)
    override fun onPasteTextFromClipboard(session: TerminalSession?) = paste()
    override fun onBell(session: TerminalSession) = performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
    override fun onColorsChanged(session: TerminalSession) = invalidate()
    override fun onTerminalCursorStateChange(state: Boolean) = invalidate()
    override fun setTerminalShellPid(session: TerminalSession, pid: Int) = Unit
    override fun getTerminalCursorStyle(): Int = TerminalEmulator.TERMINAL_CURSOR_STYLE_BLOCK
    override fun logError(tag: String, message: String) = Unit
    override fun logWarn(tag: String, message: String) = Unit
    override fun logInfo(tag: String, message: String) = Unit
    override fun logDebug(tag: String, message: String) = Unit
    override fun logVerbose(tag: String, message: String) = Unit
    override fun logStackTraceWithMessage(tag: String, message: String, e: Exception) = Unit
    override fun logStackTrace(tag: String, e: Exception) = Unit
    override fun hasLogLevelDebug(): Boolean = false
    override fun hasLogLevelVerbose(): Boolean = false
}
