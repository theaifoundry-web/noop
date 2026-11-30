package com.noop.ui

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Relaunch the app process after a restore swapped or rewrote the database underneath it.
 *
 * #57: the long-lived repository and the strap client hold a DAO on the closed connection, and the
 * foreground BLE service keeps the process alive even when the user swipes the app away, so "close and
 * reopen NOOP" never actually reloads the restored data. Restart for them instead of asking.
 */
object AppRestart {
    suspend fun restart(context: Context, delayMs: Long = 900) {
        withContext(NonCancellable) {
            delay(delayMs) // let the toast render before the process dies
            val ctx = context.applicationContext
            ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
                ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                ?.let { ctx.startActivity(it) }
            Runtime.getRuntime().exit(0)
        }
    }
}
