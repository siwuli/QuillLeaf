package cn.siwu.reader

import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * One background writer for reader locations. A write already in progress is
 * never overlapped; updates that arrive meanwhile keep only the newest value.
 */
internal class ProgressQueue(
    name: String = "QuillLeaf-progress",
    private val onError: ((Throwable) -> Unit)? = null,
    private val write: (String) -> Unit,
) : AutoCloseable {
    private val lock = Object()
    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, name).apply { isDaemon = true }
    }
    private var pending: String? = null
    private var scheduled = false
    private var closed = false
    private var lastError: Throwable? = null

    fun submit(value: String) {
        synchronized(lock) {
            if (closed) return
            pending = value
            if (!scheduled) {
                scheduled = true
                executor.execute(::drain)
            }
        }
    }

    private fun drain() {
        while (true) {
            val next = synchronized(lock) {
                val value = pending
                if (value == null) {
                    scheduled = false
                    lock.notifyAll()
                    null
                } else {
                    pending = null
                    value
                }
            } ?: return
            try {
                write(next)
                synchronized(lock) { lastError = null }
            } catch (error: Throwable) {
                synchronized(lock) {
                    if (pending == null) pending = next
                    lastError = error
                    scheduled = false
                    lock.notifyAll()
                }
                runCatching { onError?.invoke(error) }
                return
            }
        }
    }

    /** Wait for the newest submitted value, bounded so exit cannot hang on storage. */
    fun flush(timeoutMs: Long = 2000L): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs.coerceAtLeast(1L))
        synchronized(lock) {
            var retried = false
            while (true) {
                if (pending == null && !scheduled) return lastError == null
                if (!scheduled && pending != null) {
                    if (retried || closed) return false
                    retried = true
                    scheduled = true
                    executor.execute(::drain)
                }
                val remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
                if (remaining <= 0L) return false
                lock.wait(remaining)
            }
        }
    }

    override fun close() {
        flush()
        synchronized(lock) { closed = true }
        executor.shutdown()
    }
}
