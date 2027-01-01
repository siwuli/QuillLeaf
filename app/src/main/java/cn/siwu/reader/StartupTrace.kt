package cn.siwu.reader

import android.util.Log
import android.webkit.WebView

/** Fixed labels only. Never log publication, URL, config, position or user data. */
internal fun startupMark(label: String) {
    if (BuildConfig.DEBUG) Log.i("QLStart", label)
}

internal fun WebView.markReadableFrame() {
    if (BuildConfig.DEBUG) postVisualStateCallback(1, object : WebView.VisualStateCallback() {
        override fun onComplete(requestId: Long) {
            if (isAttachedToWindow) startupMark("visual")
        }
    })
}
