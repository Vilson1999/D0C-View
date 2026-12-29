package com.example

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.example.data.PdfPageTextReader
import com.example.service.BackgroundLifecyclePolicy
import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicInteger

/**
 * Tracks foreground/background transitions and active document work:
 * - When switching to another app without closing: trims heavy memory caches, releases OCR
 *   resources, and pauses speculative background work after the idle timeout.
 * - When the last activity closes: cancels pending work and releases OCR resources cleanly.
 */
class DocViewApplication : Application(), Application.ActivityLifecycleCallbacks {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val liveActivities = ArrayList<WeakReference<Activity>>()

    @Volatile
    private var startedActivityCount = 0

    @Volatile
    private var backgroundEnteredAtMs = 0L

    private val backgroundCloseRunnable = Runnable {
        if (startedActivityCount > 0) return@Runnable
        val elapsed = System.currentTimeMillis() - backgroundEnteredAtMs
        if (!BackgroundLifecyclePolicy.shouldAutoCloseBackgroundApp(startedActivityCount, elapsed)) {
            return@Runnable
        }
        performBackgroundIdleStop()
    }

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN || startedActivityCount <= 0) {
            PdfPageTextReader.releaseRecognizer()
            lowBackgroundListeners.forEach { listener ->
                runCatching { listener() }
            }
        }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
        synchronized(liveActivities) {
            liveActivities.removeAll { it.get() == null || it.get() === activity }
            liveActivities.add(WeakReference(activity))
        }
    }

    override fun onActivityStarted(activity: Activity) {
        val wasInBackground = startedActivityCount == 0
        startedActivityCount++
        if (wasInBackground) {
            cancelScheduledClose()
            backgroundEnteredAtMs = 0L
        }
    }

    override fun onActivityResumed(activity: Activity) = Unit

    override fun onActivityPaused(activity: Activity) = Unit

    override fun onActivityStopped(activity: Activity) {
        startedActivityCount = (startedActivityCount - 1).coerceAtLeast(0)
        if (BackgroundLifecyclePolicy.shouldEnterLowBackgroundMode(startedActivityCount, activity.isChangingConfigurations)) {
            backgroundEnteredAtMs = System.currentTimeMillis()
            lowBackgroundListeners.forEach { listener ->
                runCatching { listener() }
            }
            scheduleBackgroundClose()
        }
    }

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

    override fun onActivityDestroyed(activity: Activity) {
        val remainingCount = synchronized(liveActivities) {
            liveActivities.removeAll { it.get() == null || it.get() === activity }
            liveActivities.size
        }
        if (!activity.isChangingConfigurations && remainingCount <= 0) {
            cancelScheduledClose()
            activeWorkCount.set(0)
            PdfPageTextReader.releaseRecognizer()
            closeListeners.forEach { listener ->
                runCatching { listener() }
            }
        }
    }

    private fun scheduleBackgroundClose() {
        cancelScheduledClose()
        mainHandler.postDelayed(backgroundCloseRunnable, BackgroundLifecyclePolicy.BACKGROUND_TIMEOUT_MS)
    }

    private fun cancelScheduledClose() {
        mainHandler.removeCallbacks(backgroundCloseRunnable)
    }

    private fun performBackgroundIdleStop() {
        activeWorkCount.set(0)
        PdfPageTextReader.releaseRecognizer()
        lowBackgroundListeners.forEach { listener ->
            runCatching { listener() }
        }
        closeListeners.forEach { listener ->
            runCatching { listener() }
        }
    }

    companion object {
        private val activeWorkCount = AtomicInteger(0)
        private val closeListeners = CopyOnWriteArraySet<() -> Unit>()
        private val lowBackgroundListeners = CopyOnWriteArraySet<() -> Unit>()

        fun beginBackgroundWork(@Suppress("UNUSED_PARAMETER") context: Context) {
            activeWorkCount.incrementAndGet()
        }

        fun endBackgroundWork(@Suppress("UNUSED_PARAMETER") context: Context) {
            activeWorkCount.updateAndGet { prev -> (prev - 1).coerceAtLeast(0) }
        }

        fun registerBackgroundCloseListener(listener: () -> Unit) {
            closeListeners.add(listener)
        }

        fun unregisterBackgroundCloseListener(listener: () -> Unit) {
            closeListeners.remove(listener)
        }

        fun registerLowBackgroundListener(listener: () -> Unit) {
            lowBackgroundListeners.add(listener)
        }

        fun unregisterLowBackgroundListener(listener: () -> Unit) {
            lowBackgroundListeners.remove(listener)
        }
    }
}
