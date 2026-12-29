package com.example.service

import android.os.Process

/**
 * Policy constants and pure-Kotlin decision helpers for low-memory background behavior
 * when switching apps and full cleanup when closed.
 */
object BackgroundLifecyclePolicy {
    const val BACKGROUND_TIMEOUT_MS: Long = 60_000L
    const val LOW_BACKGROUND_THREAD_PRIORITY: Int = Process.THREAD_PRIORITY_LOWEST

    fun shouldStartLiteService(
        activeWorkCount: Int,
        isServiceRunning: Boolean,
        canStartService: Boolean
    ): Boolean = activeWorkCount > 0 && !isServiceRunning && canStartService

    fun shouldStopLiteService(
        activeWorkCount: Int,
        isServiceRunning: Boolean
    ): Boolean = activeWorkCount <= 0 && isServiceRunning

    fun shouldAutoCloseBackgroundApp(
        startedActivityCount: Int,
        elapsedInBackgroundMs: Long
    ): Boolean = startedActivityCount <= 0 && elapsedInBackgroundMs >= BACKGROUND_TIMEOUT_MS

    fun shouldStopOnForegroundClose(
        remainingActivityCount: Int,
        isChangingConfigurations: Boolean,
        isServiceRunning: Boolean
    ): Boolean = remainingActivityCount <= 0 && !isChangingConfigurations && isServiceRunning

    fun shouldEnterLowBackgroundMode(
        startedActivityCount: Int,
        isChangingConfigurations: Boolean
    ): Boolean = startedActivityCount <= 0 && !isChangingConfigurations

    fun shouldFullyStopOnTaskRemoved(isTaskRemoved: Boolean): Boolean = isTaskRemoved
}
