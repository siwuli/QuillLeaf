package cn.siwu.reader

import org.json.JSONObject
import kotlin.math.max
import kotlin.math.roundToInt

/** Pixel measurements use the device density, never the user-scaled UI density. */
internal data class ReaderLayout(
    val edge: Int, val before: Int, val after: Int, val bar: Int, val outside: Int
) {
    fun safe(system: Int, corner: Int) = max(system, corner) + outside
    fun available(height: Int, top: Int, bottom: Int, header: Boolean, footer: Boolean): Int =
        height - top - bottom - before - after - bar * (header.compareTo(false) + footer.compareTo(false))

    companion object {
        fun from(config: JSONObject, density: Float, linePx: Int): ReaderLayout {
            fun px(value: Int) = (value * density).roundToInt()
            return ReaderLayout(px(config.getInt("edge")), px(config.getInt("topMargin")),
                px(config.getInt("bottomMargin")), max(px(16), linePx + px(2)), px(7))
        }
    }
}
