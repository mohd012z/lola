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
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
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
        fun isChatBusy(): Boolean = instance?.runner?.busy == true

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
    private var renderedSession: String? = null
    private var sessionPicker: Spinner? = null
    private var displayedSessionIds: List<String> = emptyList()
    private var displayedSessionLabels: List<String> = emptyList()
    private var updatingPicker = false
    private var pickerUserInput = false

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
            onReply = {}
        )
        // The activity and overlay share persisted selection (not a stale
        // in-memory snapshot captured when the service was first started).
        runner?.activeSession = sessions.selectedId() ?: MainActivity.state()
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

        val sessionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val picker = Spinner(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(43f), 1f)
        }
        sessionPicker = picker
        // Spinner also fires onItemSelected during adapter/selection refresh;
        // only user-initiated gestures may change the persisted chat.
        picker.setOnTouchListener { _, _ -> pickerUserInput = true; false }
        picker.setOnKeyListener { _, _, _ -> pickerUserInput = true; false }
        picker.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (updatingPicker || !pickerUserInput) return
                pickerUserInput = false
                val sid = displayedSessionIds.getOrNull(position) ?: return
                val r = runner ?: return
                if (r.sessions.selectedId() != sid && r.sessions.select(sid)) {
                    r.activeSession = sid
                    lastRendered = -1
                    renderedSession = null
                }
            }
        }
        val newChat = TextView(this).apply {
            text = "＋ New"
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding(dp(8f), dp(8f), dp(4f), dp(8f))
        }
        newChat.setOnClickListener {
            val r = runner ?: return@setOnClickListener
            val sid = r.sessions.create("Chat " + (r.sessions.list().size + 1), null)
            r.sessions.select(sid)
            r.activeSession = sid
            lastRendered = -1
            renderedSession = null
            refreshSessionPicker()
        }
        sessionRow.addView(picker)
        sessionRow.addView(newChat)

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

        val messagesScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(260f))
            isFillViewport = false
        }
        messagesScroll.addView(msgsView)
        root.addView(header)
        root.addView(sessionRow)
        root.addView(messagesScroll)
        root.addView(row)
        panel = root

        val type = if (Build.VERSION.SDK_INT >= 26)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

        // NOTE: no FLAG_NOT_FOCUSABLE — the chat input must take focus
        // (keyboard) to type; the panel is small and removed when closed.
        val params = WindowManager.LayoutParams(
            dp(320f), WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(8f); y = dp(90f)
        }
        try {
            wm?.addView(root, params)
            panelShown = true
            refreshSessionPicker()
            startPolling()
        } catch (e: Exception) {
            stopForeground(true); stopSelf()
        }
    }

    private fun hidePanel() {
        stopPolling()
        try { panel?.let { wm?.removeView(it) } } catch (_: Exception) {}
        panel = null
        sessionPicker = null
        panelShown = false
    }

    private fun sendInput() {
        val text = input?.text?.toString()?.trim() ?: return
        if (text.isEmpty()) return
        val r = runner ?: return
        if (r.busy) return // never silently clear a message while inference is busy
        val sid = r.sessions.selectedId() ?: r.activeSession ?: r.ensureSession()
        if (r.sessions.get(sid) == null) return
        r.sessions.select(sid)
        r.activeSession = sid
        input?.setText("")
        thread(name = "lola-mini-send") {
            // ChatRunner itself appends the user turn exactly once.
            r.run(text, false, sid)
        }
    }

    private fun refreshSessionPicker() {
        val r = runner ?: return
        val sessions = r.sessions.list()
        val selected = r.sessions.selectedId() ?: r.activeSession
        val ids = sessions.map { it.id }
        val labels = sessions.map { it.title }
        if (ids != displayedSessionIds || labels != displayedSessionLabels) {
            displayedSessionIds = ids
            displayedSessionLabels = labels
            updatingPicker = true
            val adapter = ArrayAdapter(this,
                android.R.layout.simple_spinner_item, labels.ifEmpty { listOf("No conversations") })
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            sessionPicker?.adapter = adapter
            updatingPicker = false
        }
        val index = ids.indexOf(selected)
        if (index >= 0 && sessionPicker?.selectedItemPosition != index) {
            updatingPicker = true
            sessionPicker?.setSelection(index, false)
            updatingPicker = false
        }
    }

    private fun startPolling() {
        if (pollJob?.isAlive == true) return
        pollJob = thread(name = "lola-mini-poll") {
            while (panelShown) {
                try {
                    val r = runner
                    val sid = r?.sessions?.selectedId() ?: r?.activeSession
                    if (r != null && sid != null) {
                        r.activeSession = sid
                        val log = r.sessions.load(sid)
                        if (sid != renderedSession || log.size != lastRendered) {
                            renderedSession = sid
                            lastRendered = log.size
                            val sb = StringBuilder()
                            log.takeLast(14).forEach { m ->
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
                            mainHandler.post {
                                msgsView?.text = txt
                                refreshSessionPicker()
                            }
                        }
                    } else {
                        mainHandler.post {
                            refreshSessionPicker()
                            msgsView?.text = "Start a new conversation to chat with LOLA."
                        }
                    }
                } catch (_: Exception) {}
                try { Thread.sleep(900) } catch (_: InterruptedException) { break }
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
