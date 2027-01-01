package cn.siwu.reader

import android.content.Context
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.webkit.WebView
import androidx.compose.runtime.*
import org.json.JSONObject
import java.util.UUID

/** Accept only the latest state from the currently attached publication. */
internal class ReaderInteraction(val session: String = UUID.randomUUID().toString()) {
    enum class Phase { Reading, Selecting, Selection, Annotation, Note }
    var phase by mutableStateOf(Phase.Reading)
        private set
    var anchor by mutableStateOf<JSONObject?>(null)
        private set
    var draft by mutableStateOf<JSONObject?>(null)
        private set
    private var epoch = -1
    private var seq = 0L
    val busy get() = phase != Phase.Reading
    fun accept(event: JSONObject): Boolean {
        val next = event.optInt("epoch",-1)
        val number = event.optLong("seq",0)
        if (event.str("session") != session || next < epoch || number <= seq) return false
        epoch = next
        seq = number
        if (phase == Phase.Note) return false
        phase = when(event.str("phase")) {
            "selecting" -> Phase.Selecting
            "selection" -> if (event.str("href").startsWith("epubcfi(") && event.str("text").isNotBlank())
                Phase.Selection else return false
            "annotation" -> if ((event.optJSONArray("ids")?.length() ?: 0) > 0) Phase.Annotation else return false
            "idle" -> Phase.Reading
            else -> return false
        }
        anchor = event.takeIf { phase == Phase.Selection || phase == Phase.Annotation }
        return true
    }
    fun note(mark: JSONObject) {
        draft = mark
        phase = Phase.Note
    }
    fun reset() {
        anchor = null
        draft = null
        phase = Phase.Reading
    }
}

internal fun markId(book: String, href: String, highlight: Boolean) =
    UUID.nameUUIDFromBytes("featherbook/$book/$highlight/$href".toByteArray()).toString()

internal fun identified(book: String, raw: JSONObject): JSONObject =
    JSONObject(raw.toString()).apply {
        if (str("id").isBlank()) put("id", markId(book,str("href"),optBoolean("highlight")))
    }

// Keep Chromium's native selection handles and lifecycle. Only replace the
// floating menu on this reader WebView, never the native note editor.
internal class ReadingWebView(context: Context): WebView(context) {
    var tracing = false
    var lastUp = 0L
    var lastDispatch = 0L
    val drawSamples = mutableListOf<TurnSample>()
    val callbackDrawSamples = mutableListOf<TurnSample>()
    internal var drawSerial = 0L
    internal val presentationRequests = LinkedHashMap<String, Long>()
    fun requestEarlyDraw(cfi: String, sample: TurnSample?) {
        if (!isAttachedToWindow || messenger == null || cfi.isEmpty()) return
        presentationRequests.remove(cfi)
        presentationRequests[cfi] = drawSerial
        while (presentationRequests.size > 4)
            presentationRequests.remove(presentationRequests.keys.first())
        if (sample != null && tracing && sample.draw == 0L && drawSamples.size < 12 && sample !in drawSamples)
            drawSamples.add(sample)
        invalidate()
    }
    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        if (tracing && event.actionMasked == android.view.MotionEvent.ACTION_UP) {
            lastUp = event.eventTime
            lastDispatch = android.os.SystemClock.uptimeMillis()
        }
        return super.dispatchTouchEvent(event)
    }
    override fun onDraw(canvas: android.graphics.Canvas) {
        super.onDraw(canvas)
        drawSerial++
        val now = android.os.SystemClock.uptimeMillis()
        if (drawSamples.isNotEmpty()) {
            val waiting = drawSamples.toList()
            drawSamples.clear()
            waiting.forEach { it.draw = now }
        }
        if (callbackDrawSamples.isNotEmpty()) {
            val waiting = callbackDrawSamples.toList()
            callbackDrawSamples.clear()
            waiting.forEach { it.callbackDraw = now }
        }
    }
    private var selectionMode: ActionMode? = null
    var messenger: Messenger? = null
    fun finishSelection() {
        val mode = selectionMode
        selectionMode = null
        mode?.finish()
    }
    override fun startActionMode(callback: ActionMode.Callback, type: Int): ActionMode? {
        if (type != ActionMode.TYPE_FLOATING) return super.startActionMode(callback,type)
        val proxy = object: ActionMode.Callback2() {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                if (!callback.onCreateActionMode(mode,menu)) return false
                menu.clear()
                selectionMode = mode
                return true
            }
            override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
                callback.onPrepareActionMode(mode,menu)
                menu.clear()
                return true
            }
            override fun onActionItemClicked(mode: ActionMode, item: MenuItem) =
                callback.onActionItemClicked(mode,item)
            override fun onDestroyActionMode(mode: ActionMode) {
                if (selectionMode === mode) selectionMode = null
                callback.onDestroyActionMode(mode)
            }
            override fun onGetContentRect(mode: ActionMode, view: android.view.View, rect: android.graphics.Rect) {
                if (callback is ActionMode.Callback2) callback.onGetContentRect(mode,view,rect)
                else super.onGetContentRect(mode,view,rect)
            }
        }
        return super.startActionMode(proxy,type)
    }
}
