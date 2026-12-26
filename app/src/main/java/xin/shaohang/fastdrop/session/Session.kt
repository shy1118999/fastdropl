package xin.shaohang.fastdrop.session

import kotlinx.coroutines.flow.Flow
import xin.shaohang.fastdrop.core.PeerCancelledException
import xin.shaohang.fastdrop.core.ProtocolException
import xin.shaohang.fastdrop.core.RejectedException
import xin.shaohang.fastdrop.core.StorageException
import xin.shaohang.fastdrop.core.UnreadableFileException
import java.io.Closeable

/** One send or receive attempt. [close] cancels it and releases every radio it took. */
sealed interface Session : Closeable {
    /** Notification text while work must survive in the background, otherwise null. */
    val status: Flow<String?>

    /** Files are on the wire; replacing this session would lose them. */
    val transferring: Boolean

    fun start()
}

/** A failure whose message is already fit to show. */
class SessionException(message: String) : Exception(message)

fun describeFailure(e: Exception, vpnActive: Boolean): String {
    val reason = when (e) {
        is SessionException, is ProtocolException, is RejectedException, is PeerCancelledException,
        is UnreadableFileException, is StorageException,
        -> e.message
        else -> null
    } ?: "连接中断。请让两台手机靠近一些，并确认对方没有取消"
    return if (vpnActive) "$reason\n\n检测到 VPN 正在运行，请暂时关闭后重试。" else reason
}
