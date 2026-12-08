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
            if(AppSecurity.enabled(ctx))return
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
    private var windowParams:WindowManager.LayoutParams?=null
    private val windowPrefs by lazy{getSharedPreferences("lola-overlay-window",Context.MODE_PRIVATE)}
    private fun px(value:Float)=(value*resources.displayMetrics.density).toInt()
    @Suppress("DEPRECATION")
    private fun clamp(p:WindowManager.LayoutParams){
        val metrics=android.util.DisplayMetrics()
        wm?.defaultDisplay?.getMetrics(metrics)
        val w=metrics.widthPixels.takeIf{it>0}?:resources.displayMetrics.widthPixels
        val h=metrics.heightPixels.takeIf{it>0}?:resources.displayMetrics.heightPixels
        p.width=p.width.coerceIn(minOf(px(240f),w),w)
        p.height=p.height.coerceIn(minOf(px(180f),h),h)
        p.x=p.x.coerceIn(0,(w-p.width).coerceAtLeast(0))
        p.y=p.y.coerceIn(0,(h-p.height).coerceAtLeast(0))
    }
    private fun dragHandle(view:View,resize:Boolean){
        var sx=0f;var sy=0f;var ox=0;var oy=0;var ow=0;var oh=0
        view.setOnTouchListener{_,e->
            val p=windowParams?:return@setOnTouchListener false
            when(e.actionMasked){
                android.view.MotionEvent.ACTION_DOWN->{sx=e.rawX;sy=e.rawY;ox=p.x;oy=p.y;ow=p.width;oh=p.height;true}
                android.view.MotionEvent.ACTION_MOVE->{
                    val dx=(e.rawX-sx).toInt();val dy=(e.rawY-sy).toInt()
                    if(resize){p.width=ow+dx;p.height=oh+dy}else{p.x=ox+dx;p.y=oy+dy}
                    clamp(p);panel?.let{runCatching{wm?.updateViewLayout(it,p)}};true
                }
                android.view.MotionEvent.ACTION_UP,android.view.MotionEvent.ACTION_CANCEL->{
                    windowPrefs.edit().putInt("width",p.width).putInt("height",p.height).putInt("x",p.x).putInt("y",p.y).apply();true
                }
                else->false
            }
        }
    }
    override fun onConfigurationChanged(newConfig:android.content.res.Configuration){
        super.onConfigurationChanged(newConfig)
        windowParams?.let{p->clamp(p);panel?.let{runCatching{wm?.updateViewLayout(it,p)}}}
    }
    @Volatile private var msgsView: TextView? = null
    @Volatile private var input: EditText? = null
    private var runner: ChatRunner? = null
    @Volatile private var pollJob: Thread? = null
    @Volatile var panelShown = false
        private set
    private var lastRendered = -1L
    private var lastRenderedSession:String?=null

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
        if(AppSecurity.enabled(this)){stopForeground(true);stopSelf();return START_NOT_STICKY}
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
        val providerStore = ProviderStore(File2(ctx, "providers"),AndroidCredentialVault)
        val sessions = ChatSessions(File2(ctx, "chat"))
        val worksStore = WorksStore(File2(ctx, "works"))
        val client = ChatClient()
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
            statusLine = { "" },
            onReply = {},
            localOnly = { LocalGguf.offline(File2(ctx, "models")) },
            localSelected = { LocalGguf.selected(File2(ctx, "models")) },
            localAnswer = { msg, history, template -> LocalGguf.answer(File2(ctx, "models"), msg, history, template) },
            brain=BrainMemory.forRoot(ctx.filesDir),
            crossOnlineRecall={ctx.getSharedPreferences("lola",Context.MODE_PRIVATE).getBoolean("brain_online_cross",false)},
            knowledge=KnowledgeStore(ctx)
        )
        // attach the main app's active session if the activity is alive
        MainActivity.state()?.let { sid -> runner?.activeSession = sid }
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
        header.addView(close)

        msgsView = TextView(this).apply {
            text = "Mini chat — same session as the app.\nType below to message LOLA."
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

        val scroll=android.widget.ScrollView(this).apply{isFillViewport=true;addView(msgsView)}
        val resize=TextView(this).apply{text="↘ Drag to resize";textSize=11f;gravity=Gravity.END;setTextColor(Color.LTGRAY);setPadding(dp(4f),dp(5f),dp(4f),dp(5f))}
        root.addView(header)
        root.addView(scroll,LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,0,1f))
        root.addView(row)
        root.addView(resize)
        panel=root
        dragHandle(title,false)
        dragHandle(resize,true)

        val type = if (Build.VERSION.SDK_INT >= 26)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

        // NOTE: no FLAG_NOT_FOCUSABLE — the chat input must take focus
        // (keyboard) to type; the panel is small and removed when closed.
        val params = WindowManager.LayoutParams(
            windowPrefs.getInt("width",dp(320f)),windowPrefs.getInt("height",dp(330f)),
            type,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x=windowPrefs.getInt("x",dp(8f));y=windowPrefs.getInt("y",dp(90f))
        }
        clamp(params);windowParams=params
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
        windowParams=null
        panelShown = false
    }

    private val sending=java.util.concurrent.atomic.AtomicBoolean(false)
    private fun sendInput() {
        if(AppSecurity.enabled(this))return
        val text=input?.text?.toString()?.trim()?:return
        val r=runner?:return
        if(text.isEmpty()||r.busy||!sending.compareAndSet(false,true))return
        input?.setText("")
        thread(name="lola-mini-send"){
            try{if(!AppSecurity.enabled(this))r.run(text,false)}
            finally{sending.set(false)}
        }
    }

    private fun startPolling() {
        if (pollJob?.isAlive == true) return
        pollJob = thread(name = "lola-mini-poll") {
            while (panelShown) {
                if(AppSecurity.enabled(this)){mainHandler.post{hidePanel();stopSelf()};break}
                try {
                    val r = runner
                    val sid = r?.activeSession
                    if (r != null && sid != null) {
                        val page = r.sessions.page(sid,limit=14)
                        if (page.total != lastRendered || sid!=lastRenderedSession) {
                            lastRendered = page.total
                            lastRenderedSession=sid
                            val sb = StringBuilder()
                            page.entries.map { it.message }.forEach { m ->
                                val who = when (m.role) {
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
                            mainHandler.post { if(panelShown&&!AppSecurity.enabled(this))msgsView?.text = txt }
                        }
                    }
                } catch (_: Exception) {}
                Thread.sleep(900)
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
