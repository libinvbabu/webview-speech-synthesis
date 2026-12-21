package dev.webview.speech

import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.CopyOnWriteArrayList

/** Opt in only on a foreground device prepared with offline English speech data. */
@RunWith(AndroidJUnit4::class)
class RealSpeechTest {
    @Test fun stoppingOneClientDoesNotCancelTheOther() {
        val ready = CountDownLatch(2)
        val failures = CopyOnWriteArrayList<String>()
        val firstStarted = CountDownLatch(1)
        val secondAccepted = CountDownLatch(1)
        val secondEnded = CountDownLatch(1)
        val voices = arrayOfNulls<Choice>(2)
        val events = List(2) { CopyOnWriteArrayList<Progress>() }
        val engines = mutableListOf<AndroidEngine>()
        val phrase = Request("1", "Testing the second voice.", "en-US")
        ActivityScenario.launch(TestHost::class.java).use { host ->
            host.onActivity { activity ->
                repeat(2) { index ->
                    val engine = AndroidEngine(activity.applicationContext, Handler(Looper.getMainLooper()))
                    engines.add(engine)
                    engine.open({ list, _ ->
                        voices[index] = list.orEmpty().filter { it.installed && it.local }.resolve(phrase)
                        ready.countDown()
                    }, { _, progress ->
                        events[index].add(progress)
                        if (index == 0 && progress == Progress.START) firstStarted.countDown()
                        if (index == 1 && progress == Progress.DONE) secondEnded.countDown()
                    })
                }
            }
            try {
                assertTrue(ready.await(15, TimeUnit.SECONDS))
                host.onActivity {
                    val long = phrase.copy(text = "Testing cancellation. ".repeat(10))
                    engines[0].speak("1", long, requireNotNull(voices[0])) { error ->
                        if (error != null) { failures += error; firstStarted.countDown() }
                    }
                }
                assertTrue(firstStarted.await(15, TimeUnit.SECONDS))
                assertTrue(failures.toString(), failures.isEmpty())
                host.onActivity {
                    engines[1].speak("1", phrase, requireNotNull(voices[1])) { error ->
                        if (error != null) failures += error
                        // Exercise isolation only after the second request reached the service.
                        engines[0].stop()
                        secondAccepted.countDown()
                    }
                }
                assertTrue(secondAccepted.await(15, TimeUnit.SECONDS))
                assertTrue(failures.toString(), failures.isEmpty())
                assertTrue(secondEnded.await(30, TimeUnit.SECONDS))
                assertTrue(failures.toString(), failures.isEmpty())
                assertFalse(Progress.DONE in events[0])
                assertEquals(listOf(Progress.START, Progress.DONE), events[1])
            } finally {
                host.onActivity { engines.forEach { it.stop(); it.close() } }
            }
        }
    }

    @Test fun offlineEngineProgress() {
        val done = CountDownLatch(1)
        val trace = mutableListOf<Progress>()
        var failure: String? = null
        lateinit var engine: AndroidEngine
        ActivityScenario.launch(TestHost::class.java).use { host ->
            host.onActivity { activity ->
                engine = AndroidEngine(activity.applicationContext, Handler(Looper.getMainLooper()))
                engine.open({ voices, max ->
                    val local = voices.orEmpty().filter { it.installed && it.local }
                    val langs = local.groupingBy { it.lang }.eachCount().toSortedMap()
                    Log.i("SpeechSmoke", "Installed local languages $langs, limit $max")
                    val request = Request("1", "The morning train crosses the river at sunrise.", "en-US")
                    val voice = local.resolve(request)
                    if (voice == null) {
                        failure = "Missing offline English"
                        done.countDown()
                    } else engine.speak("1", request, voice) {
                        failure = it
                        if (it != null) done.countDown()
                    }
                }, { _, progress ->
                    Log.i("SpeechSmoke", progress.name)
                    trace += progress
                    if (progress != Progress.START) done.countDown()
                })
            }
            try {
                assertTrue("Missing terminal callback", done.await(30, TimeUnit.SECONDS))
                assertNull(failure)
                assertEquals(listOf(Progress.START, Progress.DONE), trace)
            } finally {
                host.onActivity { engine.stop(); engine.close() }
            }
        }
    }
}
