package cn.siwu.reader

import android.os.SystemClock
import android.webkit.WebView

/** Per-Activity, opt-in, main-thread only. Fixed numeric fields, no text from books or keys. */
internal class TurnTimings {
    private val rows = ArrayDeque<TurnSample>()
    private val inputs = ArrayDeque<KeyTrace>()
    private var next = 0
    fun clear() {
        rows.clear()
        inputs.clear()
    }
    fun key(input: Long, dispatch: Long, request: Long) =
        add(TurnSample(++next, input, dispatch, request))
    fun touch(id: Int, input: Long, dispatch: Long) =
        add(TurnSample(id, input, dispatch, 0))
    fun input(event: KeyTrace) {
        if (inputs.size >= 12) inputs.removeFirst()
        inputs.addLast(event)
    }
    private fun add(s: TurnSample): TurnSample {
        if (rows.size >= 12) rows.removeFirst()
        rows.addLast(s)
        return s
    }
    fun find(id: Int) = rows.lastOrNull { it.id == id }
    fun report() = buildString {
        appendLine("QL rc5 ms · K按键 T触摸 S静态 N标准")
        appendLine("相对输入 D分发 R请求 J脚本回执 E结束 V可绘制 P首次绘制 X回执后绘制")
        appendLine("分段 Q排队 A定位 N导航 G取范围 W等帧 F全刷调用")
        appendLine("缓存 C1命中 C0未命中 B预备 I编码 M提交 Y代 X回执后绘制")
        rows.forEach { appendLine(it.line()) }
        if (inputs.isNotEmpty()) {
            appendLine("输入 K按下/抬起 r重复 C回调 H处理 E返回 h消费 a接受 o转系统")
            inputs.forEach { appendLine(it.line()) }
        }
    }
}

/** Nullable-free numeric timestamps only; key values and text never enter this type. */
internal data class KeyTrace(
    val down: Boolean,
    val repeat: Int,
    val input: Long,
    val callback: Long,
    val handle: Long,
    val finished: Long,
    val handled: Boolean,
    val accepted: Boolean,
    val original: Boolean,
) {
    fun line(): String {
        if (input <= 0) return "-"
        fun delta(t: Long) = if (t >= input) (t - input).toString() else "-"
        val action = if (down) "KD" else "KU"
        return "I $action r${repeat.coerceIn(0, 9)} C${delta(callback)} H${delta(handle)} E${delta(finished)} " +
            "h${if (handled) 1 else 0} a${if (accepted) 1 else 0} o${if (original) 1 else 0}"
    }
}

internal class TurnSample(val id: Int, val input: Long, val dispatch: Long, val request: Long) {
    var js = 0L
    var finish = 0L
    var visual = 0L
    var draw = 0L
    var callbackDraw = 0L
    var static = false
    var changed = false
    var queue = -1
    var recovery = -1
    var nav = -1
    var range = -1
    var waitFrame = -1
    var cacheHit = -1
    var prepareMs = -1
    var generation = -1
    var cfiMs = -1
    var cfiPrepared = false
    var commitMs = -1
    var refresh = "-"
    private fun delta(t: Long) = if (input > 0 && t >= input) (t - input).toString() else "-"
    private fun number(value: Int) = if (value >= 0) value.toString() else "-"
    fun line(): String {
        val kind = if (id > 0) "K" else "T"
        val path = if (static) "S" else "N"
        val result = if (changed) "+" else "?"
        return "$kind$path$result D${delta(dispatch)} R${delta(request)} J${delta(js)} E${delta(finish)} " +
            "V${delta(visual)} P${delta(draw)} Q$queue A$recovery N$nav G$range W$waitFrame F$refresh " +
            "C${if (cacheHit < 0) "-" else cacheHit} B${number(prepareMs)} I${number(cfiMs)} " +
            "M${number(commitMs)} Y${number(generation)} X${delta(callbackDraw)}"
    }
}

/**
 * A static page is drawn as soon as the turn commits its committed CFI. The visual
 * callback confirms content readiness and may only request a correcting draw when
 * a software draw happened before that confirmation. Diagnose those separately.
 * Neither callback nor onDraw proves that an e-ink panel has finished updating.
 */
internal fun ReadingWebView.presentPage(
    staticPage: Boolean,
    cfi: String,
    sample: TurnSample?,
    ready: () -> Unit,
) {
    if (!isAttachedToWindow || messenger == null) return
    val traced = sample != null && tracing
    if (staticPage) {
        if (!presentationRequests.containsKey(cfi)) requestEarlyDraw(cfi, sample)
        if (traced && sample.draw == 0L && drawSamples.size < 12 && sample !in drawSamples)
            drawSamples.add(sample)
    }
    if (!staticPage && sample == null) {
        ready()
        return
    }
    val requestSerial = presentationRequests[cfi]
    postVisualStateCallback(sample?.id?.toLong() ?: 0L, object : WebView.VisualStateCallback() {
        override fun onComplete(requestId: Long) {
            if (!isAttachedToWindow || messenger == null) return
            val now = SystemClock.uptimeMillis()
            if (traced) sample.visual = now
            if (staticPage) {
                // A draw before the callback may predate ready content. Confirm one
                // post-callback software draw, and expose that separately as X.
                if (requestSerial != null && drawSerial != requestSerial) {
                    if (traced && callbackDrawSamples.size < 12 && sample !in callbackDrawSamples)
                        callbackDrawSamples.add(sample)
                    invalidate()
                }
                if (requestSerial != null) presentationRequests.remove(cfi, requestSerial)
            } else if (traced && drawSamples.size < 12 && sample !in drawSamples) {
                // Keep the standard scroll path's natural after-callback draw timing.
                drawSamples.add(sample)
            }
            ready()
        }
    })
}
