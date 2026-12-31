package cn.siwu.reader

import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * One persistent writer per book. Sessions are fenced by a monotonic epoch and
 * writes stay FIFO, so an older session can finish an in-flight write but can
 * never overwrite a newer session. The queue itself outlives reader sessions.
 */
internal class ProgressQueue(
    name: String = "QuillLeaf-progress",
    private val onError: ((Long, Throwable) -> Unit)? = null,
    private val write: (Long, String) -> Unit,
) : AutoCloseable {
    private data class Pending(val epoch: Long, val value: String)

    private val lock = Object()
    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, name).apply { isDaemon = true }
    }
    private var epoch = 0L
    private var pending: Pending? = null
    private var scheduled = false
    private var closed = false
    private var lastError: Throwable? = null
    private var errorListener: ((Throwable) -> Unit)? = null
    private var errorEpoch = 0L

    /** Start the next reader session for this book and return its fence epoch. */
    fun beginSession(listener: ((Throwable) -> Unit)? = null): Long = synchronized(lock) {
        epoch++
        val current = epoch
        // A newer session supersedes undelivered work from any older session.
        pending = null
        lastError = null
        errorListener = listener
        errorEpoch = current
        lock.notifyAll()
        current
    }

    fun submit(epoch: Long, value: String): Boolean = synchronized(lock) {
        if (closed || epoch != this.epoch) return false
        pending = Pending(epoch, value)
        if (!scheduled) {
            scheduled = true
            executor.execute(::drain)
        }
        true
    }

    private fun drain() {
        while (true) {
            val next = synchronized(lock) {
                val value = pending
                if (value == null || value.epoch != epoch) {
                    pending = null
                    scheduled = false
                    lock.notifyAll()
                    null
                } else {
                    pending = null
                    value
                }
            } ?: return
            var failure: Throwable? = null
            var retryNewer = false
            try {
                write(next.epoch, next.value)
                synchronized(lock) {
                    if (next.epoch == epoch) lastError = null
                }
            } catch (error: Throwable) {
                failure = error
                synchronized(lock) {
                    if (next.epoch == epoch) {
                        // Keep the failed value only when it is still the newest
                        // accepted one. A newer submit must never be replaced by it.
                        if (pending == null) {
                            pending = next
                            lastError = error
                        } else retryNewer = true
                    } else retryNewer = pending != null
                }
            }
            if (failure != null) {
                val listener = synchronized(lock) {
                    if (errorEpoch == epoch && next.epoch == epoch) errorListener else null
                }
                runCatching { onError?.invoke(next.epoch, failure) }
                runCatching { listener?.invoke(failure) }
                if (!retryNewer) {
                    synchronized(lock) {
                        scheduled = false
                        lock.notifyAll()
                    }
                    return
                }
                // A newer value arrived while this write failed; continue with
                // its submit attempt rather than retrying the failed old value.
            }
        }
    }

    /**
     * Wait for the queue to become idle. A failed current value is retried once
     * explicitly; a superseded session returns immediately because the newer
     * session owns the queue from that point on.
     */
    fun flush(epoch: Long, timeoutMs: Long = 2000L): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs.coerceAtLeast(1L))
        synchronized(lock) {
            if (epoch < this.epoch) return true
            if (epoch > this.epoch) return false
            if (closed) return pending == null && !scheduled && lastError == null
            var retried = false
            while (true) {
                // A newer reader session may begin while this flush is waiting.
                if (epoch < this.epoch) return true
                if (pending == null && !scheduled) return lastError == null
                if (!scheduled && pending != null) {
                    if (retried || pending?.epoch != epoch) return false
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

    /** Only the owning session may clear its error callback. */
    fun clearErrorListener(epoch: Long) = synchronized(lock) {
        if (errorEpoch == epoch) {
            errorListener = null
            errorEpoch = 0
        }
    }

    override fun close() {
        val current = synchronized(lock) { epoch }
        if (current > 0) flush(current)
        synchronized(lock) { closed = true; lock.notifyAll() }
        executor.shutdown()
    }
}

/**
 * One reader visit. submit() is accepted until closeAndFlush() retires the
 * session; after that it is rejected without a window where it could race in.
 */
internal class ProgressSession(
    private val queue: ProgressQueue,
    val epoch: Long,
) {
    private val state = Any()
    private var retired = false

    fun submit(raw: String): Boolean = synchronized(state) {
        if (retired) return false
        queue.submit(epoch, raw)
    }

    fun flush(timeoutMs: Long = 2000L): Boolean = queue.flush(epoch, timeoutMs)

    fun closeAndFlush(timeoutMs: Long = 2000L): Boolean {
        synchronized(state) { retired = true }
        return try {
            queue.flush(epoch, timeoutMs)
        } finally {
            queue.clearErrorListener(epoch)
        }
    }

    val isRetired: Boolean get() = synchronized(state) { retired }
}
