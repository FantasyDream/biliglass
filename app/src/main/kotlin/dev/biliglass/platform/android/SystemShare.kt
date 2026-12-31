package dev.biliglass.platform.android

import android.content.Context
import android.content.Intent

/** Builds and launches the Android system share sheet for plain-text video links. */
object SystemShare {
    const val VIDEO_CHOOSER_TITLE = "分享视频"

    fun videoLink(aid: Long? = null, bvid: String? = null): String {
        val trimmedBvid = bvid?.trim()?.takeIf { it.isNotBlank() }
        if (trimmedBvid != null) return "https://www.bilibili.com/video/$trimmedBvid"
        val validAid = aid?.takeIf { it > 0L }
        if (validAid != null) return "https://www.bilibili.com/video/av$validAid"
        return ""
    }

    fun chooserIntent(
        text: String,
        chooserTitle: String = VIDEO_CHOOSER_TITLE,
    ): Intent {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        return Intent.createChooser(send, chooserTitle)
    }

    fun launch(
        context: Context,
        text: String,
        chooserTitle: String = VIDEO_CHOOSER_TITLE,
    ): Boolean {
        if (text.isBlank()) return false
        return runCatching {
            context.startActivity(chooserIntent(text, chooserTitle))
        }.isSuccess
    }
}
