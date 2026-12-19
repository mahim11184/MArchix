package dev.mahim.marchix

import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean

/** Single-worker job runner with console lines and cooperative cancellation. */
class ApkToolkitJobRunner {
    data class Event(val message: String, val finished: Boolean = false, val error: Throwable? = null)
    private val executor = Executors.newSingleThreadExecutor()
    private var task: Future<*>? = null
    private val cancelled = AtomicBoolean(false)
    private val main = Handler(Looper.getMainLooper())

    @Synchronized fun cancel() { cancelled.set(true); task?.cancel(true) }
    fun isCancelled() = cancelled.get()

    @Synchronized fun <T> submit(work: (log: (String) -> Unit, cancelled: () -> Boolean) -> T, callback: (T?, Event) -> Unit) {
        cancel()
        cancelled.set(false)
        task = executor.submit {
            try {
                val result = work({ line -> main.post { callback(null, Event(line)) } }, { cancelled.get() || Thread.currentThread().isInterrupted })
                main.post { callback(result, Event("Completed", true)) }
            } catch (t: Throwable) {
                main.post { callback(null, Event(t.message ?: t.javaClass.simpleName, true, t)) }
            }
        }
    }
}
