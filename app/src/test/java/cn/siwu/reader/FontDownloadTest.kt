package cn.siwu.reader

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class FontDownloadTest {
    @Test fun cancelStopsAnInFlightDownloadAndLeavesNoClaimedCompletion() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/font.ttf") { exchange ->
            try {
                exchange.sendResponseHeaders(200, 4_000_000)
                exchange.responseBody.use { out ->
                    repeat(400) {
                        out.write(ByteArray(10_000) { 1 })
                        out.flush()
                        Thread.sleep(10)
                    }
                }
            } catch (_: Exception) {
            } finally {
                exchange.close()
            }
        }
        server.start()
        val dest = File.createTempFile("siwu-font-cancel-", ".part")
        dest.delete()
        val started = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>()
        val downloader = FontDownloader()
        val worker = Thread {
            try {
                downloader.download("http://127.0.0.1:${server.address.port}/font.ttf", dest) { done, _ ->
                    if (done > 0) started.countDown()
                }
            } catch (t: Throwable) {
                failure.set(t)
            } finally {
                finished.countDown()
            }
        }
        try {
            worker.start()
            assertTrue("download never started", started.await(5, TimeUnit.SECONDS))
            downloader.cancel()
            assertTrue("cancelled download did not stop", finished.await(5, TimeUnit.SECONDS))
            assertTrue("cancelled download unexpectedly succeeded", failure.get() != null)
            if (dest.exists()) assertTrue(dest.length() < 4_000_000)
        } finally {
            downloader.cancel()
            dest.delete()
            server.stop(0)
            (server.executor as java.util.concurrent.ExecutorService).shutdownNow()
        }
    }
}
