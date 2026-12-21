package dev.webview.speech

import android.os.Handler
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class WorkerTest {
    private val main = Handler(Looper.getMainLooper())
    private val voice = Choice("hi", "Hindi", "hi-IN", true, true)
    private val phrase = Request("a", "पशु", "hi-IN")
    private fun CountDownLatch.checkpoint() = assertTrue("missing checkpoint", await(8, TimeUnit.SECONDS))
    private fun ui(task: () -> Unit) {
        val done = CountDownLatch(1)
        var error: Throwable? = null
        main.post {
            try { task() } catch (t: Throwable) { error = t } finally { done.countDown() }
        }
        done.checkpoint()
        error?.let { throw it }
    }

    private inner class Fake(val block: String = "") : TtsProvider {
        val calls = CopyOnWriteArrayList<String>()
        val uiCalls = CopyOnWriteArrayList<String>()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val submitted = CountDownLatch(1)
        val closed = CountDownLatch(1)
        lateinit var emit: (String, Progress) -> Unit
        var failure: String? = null
        fun record(name: String) {
            calls.add(name)
            if (Looper.myLooper() == Looper.getMainLooper()) uiCalls.add(name)
            if (block == name) {
                entered.countDown()
                check(release.await(20, TimeUnit.SECONDS))
            }
        }
        fun engine(slots: Semaphore = Semaphore(1)) = AndroidEngine(main, slots) { init ->
            record("create")
            init(true) // A service can answer before its constructor returns.
            this
        }
        override fun discover(progress: (String, Progress) -> Unit): Pair<List<Choice>, Int> {
            emit = progress
            record("discover")
            return listOf(voice) to MAX_TEXT
        }
        override fun configure(request: Request, choice: Choice): String? {
            record("configure")
            return null
        }
        override fun speak(nativeId: String, request: Request): String? {
            record("speak:" + request.id)
            submitted.countDown()
            return failure
        }
        override fun stop() = record("stop")
        override fun shutdown() {
            record("shutdown")
            closed.countDown()
        }
    }

    @Test fun everyProviderOperationRunsOffMain() {
        val fake = Fake()
        val engine = fake.engine()
        val ready = CountDownLatch(1)
        ui { engine.open({ _, _ -> ready.countDown() }, { _, _ -> }) }
        ready.checkpoint()
        ui { engine.speak("1", phrase, voice) {} }
        fake.submitted.checkpoint()
        ui { engine.stop(); engine.close() }
        fake.closed.checkpoint()
        assertEquals(listOf("create","discover","configure","speak:a","stop","shutdown"), fake.calls)
        assertEquals("Provider calls on main", emptyList<String>(), fake.uiCalls)
    }

    private inner class Rig(vararg providers: Fake) : Timer, Output {
        val slots = Semaphore(providers.size)
        private val sequence = providers.iterator()
        val speech = Speech({ sequence.next().engine(slots) }, this, this, false)
        val timers = mutableMapOf<Long, () -> Unit>()
        val events = mutableListOf<String>()
        val terminal = CountDownLatch(1)
        val snapshots = mutableListOf<Int>()

        override fun schedule(ms: Long, action: () -> Unit): () -> Unit {
            timers[ms] = action
            return { timers.remove(ms) }
        }
        override fun voices(list: List<Choice>, limit: Int) {
            check(Looper.myLooper() == main.looper)
            snapshots += list.size
        }
        override fun event(id: String, type: String, error: String?) {
            check(Looper.myLooper() == main.looper)
            events += "$id:${error ?: type}"
            if (type != "start") terminal.countDown()
        }
        fun finish(fake: Fake, id: String) {
            fake.submitted.checkpoint()
            fake.emit(id, Progress.START)
            fake.emit(id, Progress.DONE)
            fake.emit(id, Progress.ERROR)
            ui { assertTrue(timers.isEmpty()) }
        }
        fun awaitCleanup(count: Int = 1) {
            assertTrue("worker permit leaked", slots.tryAcquire(count, 8, TimeUnit.SECONDS))
            slots.release(count)
        }
    }

    @Test fun doubleCloseDuringConstructionShutsDownOnce() {
        val fake = Fake("create")
        val rig = Rig(fake)
        try {
            ui { rig.speech.submit(phrase) }
            fake.entered.checkpoint()
            ui { rig.speech.close(); rig.speech.close() }
            ui { assertTrue(rig.timers.isEmpty()) } // main-looper sentinel before releasing provider
        } finally { fake.release.countDown() }
        rig.awaitCleanup()
        assertEquals(listOf("create", "shutdown"), fake.calls)
        ui { assertTrue(rig.events.isEmpty() && rig.snapshots.isEmpty()) }
    }

    @Test fun discoveryTimeoutAllowsRetryWhileOldProviderIsStillBlocked() {
        val old = Fake("discover")
        val fresh = Fake()
        val rig = Rig(old, fresh)
        try {
            ui { rig.speech.submit(phrase) }
            old.entered.checkpoint()
            ui { rig.timers.getValue(10_000)() }
            ui {
                assertEquals(listOf("a:synthesis-unavailable"), rig.events)
                rig.speech.submit(phrase.copy(id = "b"))
            }
            rig.finish(fresh, "1")
        } finally {
            old.release.countDown()
            ui { rig.speech.close() }
        }
        rig.awaitCleanup(2)
        ui {
            assertEquals(listOf(0, 1), rig.snapshots)
            assertEquals(listOf("a:synthesis-unavailable", "b:start", "b:end"), rig.events)
        }
        assertFalse(old.calls.any { it.startsWith("speak") })
    }

    @Test fun cancellationDuringVoiceSetupCoalescesStaleWork() {
        val fake = Fake("configure")
        val rig = Rig(fake)
        try {
            ui { rig.speech.submit(phrase) }
            fake.entered.checkpoint()
            ui {
                repeat(100) {
                    rig.speech.cancel()
                    rig.speech.submit(phrase.copy(id = "b"))
                }
            }
            ui { assertEquals(listOf("create", "discover", "configure"), fake.calls) }
            fake.release.countDown()
            rig.finish(fake, "101")
            assertEquals(listOf("b:start", "b:end"), rig.events)
            assertEquals(listOf("create", "discover", "configure", "stop", "configure", "speak:b"), fake.calls)
        } finally {
            fake.release.countDown()
            ui { rig.speech.close() }
        }
        rig.awaitCleanup()
    }

    @Test fun submissionTimeoutIgnoresLateProgressAndFailure() {
        val old = Fake("speak:a").apply { failure = "voice-unavailable" }
        val fresh = Fake()
        val rig = Rig(old, fresh)
        try {
            ui { rig.speech.submit(phrase) }
            old.entered.checkpoint()
            ui { rig.timers.getValue(15_000)() }
            ui {
                assertEquals(listOf("a:synthesis-failed"), rig.events)
                rig.speech.submit(phrase.copy(id = "b"))
            }
            fresh.submitted.checkpoint()
            old.emit("1", Progress.START)
            old.emit("1", Progress.DONE)
            old.emit("1", Progress.ERROR)
            old.release.countDown()
            old.closed.checkpoint()
            rig.finish(fresh, "2")
            assertEquals(listOf("a:synthesis-failed", "b:start", "b:end"), rig.events)
        } finally {
            old.release.countDown()
            ui { rig.speech.close() }
        }
        rig.awaitCleanup(2)
    }

    @Test fun twoClientsRemainIndependentDuringBlockedSubmissionAndStop() {
        val blocked = Fake("speak:a")
        val free = Fake()
        val first = Rig(blocked)
        val second = Rig(free)
        try {
            ui { first.speech.submit(phrase) }
            blocked.entered.checkpoint()
            ui { first.speech.cancel(); first.speech.close() }
            ui { second.speech.submit(phrase.copy(id = "b")) }
            second.finish(free, "1")
            assertEquals(listOf("b:start", "b:end"), second.events)
            assertFalse("stop" in free.calls)
        } finally {
            blocked.release.countDown()
            ui { second.speech.close() }
        }
        first.awaitCleanup()
        second.awaitCleanup()
        ui { assertTrue(first.events.isEmpty()) }
        assertEquals(listOf("stop", "shutdown"), blocked.calls.takeLast(2))
    }

    @Test fun stalledShutdownRetainsPermitAndFailsExcessBindingsWithoutNewThreads() {
        val fake = Fake("shutdown")
        val rig = Rig(fake)
        try {
            ui { rig.speech.submit(phrase) }
            fake.submitted.checkpoint()
            ui { rig.speech.close() }
            fake.entered.checkpoint()
            val extra = Fake()
            val refused = CountDownLatch(1)
            ui {
                val binding = extra.engine(rig.slots)
                binding.open({ choices, _ ->
                    if (choices == null) refused.countDown()
                    binding.close()
                }, { _, _ -> })
            }
            refused.checkpoint()
            assertTrue(extra.calls.isEmpty())
        } finally { fake.release.countDown() }
        rig.awaitCleanup()
        assertEquals(1, fake.calls.count { it == "shutdown" })
    }

    @Test fun closeWhileStopIsBlockedDoesNotWaitOrRepeatStop() {
        val fake = Fake("stop")
        val rig = Rig(fake)
        try {
            ui { rig.speech.submit(phrase) }
            fake.submitted.checkpoint()
            ui { rig.speech.cancel() }
            fake.entered.checkpoint()
            ui { rig.speech.close(); rig.speech.close() }
            ui { assertTrue(rig.timers.isEmpty() && rig.events.isEmpty()) }
        } finally { fake.release.countDown() }
        rig.awaitCleanup()
        assertEquals(listOf("stop", "shutdown"), fake.calls.takeLast(2))
        assertEquals(1, fake.calls.count { it == "stop" })
    }

    @Test fun asynchronousSubmissionErrorFinishesOnce() {
        val fake = Fake().apply { failure = "language-unavailable" }
        val rig = Rig(fake)
        ui { rig.speech.submit(phrase) }
        rig.terminal.checkpoint()
        fake.emit("1", Progress.DONE)
        ui {
            assertEquals(listOf("a:language-unavailable"), rig.events)
            assertTrue(rig.timers.isEmpty())
            rig.speech.close()
        }
        rig.awaitCleanup()
    }
}
