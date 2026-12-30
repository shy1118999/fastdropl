package xin.shaohang.fastdrop.core

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream

/**
 * Text typed here or shared from another app travels like a small file, so the
 * protocol stays the same; its own MIME type tells it apart from a real .txt file.
 */
object SharedText {
    const val MIME = "text/x-fastdrop"

    /** Longer text is sent as an ordinary file: history keeps whole messages in one JSON file. */
    const val MAX_BYTES = 64 * 1024

    private val LINK = Regex("""https?://\S+""")

    fun fits(content: String) = content.toByteArray().size <= MAX_BYTES

    /** Browsers put the page title in the subject and the address in the text. */
    fun compose(subject: String?, text: String?): String? {
        val body = text?.trim().orEmpty()
        if (body.isEmpty()) return null
        val title = subject?.trim().orEmpty()
        return if (title.isEmpty() || title in body) body else "$title\n$body"
    }

    fun fileName(content: String) =
        if (LINK.matches(content.lines().last())) "分享的链接.txt" else "分享的文字.txt"

    /** Receives a message into memory instead of the download folder. */
    fun incoming(onText: (String) -> Unit): IncomingFile = object : IncomingFile {
        private val buffer = ByteArrayOutputStream()

        override val stream = object : OutputStream() {
            override fun write(b: Int) = write(byteArrayOf(b.toByte()))

            override fun write(b: ByteArray, off: Int, len: Int) {
                // The sender declares the type, so the size limit is checked here too.
                if (buffer.size() + len > MAX_BYTES) throw IOException("文字太长")
                buffer.write(b, off, len)
            }
        }

        override fun commit(bytes: Long) = onText(buffer.toString("UTF-8"))

        override fun discard() = buffer.reset()
    }
}
