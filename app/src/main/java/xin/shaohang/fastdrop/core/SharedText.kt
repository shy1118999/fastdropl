package xin.shaohang.fastdrop.core

/** Text shared from another app travels as a small file, so the protocol stays the same. */
object SharedText {
    private val LINK = Regex("""https?://\S+""")

    /** Browsers put the page title in the subject and the address in the text. */
    fun compose(subject: String?, text: String?): String? {
        val body = text?.trim().orEmpty()
        if (body.isEmpty()) return null
        val title = subject?.trim().orEmpty()
        return if (title.isEmpty() || title in body) body else "$title\n$body"
    }

    fun fileName(content: String) =
        if (LINK.matches(content.lines().last())) "分享的链接.txt" else "分享的文字.txt"
}
