package com.ncell.mod.core

import android.os.Handler
import android.os.Looper
import java.util.concurrent.Future
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

object Async {
    private val io = ThreadPoolExecutor(
        8,
        16,
        30L,
        TimeUnit.SECONDS,
        LinkedBlockingQueue(),
    ).apply { allowCoreThreadTimeOut(true) }
    private val main = Handler(Looper.getMainLooper())
    private val activeAbortSlot = ThreadLocal<AtomicReference<(() -> Unit)?>?>()

    interface CancelHandle {
        fun cancel()
    }

    /** Registers a lightweight abort hook (e.g. HttpURLConnection.disconnect) for the current task. */
    fun registerAbortHook(hook: () -> Unit): () -> Unit {
        val slot = activeAbortSlot.get() ?: return {}
        slot.set(hook)
        return { slot.compareAndSet(hook, null) }
    }

    fun <T> run(
        work: () -> T,
        onSuccess: (T) -> Unit,
        onError: (Throwable) -> Unit,
    ): CancelHandle {
        val cancelled = AtomicBoolean(false)
        val abortSlot = AtomicReference<(() -> Unit)?>(null)
        val future: Future<*> = io.submit {
            if (cancelled.get()) return@submit
            activeAbortSlot.set(abortSlot)
            try {
                val result = work()
                if (!cancelled.get()) {
                    main.post {
                        if (!cancelled.get()) onSuccess(result)
                    }
                }
            } catch (t: Throwable) {
                if (!cancelled.get()) {
                    main.post {
                        if (!cancelled.get()) onError(t)
                    }
                }
            } finally {
                abortSlot.set(null)
                activeAbortSlot.remove()
            }
        }
        return object : CancelHandle {
            override fun cancel() {
                if (cancelled.compareAndSet(false, true)) {
                    val abort = abortSlot.getAndSet(null)
                    if (abort != null) {
                        runBg { abort() }
                    }
                    future.cancel(true)
                }
            }
        }
    }

    fun runBg(work: () -> Unit) {
        io.submit {
            try {
                work()
            } catch (_: Throwable) {
            }
        }
    }

    fun postMain(delayMs: Long = 0L, block: () -> Unit): Runnable {
        val r = Runnable(block)
        if (delayMs <= 0L) main.post(r) else main.postDelayed(r, delayMs)
        return r
    }

    fun removeCallbacks(r: Runnable) {
        main.removeCallbacks(r)
    }
}
