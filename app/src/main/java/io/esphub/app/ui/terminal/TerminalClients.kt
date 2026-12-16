package io.esphub.app.ui.terminal

import android.content.ClipboardManager
import android.content.Context
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient

/** 工具栏里的 Ctrl/Alt/Shift 状态，供终端视图组装按键。 */
class KeyModifiers {
    @Volatile var ctrl = false
    @Volatile var alt = false
    @Volatile var shift = false
}

/**
 * 同时实现 Termux 的 TerminalViewClient 与 TerminalSessionClient：
 * 前者处理键盘/触控，后者把子进程输出转发给视图重绘。
 */
class EsphubTerminalClient(
    context: Context,
    private val modifiers: KeyModifiers,
    private val onSessionFinished: () -> Unit,
) : TerminalViewClient, TerminalSessionClient {

    private val appContext = context.applicationContext
    private var view: TerminalView? = null

    fun bind(view: TerminalView) { this.view = view }

    override fun onScale(scale: Float): Float = 1f

    override fun onSingleTapUp(e: MotionEvent?) {
        val v = view ?: return
        v.requestFocus()
        runCatching {
            val imm = appContext.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(v, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    override fun shouldBackButtonBeMappedToEscape(): Boolean = false
    override fun shouldEnforceCharBasedInput(): Boolean = false
    override fun shouldUseCtrlSpaceWorkaround(): Boolean = false
    override fun isTerminalViewSelected(): Boolean = true
    override fun copyModeChanged(copyMode: Boolean) = Unit

    override fun onKeyDown(keyCode: Int, e: KeyEvent?, session: TerminalSession?): Boolean = false
    override fun onKeyUp(keyCode: Int, e: KeyEvent?): Boolean = false
    override fun onLongPress(event: MotionEvent?): Boolean = false

    override fun readControlKey(): Boolean = modifiers.ctrl
    override fun readAltKey(): Boolean = modifiers.alt
    override fun readShiftKey(): Boolean = modifiers.shift
    override fun readFnKey(): Boolean = false
    override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession?): Boolean = false
    override fun onEmulatorSet() = Unit

    override fun onTextChanged(session: TerminalSession?) {
        view?.post { view?.onScreenUpdated() }
    }

    override fun onTitleChanged(session: TerminalSession?) = Unit

    override fun onSessionFinished(session: TerminalSession?) {
        view?.post { onSessionFinished() }
    }

    override fun onCopyTextToClipboard(session: TerminalSession?, text: String?) {
        val manager = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        manager.setPrimaryClip(android.content.ClipData.newPlainText("esphub-terminal", text.orEmpty()))
    }

    override fun onPasteTextFromClipboard(session: TerminalSession?) {
        val manager = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val text = manager.primaryClip?.getItemAt(0)?.text?.toString() ?: return
        val bytes = text.toByteArray()
        session?.write(bytes, 0, bytes.size)
    }

    override fun onBell(session: TerminalSession?) = Unit
    override fun onColorsChanged(session: TerminalSession?) = Unit
    override fun onTerminalCursorStateChange(state: Boolean) = Unit
    override fun getTerminalCursorStyle(): Int? = null

    override fun logError(tag: String?, message: String?) { Log.e(tag ?: "Terminal", message ?: "") }
    override fun logWarn(tag: String?, message: String?) { Log.w(tag ?: "Terminal", message ?: "") }
    override fun logInfo(tag: String?, message: String?) { Log.i(tag ?: "Terminal", message ?: "") }
    override fun logDebug(tag: String?, message: String?) { Log.d(tag ?: "Terminal", message ?: "") }
    override fun logVerbose(tag: String?, message: String?) { Log.v(tag ?: "Terminal", message ?: "") }
    override fun logStackTraceWithMessage(tag: String?, message: String?, e: java.lang.Exception?) {
        Log.e(tag ?: "Terminal", message, e)
    }
    override fun logStackTrace(tag: String?, e: java.lang.Exception?) {
        Log.e(tag ?: "Terminal", "Terminal error", e)
    }
}
