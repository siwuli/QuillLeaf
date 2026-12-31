package cn.siwu.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class ProgressQueueTest {
    private fun session(
        queue: ProgressQueue,
        listener: ((Throwable) -> Unit)? = null,
    ) = ProgressSession(queue, queue.beginSession(listener))

    @Test fun coalescesPendingWritesWithoutOverlappingTheInFlightOne() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val writes = Collections.synchronizedList(mutableListOf<String>())
        val queue = ProgressQueue("test-coalesce") { _, value ->
            writes += value
            if (value == "1") {
                started.countDown()
                assertTrue(release.await(2, TimeUnit.SECONDS))
            }
        }
        val current = session(queue)
        try {
            assertTrue(current.submit("1"))
            assertTrue(started.await(2, TimeUnit.SECONDS))
            assertTrue(current.submit("2"))
            assertTrue(current.submit("3"))
            release.countDown()
            assertTrue(current.flush(2000))
            assertEquals(listOf("1", "3"), writes)
        } finally {
            release.countDown()
            queue.close()
        }
    }

    @Test fun flushWaitsForLatestSubmittedValue() {
        val writes = Collections.synchronizedList(mutableListOf<String>())
        val queue = ProgressQueue("test-flush") { _, value ->
            Thread.sleep(80)
            writes += value
        }
        val current = session(queue)
        try {
            assertTrue(current.submit("latest"))
            assertTrue(current.flush(2000))
            assertEquals(listOf("latest"), writes)
        } finally {
            queue.close()
        }
    }

    @Test fun failedWriteRetainsLatestAndAFlushRetryCanPersistIt() {
        val failed = CountDownLatch(1)
        val writes = Collections.synchronizedList(mutableListOf<String>())
        val queue = ProgressQueue("test-retry") { _, value ->
            writes += value
            if (writes.size == 1) throw IOException("disk full")
        }
        val current = session(queue, listener = { failed.countDown() })
        try {
            assertTrue(current.submit("only"))
            assertTrue(failed.await(2, TimeUnit.SECONDS))
            assertTrue(current.flush(2000))
            assertEquals(listOf("only", "only"), writes)
        } finally {
            queue.close()
        }
    }

    @Test fun flushReportsPersistentFailureAndKeepsNewestValueForExplicitSubmit() {
        val failures = CountDownLatch(2)
        val fail = AtomicBoolean(true)
        val writes = Collections.synchronizedList(mutableListOf<String>())
        val queue = ProgressQueue("test-failure") { _, value ->
            writes += value
            if (fail.get()) throw IOException("disk full")
        }
        val current = session(queue) { failures.countDown() }
        try {
            assertTrue(current.submit("only"))
            assertTrue(current.flush(300).not())
            assertTrue(failures.await(2, TimeUnit.SECONDS))
            assertEquals(listOf("only", "only"), writes)
            fail.set(false)
            assertTrue(current.submit("newest"))
            assertTrue(current.flush(2000))
            assertEquals("newest", writes.last())
        } finally {
            queue.close()
        }
    }

    @Test fun closeAndFlushWaitsAndThenRejectsLateSubmits() {
        val writes = Collections.synchronizedList(mutableListOf<String>())
        val queue = ProgressQueue("test-close") { _, value ->
            Thread.sleep(80)
            writes += value
        }
        val current = session(queue)
        try {
            assertTrue(current.submit("exit"))
            assertTrue(current.closeAndFlush(2000))
            assertEquals(listOf("exit"), writes)
            assertTrue(current.isRetired)
            assertFalse(current.submit("after-exit"))
            assertTrue(current.flush(100))
            assertEquals(listOf("exit"), writes)
        } finally {
            queue.close()
        }
    }

    @Test fun quickExitReportsTimeoutWhileAnAcceptedWriteIsStillRunning() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val writes = Collections.synchronizedList(mutableListOf<String>())
        val queue = ProgressQueue("test-timeout") { _, value ->
            started.countDown()
            assertTrue(release.await(2, TimeUnit.SECONDS))
            writes += value
        }
        val current = session(queue)
        try {
            assertTrue(current.submit("exit"))
            assertTrue(started.await(2, TimeUnit.SECONDS))
            assertFalse(current.closeAndFlush(100))
            assertTrue(current.isRetired)
            assertFalse(current.submit("late"))
            release.countDown()
            // The accepted write was not dropped by the timeout.
            assertTrue(current.flush(2000))
            assertEquals(listOf("exit"), writes)
        } finally {
            release.countDown()
            queue.close()
        }
    }

    @Test fun staleSessionCannotOverwriteNewerSessionEvenAfterItsWriteWasInFlight() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val writes = Collections.synchronizedList(mutableListOf<String>())
        val queue = ProgressQueue("test-fence") { _, value ->
            if (value == "old-in-flight") {
                started.countDown()
                assertTrue(release.await(2, TimeUnit.SECONDS))
            }
            writes += value
        }
        val old = session(queue)
        try {
            assertTrue(old.submit("old-in-flight"))
            assertTrue(started.await(2, TimeUnit.SECONDS))
            val newer = session(queue)
            assertTrue(newer.submit("new"))
            assertFalse(old.submit("old-late"))
            release.countDown()
            assertTrue(newer.flush(2000))
            assertEquals(listOf("old-in-flight", "new"), writes)
            assertFalse(old.submit("old-late-again"))
            assertTrue(old.flush(2000))
            assertEquals("new", writes.last())
        } finally {
            release.countDown()
            queue.close()
        }
    }

    @Test fun supersededSessionDropsPendingOldValueButKeepsNewSessionValue() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val writes = Collections.synchronizedList(mutableListOf<String>())
        val queue = ProgressQueue("test-superseded") { _, value ->
            if (value == "old-1") {
                started.countDown()
                assertTrue(release.await(2, TimeUnit.SECONDS))
            }
            writes += value
        }
        val old = session(queue)
        try {
            assertTrue(old.submit("old-1"))
            assertTrue(started.await(2, TimeUnit.SECONDS))
            assertTrue(old.submit("old-2"))
            val newer = session(queue)
            assertTrue(newer.submit("new"))
            release.countDown()
            assertTrue(newer.flush(2000))
            assertEquals(listOf("old-1", "new"), writes)
            assertTrue(old.flush(100))
            assertFalse(old.submit("old-3"))
            assertEquals("new", writes.last())
        } finally {
            release.countDown()
            queue.close()
        }
    }
}
