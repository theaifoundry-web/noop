package com.noop.notif

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.noop.NoopApplication
import com.noop.ui.NotifPrefs

internal enum class CallAlertSource {
    PHONE,
    VOIP,
}

/**
 * Shared call-buzz coordinator for native phone state and strict VoIP notifications.
 * Multiple sources can be active at once, but only one throttled repeat loop drives the strap.
 */
internal object CallAlertController {
    /** Hard ceiling on how long one call cycle can hold a token. A stop event isn't guaranteed — a
     *  PHONE_STATE=IDLE broadcast can be dropped, and a VoIP notification can be removed without
     *  onNotificationRemoved. Without this, a leaked token makes `start()` see `wasInactive = false`
     *  forever and silently swallow the NEXT call's alert until a process restart. Auto-clear after
     *  this window (re-armed on each sign of life from a call source). Calls now buzz until answered or
     *  declined, so this is only the safety net for a lost stop event: three minutes is longer than any
     *  carrier or VoIP app rings before giving up. */
    private const val MAX_RING_WINDOW_MS = 180_000L

    private val handler = Handler(Looper.getMainLooper())
    private val policy = CallAlertPolicy()
    private val activeTokens = linkedSetOf<String>()
    private var buzzCount = 0
    private var lastBuzzAtMs: Long? = null
    private var appContext: Context? = null
    /** Fork: the wearer double-tapped the strap to stop this call's buzzing. Cleared when the call ends. */
    @Volatile private var silenced = false

    private val repeatRunnable = object : Runnable {
        override fun run() {
            val ctx = appContext ?: return
            maybeBuzz(ctx)
        }
    }

    /** Self-heal: clear all sources if a stop event was missed (see [MAX_RING_WINDOW_MS]). */
    private val maxRingRunnable = Runnable { stopAll() }

    fun start(context: Context, source: CallAlertSource, key: String = source.name): Boolean {
        if (!sourceEnabled(context, source)) return false
        appContext = context.applicationContext
        val wasInactive = activeTokens.isEmpty()
        activeTokens.add("${source.name}:$key")
        // (Re)arm the self-heal watchdog on every sign of life so a leaked token can't wedge the feature.
        handler.removeCallbacks(maxRingRunnable)
        handler.postDelayed(maxRingRunnable, MAX_RING_WINDOW_MS)
        if (wasInactive) {
            silenced = false
            buzzCount = 0
            lastBuzzAtMs = null
            handler.removeCallbacks(repeatRunnable)
            maybeBuzz(context.applicationContext)
        }
        return true
    }

    fun stop(source: CallAlertSource, key: String = source.name) {
        activeTokens.remove("${source.name}:$key")
        if (activeTokens.isEmpty()) endCall()
    }

    fun stopSource(source: CallAlertSource) {
        activeTokens.removeAll { it.startsWith("${source.name}:") }
        if (activeTokens.isEmpty()) endCall()
    }

    fun stopAll() {
        activeTokens.clear()
        endCall()
    }

    /** The call was answered, declined or ended. Beyond cancelling future repeats, tell a WHOOP 4.0 to
     *  stop the graduated pattern it may still be playing: each call buzz is several loops of the ALARM
     *  preset, so without this the wrist kept vibrating for seconds after the phone was picked up.
     *  stopHaptics() is a documented, reversible clear on 4.0 and a logged no-op on 5/MG. */
    /**
     * Fork: a double tap on the strap while a call is buzzing stops the buzzing for THAT call only (the call
     * itself keeps ringing on the phone). The next call buzzes normally. Safe to call from the BLE thread.
     */
    fun silenceFromStrap() {
        handler.post {
            if (activeTokens.isEmpty() || silenced) return@post
            silenced = true
            handler.removeCallbacks(repeatRunnable)
            (appContext as? NoopApplication)?.ble?.stopHaptics()
        }
    }

    /** True while a call is ringing and its buzzing hasn't been silenced (the double tap belongs to it). */
    fun isBuzzingCall(): Boolean = activeTokens.isNotEmpty()

    private fun endCall() {
        val buzzed = buzzCount > 0
        silenced = false
        resetLoop()
        if (buzzed) {
            (appContext as? NoopApplication)?.ble?.stopHaptics()
        }
    }

    private fun maybeBuzz(context: Context) {
        pruneDisabledSources(context)
        if (silenced) return
        val active = activeTokens.isNotEmpty()
        val now = System.currentTimeMillis()
        if (!policy.shouldBuzz(active, buzzCount, lastBuzzAtMs, now)) return
        if (!deliveryAllowed(context)) {
            scheduleNext()
            return
        }

        val ble = (context.applicationContext as? NoopApplication)?.ble ?: return
        ble.buzz(NotifPrefs.callLoops(context))
        buzzCount += 1
        lastBuzzAtMs = now
        scheduleNext()
    }

    private fun scheduleNext() {
        handler.removeCallbacks(repeatRunnable)
        val delay = policy.nextDelayMs(buzzCount) ?: return
        if (activeTokens.isNotEmpty()) handler.postDelayed(repeatRunnable, delay)
    }

    private fun resetLoop() {
        handler.removeCallbacks(repeatRunnable)
        handler.removeCallbacks(maxRingRunnable)
        buzzCount = 0
        lastBuzzAtMs = null
    }

    private fun pruneDisabledSources(context: Context) {
        activeTokens.removeAll { token ->
            val source = if (token.startsWith("${CallAlertSource.PHONE.name}:")) {
                CallAlertSource.PHONE
            } else {
                CallAlertSource.VOIP
            }
            !sourceEnabled(context, source)
        }
        if (activeTokens.isEmpty()) resetLoop()
    }

    private fun sourceEnabled(context: Context, source: CallAlertSource): Boolean {
        if (!NotifPrefs.getBool(context, NotifPrefs.MASTER, false)) return false
        if (!NotifPrefs.getBool(context, NotifPrefs.CALLS_MASTER, NotifPrefs.CALLS_DEFAULT)) return false
        return when (source) {
            CallAlertSource.PHONE -> NotifPrefs.getBool(context, NotifPrefs.CALLS_PHONE, false)
            CallAlertSource.VOIP -> NotifPrefs.getBool(context, NotifPrefs.CALLS_VOIP, NotifPrefs.CALLS_DEFAULT)
        }
    }

    private fun deliveryAllowed(context: Context): Boolean {
        if (!NotifPrefs.getBool(context, NotifPrefs.MASTER, false)) return false
        if (!NotifPrefs.getBool(context, NotifPrefs.CALLS_MASTER, NotifPrefs.CALLS_DEFAULT)) return false
        if (NotifPrefs.inQuietHours(context)) return false
        val ble = (context.applicationContext as? NoopApplication)?.ble ?: return false
        if (NotifPrefs.getBool(context, NotifPrefs.WORN, true) && !ble.state.value.worn) return false
        return true
    }
}
