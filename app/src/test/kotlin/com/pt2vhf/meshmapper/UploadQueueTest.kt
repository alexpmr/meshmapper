package com.pt2vhf.meshmapper

import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker.Result
import androidx.work.testing.TestWorkerBuilder
import com.pt2vhf.meshmapper.core.Sample
import com.pt2vhf.meshmapper.core.Signal
import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.util.concurrent.Executors

class TestApp : MapperApp() {
    override var uploadUrl = ""

    // The map's native library does not exist off-device.
    override fun startMap() = Unit
}

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, sdk = [35])
class UploadQueueTest {
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val bodies = mutableListOf<String>()
    private var reply = 200 to """{"ok":true}"""

    @Before
    fun setUp() {
        server.createContext("/") { exchange ->
            bodies += exchange.requestBody.readBytes().decodeToString()
            val body = reply.second.toByteArray()
            exchange.sendResponseHeaders(reply.first, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        app.uploadUrl = "http://127.0.0.1:${server.address.port}/"
    }

    @After
    fun tearDown() = server.stop(0)

    private fun add(count: Int, queue: Boolean = true) = repeat(count) {
        app.store.add(Sample(1_800_000_000_000, -15.79, -47.88, 8f, "LONG_FAST", Signal(-97, 5.25f, 22.75f, 0)), queue)
    }

    private fun upload(accepted: Boolean = true): Result {
        if (accepted) app.settings.accept()
        return TestWorkerBuilder.from(app, UploadWorker::class.java, Executors.newSingleThreadExecutor()).build().doWork()
    }

    @Test
    fun `everything queued goes out in batches of 200`() {
        add(201)
        assertEquals(Result.success(), upload())
        assertEquals(listOf(200, 1), bodies.map { it.split("\"t\":").size - 1 })
        assertEquals(Counts(total = 201, queued = 0), app.store.counts())
    }

    @Test
    fun `a site that is not there yet keeps the queue`() {
        add(3)
        reply = 404 to "Página não encontrada"
        assertEquals(Result.retry(), upload())
        assertEquals(Counts(total = 3, queued = 3), app.store.counts())
    }

    @Test
    fun `a batch the site refuses leaves the queue`() {
        add(3)
        reply = 400 to ""
        assertEquals(Result.success(), upload())
        assertEquals(Counts(total = 3, queued = 0), app.store.counts())
    }

    @Test
    fun `nothing is sent while sharing is off`() {
        add(3)
        app.settings.setShare(false)
        assertEquals(Result.success(), upload())
        assertTrue(bodies.isEmpty())
    }

    @Test
    fun `readings recorded with sharing off are never sent`() {
        add(2, queue = false)
        add(1)
        upload()
        assertEquals(1, bodies.single().split("\"t\":").size - 1)
        assertEquals(Counts(total = 3, queued = 0), app.store.counts())
    }

    @Test
    fun `nothing goes out before the notice is accepted`() {
        add(1)
        assertTrue(app.settings.share.value)
        assertEquals(Result.success(), upload(accepted = false))
        assertTrue(bodies.isEmpty())
        upload()
        assertEquals(1, bodies.size)
    }
}
