package com.hassasin.music

import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class StoreTest {
    private lateinit var dir: File
    @Before fun folder() { dir = Files.createTempDirectory("store").toFile(); Store.at(dir) }

    /** Many changes at once (turning a knob): the file is always whole and holds the last one. */
    @Test fun manySavesAtOnce() {
        val x = Executors.newFixedThreadPool(8); val now = java.util.concurrent.atomic.AtomicInteger()
        repeat(150) { val c = CountDownLatch(6); repeat(6) { x.execute { val n = now.incrementAndGet(); Store.saveLatest("s.json") { List(1 + n % 400) { now.get() } }; c.countDown() } }; c.await()
            val got = Store.load("s.json", emptyList<Int>()); assertTrue(got.isNotEmpty()); assertEquals(now.get(), got.first()) }
        x.shutdown()
    }
    @Test fun aBrokenFileFallsBackToTheOneBefore() {
        Store.save("a.json", AppSettings(theme = "wheel", crossfadeSec = 4)); Store.save("a.json", AppSettings(theme = "wheel", crossfadeSec = 6)); File(dir, "a.json").writeText("{\"theme\":\"whe")
        assertEquals("wheel", Store.load("a.json", AppSettings()).theme); assertEquals(4, Store.load("a.json", AppSettings()).crossfadeSec)
        File(dir, "a.json").delete(); assertEquals("wheel", Store.load("a.json", AppSettings()).theme)
    }
}
