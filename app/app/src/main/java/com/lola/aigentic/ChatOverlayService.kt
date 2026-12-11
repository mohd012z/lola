package com.lola.aigentic

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.pm.ServiceInfo
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.IBinder
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.concurrent.thread

/**
 * True system overlay mini chat (v0.2.5). A started + foreground Service
 * holding a WINDOW_TYPE_APPLICATION_OVERLAY panel above other apps — so the
 * chat survives switching to WhatsApp, Gallery, etc.
 *
 * Honest scope:
 *  - needs SYSTEM_ALERT_WINDOW (user grants it in Android settings once)
 *  - one panel at a time; the same chat session as the main app
 *  - Android 12+ shows the "Display over other apps" prompt automatically
 */
class ChatOverlayService : Service() {

    companion object {
        const val ACTION_TOGGLE = "com.lola.aigentic.OVERLAY_TOGGLE"
        const val ACTION_STOP = "com.lola.aigentic.OVERLAY_STOP"
        private const val CHANNEL = "lola_overlay"
        private const val NOTIF = 77
        private var instance: ChatOverlayService? = null

        fun start(ctx: Context) {
            val i = Intent(ctx, ChatOverlayService::class.java)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }

        /** True if the panel is currently shown. */
        fun isRunning(): Boolean = instance?.panelShown == true

        /** True if we are allowed to draw over other apps. */
        fun canDrawOver(ctx: Context): Boolean =
            Build.VERSION.SDK_INT < 23 || android.provider.Settings.canDrawOverlays(ctx)
    }

