package cn.siwu.reader

import android.os.SystemClock
import android.webkit.WebView

/** Per-Activity, opt-in, main-thread only. Fixed numeric fields, no text from books or keys. */
internal class TurnTimings {
    private val rows = ArrayDeque<TurnSample>()
    private var next = 0
    fun clear() = rows.clear()
    fun key(input: Long, dispatch: Long, request: Long) =
        add(TurnSample(++next, input, dispatch, request))
    fun touch(id: Int, input: Long, dispatch: Long) =
        add(TurnSample(id, input, dispatch, 0))
    private fun add(s: TurnSample): TurnSample {
        if (rows.size >= 12) rows.removeFirst()
        rows.addLast(s)
        return s
    }
    fun find(id: Int) = rows.lastOrNull { it.id == id }
    fun report() = buildString {
        appendLine("QL rc4 ms · K按键 T触摸 S静态 N标准")
        appendLine("相对输入 D分发 R请求 J脚本回执 E结束 V可绘制 P绘制")
        appendLine("分段 Q排队 A定位 N导航 G取范围 W等帧 F全刷调用")
        rows.forEach { appendLine(it.line()) }
    }
}

internal class TurnSample(val id: Int, val input: Long, val dispatch: Long, val request: Long) {
    var js = 0L
    var finish = 0L
    var visual = 0L
    var draw = 0L
    var static = false
    var changed = false
    var queue = -1
    var recovery = -1
    var nav = -1
    var range = -1
    var waitFrame = -1
    var refresh = "-"
    private fun delta(t: Long) = if (input > 0 && t >= input) (t - input).toString() else "-"
    fun line(): String {
        val kind = if (id > 0) "K" else "T"
        val path = if (static) "S" else "N"
        val result = if (changed) "+" else "?"
        return "$kind$path$result D${delta(dispatch)} R${delta(request)} J${delta(js)} E${delta(finish)} " +
            "V${delta(visual)} P${delta(draw)} Q$queue A$recovery N$nav G$range W$waitFrame F$refresh"
    }
}

internal fun ReadingWebView.observeTurn(sample: TurnSample) {
    if (!isAttachedToWindow || !tracing) return
    postVisualStateCallback(sample.id.toLong(), object : WebView.VisualStateCallback() {
        override fun onComplete(requestId: Long) {
            if (tracing && isAttachedToWindow) {
                sample.visual = SystemClock.uptimeMillis()
                if (drawSamples.size < 12) drawSamples.add(sample)
            }
        }
    })
}
