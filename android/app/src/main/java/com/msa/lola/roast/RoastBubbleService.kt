package com.msa.lola.roast

import android.app.*
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.*
import android.graphics.PixelFormat
import android.os.*
import android.os.Process
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.view.*
import android.widget.TextView
import java.util.Locale

/**
 * User-started, visibly running usage coach. No screen capture, network calls,
 * accessibility access, or content inspection. Stops immediately on request.
 */
class RoastBubbleService : Service(), TextToSpeech.OnInitListener {
    private val handler = Handler(Looper.getMainLooper())
    private var window: WindowManager? = null
    private var bubble: TextView? = null
    private var speech: TextToSpeech? = null
    private var started = false
    private val tick = object : Runnable {
        override fun run() {
            if (!started) return
            val appOps = getSystemService(APP_OPS_SERVICE) as AppOpsManager
            if (!Settings.canDrawOverlays(this@RoastBubbleService) || appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName) != AppOpsManager.MODE_ALLOWED) {
                stopSelf()
                return
            }
            val (minutes, launches) = usageInLastTenMinutes()
            val message = RoastPolicy.message(minutes, launches)
            bubble?.text = "LOLA 🔥\n$message\nTap to pause"
            if (speech?.isSpeaking != true) speech?.speak(message, TextToSpeech.QUEUE_FLUSH, null, "roast")
            handler.postDelayed(this, RoastPolicy.INTERVAL_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        speech = TextToSpeech(this, this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val appOps = getSystemService(APP_OPS_SERVICE) as AppOpsManager
        val usageAllowed = appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName) == AppOpsManager.MODE_ALLOWED
        if (!Settings.canDrawOverlays(this) || !usageAllowed) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(7314, notification())
        if (!started) {
            started = true
            showBubble()
            handler.postDelayed(tick, RoastPolicy.INTERVAL_MS)
        }
        return START_NOT_STICKY
    }

    private fun notification(): Notification {
        val channelId = "lola_roast_bubble"
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(channelId, "LOLA Roast Bubble", NotificationManager.IMPORTANCE_LOW))
        val stopIntent = PendingIntent.getService(this, 0,
            Intent(this, RoastBubbleService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, channelId)
            .setContentTitle("LOLA Roast Bubble active")
            .setContentText("Usage checks every 10 minutes • Tap Stop to pause")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopIntent)
            .build()
    }

    private fun showBubble() {
        val manager = getSystemService(WINDOW_SERVICE) as WindowManager
        val view = TextView(this).apply {
            text = "LOLA 🔥\nChecking usage every 10 min\nTap to pause"
            textSize = 13f
            setTextColor(android.graphics.Color.WHITE)
            setBackgroundColor(0xDD262239.toInt())
            setPadding(20, 16, 20, 16)
            setOnClickListener { stopSelf() }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = 20; y = 180 }
        view.setOnTouchListener(object : View.OnTouchListener {
            var x = 0; var y = 0; var downX = 0f; var downY = 0f
            override fun onTouch(v: View, event: android.view.MotionEvent): Boolean {
                when (event.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        x = params.x; y = params.y; downX = event.rawX; downY = event.rawY; return true
                    }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        params.x = x + (event.rawX - downX).toInt()
                        params.y = y + (event.rawY - downY).toInt()
                        manager.updateViewLayout(view, params)
                        return true
                    }
                    android.view.MotionEvent.ACTION_UP -> {
                        if (kotlin.math.abs(event.rawX - downX) < 12 && kotlin.math.abs(event.rawY - downY) < 12) v.performClick()
                        return true
                    }
                }
                return false
            }
        })
        manager.addView(view, params)
        window = manager
        bubble = view
    }

    private fun usageInLastTenMinutes(): Pair<Int, Int> {
        val stats = getSystemService(USAGE_STATS_SERVICE) as UsageStatsManager
        val now = System.currentTimeMillis()
        val events = stats.queryEvents(now - RoastPolicy.INTERVAL_MS, now)
        val event = UsageEvents.Event()
        var foregroundAt: Long? = null
        var foregroundPackage: String? = null
        var duration = 0L
        var launches = 0
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            when (event.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> {
                    if (foregroundAt != null) duration += (event.timeStamp - foregroundAt!!).coerceAtLeast(0L)
                    foregroundAt = event.timeStamp
                    foregroundPackage = event.packageName
                    if (event.packageName != packageName) launches++
                }
                UsageEvents.Event.ACTIVITY_PAUSED -> {
                    if (foregroundPackage == event.packageName && foregroundAt != null) {
                        duration += (event.timeStamp - foregroundAt!!).coerceAtLeast(0L)
                        foregroundAt = null
                        foregroundPackage = null
                    }
                }
            }
        }
        if (foregroundAt != null && foregroundPackage != packageName) duration += (now - foregroundAt!!).coerceAtLeast(0L)
        return Pair((duration.coerceAtMost(RoastPolicy.INTERVAL_MS) / 60000L).toInt(), launches)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) speech?.language = Locale.ENGLISH
    }

    override fun onDestroy() {
        started = false
        handler.removeCallbacks(tick)
        speech?.stop()
        speech?.shutdown()
        bubble?.let { window?.removeView(it) }
        bubble = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object { const val ACTION_STOP = "com.msa.lola.roast.STOP" }
}