    private var wm: WindowManager? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var panel: View? = null
    @Volatile private var msgsView: TextView? = null
    @Volatile private var input: EditText? = null
    private var runner: ChatRunner? = null
    @Volatile private var pollJob: Thread? = null
    @Volatile var panelShown = false
        private set
    private var lastRendered = -1

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        buildRunner()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // targetSdk 34: startForeground() needs an FGS type. "specialUse" only
        // exists on API 34+; on older devices the no-type call is used instead.
        // (A service MUST call startForeground within 5s or it is killed —
        // the notification may be hidden but the call is still required.)
        if (Build.VERSION.SDK_INT >= 34)
            startForeground(NOTIF, buildNotif(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else
            @Suppress("DEPRECATION") startForeground(NOTIF, buildNotif())
        when (intent?.action) {
            ACTION_STOP -> { stopForeground(true); stopSelf(); return START_NOT_STICKY }
            else -> if (!panelShown) showPanel()
        }
        return START_STICKY
    }

    private fun buildNotif(): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(CHANNEL, "LOLA mini chat overlay",
                NotificationManager.IMPORTANCE_LOW)
            ch.setShowBadge(false)
            nm.createNotificationChannel(ch)
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ChatOverlayService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_lola)
            .setContentTitle("LOLA mini chat")
            .setContentText("Overlay active — tap to open LOLA")
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, "Stop overlay", stop)
            .build()
    }

    private fun buildRunner() {
        val ctx = applicationContext
        val providerStore = ProviderStore(File2(ctx, "providers"))
        val sessions = ChatSessions(File2(ctx, "overlay-chat"))
        val worksStore = WorksStore(File2(ctx, "works"))
        val client = ChatClient()
        val memory = KnowledgeMemory(ctx)
        runner = ChatRunner(
            store = providerStore,
            sessions = sessions,
            client = client,
            agentFactory = {
                ChatAgent(client, AgentTools(
                    models = { modelSummary(ctx) },
                    works = { worksSummary(worksStore) },
                    sessions = { "E1 observed: " + sessions.list().size + " session(s)" },
                    status = { "E1 observed: overlay mini chat (L0 local)" },
                    readFile = { fid -> "E1 observed: read_work_file unavailable in overlay" },
                    listFolder = { "E1 observed: list_folder unavailable in overlay" },
                    readFolderFile = { _, _ -> "E1 observed: read_folder_file unavailable in overlay" }
                ))
            },
            template = { "You are LOLA (portable Android runtime, mini chat overlay). Be concise." },
            workContext = { "overlay mini chat" },
            statusLine = { LocalGguf.readiness(File2(ctx, "models")) },
            onReply = {},
            localOnly = { true },
            localSelected = { LocalGguf.selected(File2(ctx, "models")) },
            localAnswer = { msg, history, template -> LocalGguf.answer(File2(ctx, "models"), msg, history, template, "overlay:" + (runner?.activeSession ?: "default")) },
            directAnswer = { msg, history, template -> FrugalChat.answer(File2(ctx,"models"),msg,history,template,"overlay:"+(runner?.activeSession?:"default"),0L) },
            cognition = { sid,msg,history,status ->
                try { memory.answer("overlay:"+sid,msg,history,status) } catch(e:Exception) {
                    if(msg.trim().startsWith("/remember",true) || msg.trim().startsWith("/knowledge",true) || msg.trim().startsWith("/recall",true)) LocalCognition.Result("L0","Local knowledge storage unavailable; no write confirmed.")
                    else LocalCognition.answer(msg,history,status)
                }
            }
        )
        runner?.activeSession = sessions.list().firstOrNull()?.id
    }

    private fun File2(ctx: Context, name: String) = java.io.File(ctx.filesDir, name)

    private fun modelSummary(ctx: Context): String {
        val store = ModelStore(java.io.File(ctx.filesDir, "models"))
        val list = store.listModels()
        if (list.isEmpty()) return "E1 observed: no GGUF models imported"
        val active = ModelStore.loadActiveModelId(java.io.File(ctx.filesDir, "models"))
        return "E1 observed: " + list.joinToString(", ") { m ->
            "${m.modelId}${if (m.modelId == active) " (active)" else ""}"
        }
    }

    private fun worksSummary(ws: WorksStore): String {
        val ws2 = ws.works()
        if (ws2.isEmpty()) return "E1 observed: no works"
        return "E1 observed: " + ws2.joinToString(", ") { w ->
            val files = (w["files"] as List<WorkFile>).size
            val folders = (w["folders"] as List<WorkFolder>).size
            "\"${w["name"]}\" ($files file(s), $folders folder(s))"
        }
    }

    private fun showPanel() {
        if (panelShown) return
        val density = resources.displayMetrics.density
        val dp = fun(v: Float) = (v * density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#1c1c1e"))
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6f))
        }
        val title = TextView(this).apply {
            text = "💬 LOLA mini"
            setTextColor(Color.parseColor("#ececec"))
            textSize = 13f
        }
        val close = TextView(this).apply {
            text = "✕"
            setTextColor(Color.parseColor("#9b9b9b"))
            textSize = 15f
            setPadding(dp(10f), 0, 0, 0)
        }
        close.setOnClickListener {
            hidePanel()
            Intent(this@ChatOverlayService, ChatOverlayService::class.java)
                .setAction(ACTION_STOP).also { startService(it) }
        }
        header.addView(title)
        header.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })
        val stop=TextView(this).apply { text="■";textSize=16f;setTextColor(Color.LTGRAY);setPadding(dp(10f),0,dp(8f),0) }
        stop.setOnClickListener { runner?.activeSession?.let { LocalGguf.stop("overlay:" + it) } }
        val test=TextView(this).apply { text="TEST"; textSize=12f;setTextColor(Color.LTGRAY);setPadding(dp(8f),dp(6f),dp(8f),dp(6f)) }
        test.setOnClickListener {
            val menu=android.widget.PopupMenu(this,test)
            val commands=listOf("Runtime status" to "/status","Local logic (no GGUF)" to "/test-local","GGUF inference" to "/model-test")
            commands.forEachIndexed { index,pair -> menu.menu.add(0,index, index,pair.first) }
            menu.setOnMenuItemClickListener { item -> sendCommand(commands[item.itemId].second,false);true }
            menu.show()
        }
        header.addView(test)
        header.addView(stop)
        header.addView(close)

        msgsView = TextView(this).apply {
            text = "Mini chat — separate history.\nType below to message LOLA."
            setTextColor(Color.parseColor("#d0d0d0"))
            textSize = 12f
            setPadding(0, 0, 0, dp(6f))
        }

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val ed = EditText(this).apply {
            hint = "Message LOLA…"
            setTextColor(Color.parseColor("#ececec"))
            setHintTextColor(Color.parseColor("#777777"))
            textSize = 13f
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        input = ed
        val send = TextView(this).apply {
            text = "➤"
            setTextColor(Color.WHITE)
            textSize = 16f
            setPadding(dp(12f), dp(4f), 0, 0)
        }
        send.setOnClickListener { sendInput() }
        ed.setOnEditorActionListener { _, _, _ -> sendInput(); true }
        row.addView(ed)
        row.addView(send)

        root.addView(header)
        val scroll=android.widget.ScrollView(this).apply { addView(msgsView) }
        root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        root.addView(row)
        val grip=TextView(this).apply {text="◢ Resize";textSize=14f;gravity=Gravity.END;setTextColor(Color.LTGRAY);setPadding(0,dp(8f),dp(8f),dp(8f))}
        root.addView(grip)
        panel = root

        val type = if (Build.VERSION.SDK_INT >= 26)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

        // NOTE: no FLAG_NOT_FOCUSABLE — the chat input must take focus
        // (keyboard) to type; the panel is small and removed when closed.
        val params = WindowManager.LayoutParams(
            dp(320f), dp(340f),
            type,
            0,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(8f); y = dp(90f)
        }
        val geometry=getSharedPreferences("overlay_geometry",MODE_PRIVATE)
        fun bounds(){val dm=resources.displayMetrics
            params.width=params.width.coerceIn(minOf(dp(240f),dm.widthPixels),dm.widthPixels)
            params.height=params.height.coerceIn(minOf(dp(190f),dm.heightPixels),dm.heightPixels)
            params.x=params.x.coerceIn(0,maxOf(0,dm.widthPixels-params.width));params.y=params.y.coerceIn(0,maxOf(0,dm.heightPixels-params.height))}
        params.width=dp(geometry.getFloat("width",320f));params.height=dp(geometry.getFloat("height",340f))
        params.x=dp(geometry.getFloat("x",8f));params.y=dp(geometry.getFloat("y",90f));bounds()
        fun gesture(view:View,resize:Boolean){var sx=0f;var sy=0f;var w=0;var h=0;var x=0;var y=0
            view.setOnTouchListener { _,ev -> when(ev.actionMasked){
                android.view.MotionEvent.ACTION_DOWN->{sx=ev.rawX;sy=ev.rawY;w=params.width;h=params.height;x=params.x;y=params.y;true}
                android.view.MotionEvent.ACTION_MOVE->{val dx=(ev.rawX-sx).toInt();val dy=(ev.rawY-sy).toInt()
                    if(resize){params.width=w+dx;params.height=h+dy}else{params.x=x+dx;params.y=y+dy};bounds();runCatching{wm?.updateViewLayout(root,params)};true}
                android.view.MotionEvent.ACTION_UP,android.view.MotionEvent.ACTION_CANCEL->{geometry.edit().putFloat("width",params.width/density).putFloat("height",params.height/density).putFloat("x",params.x/density).putFloat("y",params.y/density).apply();true}
                else->false}}
        }
        gesture(title,false);gesture(grip,true)
        try {
            wm?.addView(root, params)
            panelShown = true

            startPolling()
        } catch (e: Exception) {
            stopForeground(true); stopSelf()
        }
    }

    private fun hidePanel() {
        stopPolling()
        try { panel?.let { wm?.removeView(it) } } catch (_: Exception) {}
        panel = null
        panelShown = false
    }

    private fun sendInput() {
        val text = input?.text?.toString()?.trim() ?: return
        sendCommand(text,true)
    }

    private fun sendCommand(text:String,clearDraft:Boolean) {
        if (text.isEmpty()) return
        val r=runner ?: return
        if(r.busy || input?.isEnabled==false){ android.widget.Toast.makeText(this,"Chat Bubble busy; use STOP first",android.widget.Toast.LENGTH_SHORT).show();return }
        if(clearDraft)input?.setText("")
        input?.isEnabled=false
        thread(name="lola-mini-send"){
            try {
                val daily=DailyAndroid.command(this,text)
                if(daily==null)r.run(text,text.startsWith("/auto ",true)) else {val sid=r.ensureSession();r.sessions.append(sid,ChatMessage("local_user",text));r.sessions.append(sid,ChatMessage("local_assistant",daily))}
            } finally {mainHandler.post{input?.isEnabled=true}}
        }
    }

    private fun startPolling() {
        if (pollJob?.isAlive == true) return
        pollJob = thread(name = "lola-mini-poll") {
            while (panelShown) {
                try {
                    val r = runner
                    val sid = r?.activeSession
                    if (r != null && sid != null) {
                        val log = r.sessions.load(sid)
                        if (log.size != lastRendered) {
                            lastRendered = log.size
                            val sb = StringBuilder()
                            log.takeLast(14).forEach { m ->
                                val who = when (m.role.removePrefix("local_")) {
                                    "user" -> "You"
                                    "assistant" -> "LOLA"
                                    "agent" -> "LOLA·agent"
                                    else -> "step"
                                }
                                sb.append(who).append(": ").append(m.content).append("\n\n")
                            }
                            val txt = sb.toString().trim()
                            // set directly on the TextView (created on UI thread, text is
                            // safe to mutate from the poll thread for this simple case)
                            mainHandler.post { msgsView?.text = txt }
                        }
                    }
                } catch (_: Exception) {}
                try {Thread.sleep(900)}catch(_:InterruptedException){break}
            }
        }
    }

    private fun stopPolling() { pollJob?.interrupt(); pollJob = null }

    override fun onDestroy() {
        hidePanel()
        if (instance === this) instance = null
        super.onDestroy()
    }
}
