package cn.siwu.reader

import org.json.JSONObject

/** These slot numbers are part of the existing local and WebDAV settings format. */
enum class ReaderFace(val slot: Int, val label: String, val asset: String? = null) {
    ORIGINAL(0, "原书字体"),
    SONG(1, "内置宋体", "typefaces/NotoSerifCJKsc-Regular.otf"),
    HEI(2, "内置黑体", "typefaces/NotoSansCJKsc-Regular.otf"),
    MONO(3, "等宽（英文）");

    companion object {
        fun at(slot: Int) = entries.firstOrNull { it.slot == slot } ?: ORIGINAL
        fun isTextAsset(path: String) =
            path == "typefaces/QuillLeafTextSerif-Regular.otf" || path == "typefaces/QuillLeafTextSans-Regular.otf"
        fun forAsset(path: String) = entries.firstOrNull { it.asset == path }
    }
}

/** No URL/path from a backup, remote configuration or book crosses the WebView bridge. */
fun readerFontConfig(config: JSONObject, custom: FontMeta?): JSONObject {
    val next = JSONObject(config.toString())
    next.remove("fontUrl")
    next.remove("fontFormat")
    val id = config.str("fontId")
    val registered = custom?.takeIf {
        it.id == id && id.matches(Regex("[a-f0-9]{16}")) &&
            it.format in setOf("ttf", "otf") && it.file == "$id.${it.format}"
    }
    val path = registered?.let { "fonts/${it.file}" }
        ?: ReaderFace.at(config.optInt("font")).asset ?: return next
    return next.put("fontUrl", "https://reader.invalid/$path")
        .put("fontFormat", if (path.endsWith(".otf")) "opentype" else "truetype")
}