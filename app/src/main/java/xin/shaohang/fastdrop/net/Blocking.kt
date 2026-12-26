package xin.shaohang.fastdrop.net

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Runs blocking socket work so that coroutine cancellation can stop it.
 * [block] first gets a moment to notice the cancellation and tell the peer;
 * after that [resource] is closed, which unblocks any pending I/O.
 */
suspend fun <T> blockingIo(resource: Closeable, block: (cancelled: () -> Boolean) -> T): T =
    supervisorScope {
        val cancelled = AtomicBoolean(false)
        val task = async(Dispatchers.IO) { block { cancelled.get() } }
        try {
            task.await()
        } catch (e: CancellationException) {
            cancelled.set(true)
            withContext(NonCancellable) { withTimeoutOrNull(500) { task.join() } }
            runCatching { resource.close() }
            throw e
        }
    }
