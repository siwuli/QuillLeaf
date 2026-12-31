package cn.siwu.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ProgressQueueTest {
    @Test fun coalescesPendingWritesWithoutOverlappingTheInFlightOne() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val writes = Collections.synchronizedList(mutableListOf<String>())
        val queue = ProgressQueue("test-coalesce") { value ->
            writes += value
            if (value == "1") {
                started.countDown()
                assertTrue(release.await(2, TimeUnit.SECONDS))
            }
        }
        try {
            queue.submit("1")
            assertTrue(started.await(2, TimeUnit.SECONDS))
            queue.submit("2")
            queue.submit("3")
            release.countDown()
            assertTrue(queue.flush(2000))
            assertEquals(listOf("1", "3"), writes)
        } finally {
            release.countDown()
            queue.close()
        }
    }

    @Test fun flushWaitsForLatestSubmittedValue() {
        val writes = Collections.synchronizedList(mutableListOf<String>())
        val queue = ProgressQueue("test-flush") { value ->
            Thread.sleep(80)
            writes += value
        }
        try {
            queue.submit("latest")
            assertTrue(queue.flush(2000))
            assertEquals(listOf("latest"), writes)
        } finally {
            queue.close()
        }
    }

    @Test fun failedWriteKeepsLatestAndAFlushRetryCanPersistIt() {
        val failed = CountDownLatch(1)
        val writes = Collections.synchronizedList(mutableListOf<String>())
        val queue = ProgressQueue("test-retry", onError = { failed.countDown() }) { value ->
            writes += value
            if (writes.size == 1) throw IOException("disk full")
        }
        try {
            queue.submit("only")
            assertTrue(failed.await(2, TimeUnit.SECONDS))
            assertTrue(queue.flush(2000))
            assertEquals(listOf("only", "only"), writes)
        } finally {
            queue.close()
        }
    }

    @Test fun closeFlushesBeforeShuttingDown() {
        val writes = Collections.synchronizedList(mutableListOf<String>())
        val queue = ProgressQueue("test-close") { value ->
            Thread.sleep(80)
            writes += value
        }
        queue.submit("exit")
        queue.close()
        assertEquals(listOf("exit"), writes)
    }
}
