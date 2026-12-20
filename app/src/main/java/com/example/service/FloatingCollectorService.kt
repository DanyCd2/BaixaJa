package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.QuickSaveActivity
import com.example.R
import com.example.data.local.entity.SavedLinkEntity
import com.example.data.repository.SavedLinksRepository
import com.example.data.util.ClipboardHelper
import com.example.domain.util.LinkValidator
import com.example.domain.util.ValidationSeverity
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.abs

@AndroidEntryPoint
class FloatingCollectorService : Service() {

    @Inject
    lateinit var savedLinksRepository: SavedLinksRepository

    @Inject
    lateinit var clipboardHelper: ClipboardHelper

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var windowManager: WindowManager

    private var bubbleView: View? = null
    private var badgeView: TextView? = null

    private var panelView: View? = null
    private var panelInput: EditText? = null
    private var panelStatus: TextView? = null
    private var panelSavedListContainer: LinearLayout? = null
    private var panelSavedListScroll: ScrollView? = null
    private var panelOpenSavedBtn: Button? = null

    private var isExpanded = false
    private var suppressTextWatcher = false
    private var latestSavedLinks: List<SavedLinkEntity> = emptyList()
    private val latestSavedCount: Int get() = latestSavedLinks.size

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (!canDrawOverlays(this)) {
            _isRunning.value = false
            stopSelf()
            return START_NOT_STICKY
        }

        startForegroundSafely()
        _isRunning.value = true

        if (bubbleView == null) {
            createAndShowBubble()
            observeSavedCount()
        }

        if (intent?.action == ACTION_EXPAND) {
            showPanel()
        }

        return START_STICKY
    }

    override fun onDestroy() {
        removeOverlayViews()
        serviceScope.cancel()
        _isRunning.value = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundSafely() {
        val notification = buildNotification()
        val started = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }.isSuccess

        if (!started) {
            runCatching { startForeground(NOTIFICATION_ID, notification) }
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_collector),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.notification_channel_collector_desc)
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            10,
            Intent(this, MainActivity::class.java).apply {
                putExtra(QuickSaveActivity.EXTRA_OPEN_SAVED_TAB, true)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopIntent = PendingIntent.getService(
            this,
            11,
            Intent(this, FloatingCollectorService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.floating_collector_notif_title))
            .setContentText(getString(R.string.floating_collector_notif_text))
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openAppIntent)
            .addAction(0, getString(R.string.floating_collector_notif_stop), stopIntent)
            .build()
    }

    private fun observeSavedCount() {
        serviceScope.launch {
            savedLinksRepository.savedLinksFlow.collect { links ->
                latestSavedLinks = links
                val count = links.size
                badgeView?.let { badge ->
                    badge.text = if (count > 99) "99+" else count.toString()
                    badge.visibility = if (count > 0) View.VISIBLE else View.GONE
                }
                panelOpenSavedBtn?.text = if (count > 0) {
                    "Abrir Salvos ($count)"
                } else {
                    "Abrir Salvos"
                }
                renderSavedLinksPreview()
            }
        }
    }

    private fun renderSavedLinksPreview() {
        val listContainer = panelSavedListContainer ?: return
        val scroll = panelSavedListScroll ?: return
        listContainer.removeAllViews()

        if (latestSavedLinks.isEmpty()) {
            scroll.visibility = View.GONE
            return
        }

        scroll.visibility = View.VISIBLE
        val itemsToShow = latestSavedLinks.take(8)
        itemsToShow.forEach { entity ->
            val rowBg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(8).toFloat()
                setColor(COLOR_INPUT_BG)
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rowBg
                setPadding(dp(8), dp(5), dp(4), dp(5))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    bottomMargin = dp(4)
                }
            }

            val labelText = TextView(this).apply {
                val primary = entity.title.ifBlank {
                    entity.url.removePrefix("https://").removePrefix("http://")
                }
                text = "${entity.platform} • $primary"
                setTextColor(COLOR_TEXT_PRIMARY)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val deleteBtn = TextView(this).apply {
                text = "×"
                contentDescription = "Remover link salvo"
                setTextColor(COLOR_TEXT_MUTED)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                minimumWidth = dp(28)
                minimumHeight = dp(28)
                setOnClickListener {
                    serviceScope.launch {
                        savedLinksRepository.deleteById(entity.id)
                    }
                }
            }

            row.addView(labelText)
            row.addView(deleteBtn)
            listContainer.addView(row)
        }
    }

    private fun createAndShowBubble() {
        val bubbleSize = dp(58)
        val container = FrameLayout(this)

        val circleBg = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(COLOR_SURFACE_DARK, COLOR_ACCENT_DEEP),
        ).apply {
            shape = GradientDrawable.OVAL
            setStroke(dp(2), COLOR_CYAN)
        }

        val circle = FrameLayout(this).apply {
            background = circleBg
            elevation = dp(8).toFloat()
        }

        val icon = ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher_round)
            scaleType = ImageView.ScaleType.CENTER_CROP
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        circle.addView(
            icon,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )

        val badgeBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(10).toFloat()
            setColor(COLOR_CYAN)
        }

        val badge = TextView(this).apply {
            background = badgeBg
            setTextColor(COLOR_ON_CYAN)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minWidth = dp(20)
            setPadding(dp(5), dp(1), dp(5), dp(1))
            visibility = if (latestSavedCount > 0) View.VISIBLE else View.GONE
            text = latestSavedCount.toString()
        }
        badgeView = badge

        container.addView(
            circle,
            FrameLayout.LayoutParams(bubbleSize, bubbleSize, Gravity.CENTER),
        )
        container.addView(
            badge,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                dp(20),
                Gravity.TOP or Gravity.END,
            ),
        )

        val params = WindowManager.LayoutParams(
            dp(66),
            dp(66),
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = resources.displayMetrics.widthPixels - dp(76)
            y = (resources.displayMetrics.heightPixels * 0.34f).toInt()
        }

        attachDragAndClick(container, params)

        bubbleView = container
        runCatching { windowManager.addView(container, params) }
    }

    private fun attachDragAndClick(view: View, params: WindowManager.LayoutParams) {
        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false

        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) {
                        moved = true
                    }
                    params.x = initialX + dx
                    params.y = (initialY + dy).coerceIn(
                        dp(24),
                        (resources.displayMetrics.heightPixels - dp(96)).coerceAtLeast(dp(24)),
                    )
                    runCatching { windowManager.updateViewLayout(view, params) }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        view.performClick()
                        showPanel()
                    } else {
                        val screenW = resources.displayMetrics.widthPixels
                        val snapRight = params.x + (view.width / 2) >= screenW / 2
                        params.x = if (snapRight) screenW - dp(72) else dp(6)
                        runCatching { windowManager.updateViewLayout(view, params) }
                    }
                    true
                }

                else -> false
            }
        }
    }

    private fun showPanel() {
        if (isExpanded) return
        bubbleView?.visibility = View.GONE
        isExpanded = true

        val cardBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(20).toFloat()
            setColor(COLOR_SURFACE_DARK)
            setStroke(dp(1), COLOR_BORDER)
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg
            elevation = dp(12).toFloat()
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val title = TextView(this).apply {
            text = "BaixaJá • Janelinha"
            setTextColor(COLOR_TEXT_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val minimizeBtn = TextView(this).apply {
            text = "—"
            contentDescription = "Minimizar Janelinha"
            setTextColor(COLOR_TEXT_MUTED)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minimumWidth = dp(40)
            minimumHeight = dp(40)
            setOnClickListener { hidePanel() }
        }

        val closeBtn = TextView(this).apply {
            text = "×"
            contentDescription = "Fechar Janelinha"
            setTextColor(COLOR_ERROR)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minimumWidth = dp(40)
            minimumHeight = dp(40)
            setOnClickListener { stopSelf() }
        }

        header.addView(title)
        header.addView(minimizeBtn)
        header.addView(closeBtn)
        root.addView(header)

        val inputBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(12).toFloat()
            setColor(COLOR_INPUT_BG)
            setStroke(dp(1), COLOR_BORDER)
        }

        val input = EditText(this).apply {
            hint = "Cole um ou vários links (um por linha)…"
            setHintTextColor(COLOR_TEXT_MUTED)
            setTextColor(COLOR_TEXT_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_VARIATION_URI
            isSingleLine = false
            minLines = 1
            maxLines = 4
            gravity = Gravity.TOP or Gravity.START
            background = inputBg
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(8)
            }
        }
        panelInput = input
        root.addView(input)

        val statusText = TextView(this).apply {
            text = "Dica: toque em Colar para capturar links copiados."
            setTextColor(COLOR_TEXT_MUTED)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(6)
                bottomMargin = dp(10)
            }
        }
        panelStatus = statusText
        root.addView(statusText)

        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (!suppressTextWatcher) {
                    updateInlineStatus(s?.toString().orEmpty())
                }
            }
        })

        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val pasteBtn = buildActionButton(
            label = "Colar",
            bgColor = COLOR_ACCENT_DEEP,
            fgColor = COLOR_TEXT_PRIMARY,
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                marginEnd = dp(6)
            }
            setOnClickListener {
                val clip = clipboardHelper.readText().orEmpty().trim()
                if (clip.isEmpty()) {
                    panelStatus?.setTextColor(COLOR_WARNING)
                    panelStatus?.text = "Nada encontrado na área de transferência."
                } else {
                    val current = input.text?.toString().orEmpty().trim()
                    val combined = if (current.isEmpty() || current.contains(clip)) {
                        clip
                    } else {
                        "$current\n$clip"
                    }
                    input.setText(combined)
                    input.setSelection(combined.length)
                }
            }
        }

        val saveBtn = buildActionButton(
            label = "Salvar link",
            bgColor = COLOR_CYAN,
            fgColor = COLOR_ON_CYAN,
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1.3f).apply {
                marginStart = dp(6)
            }
            setOnClickListener { saveCurrentInputLink() }
        }

        actionsRow.addView(pasteBtn)
        actionsRow.addView(saveBtn)
        root.addView(actionsRow)

        val listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val listScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(116),
            ).apply {
                topMargin = dp(8)
            }
            visibility = View.GONE
            addView(listContainer)
        }
        panelSavedListContainer = listContainer
        panelSavedListScroll = listScroll
        root.addView(listScroll)
        renderSavedLinksPreview()

        val openSavedBtn = buildActionButton(
            label = if (latestSavedCount > 0) "Abrir Salvos ($latestSavedCount)" else "Abrir Salvos",
            bgColor = COLOR_INPUT_BG,
            fgColor = COLOR_CYAN,
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(42),
            ).apply {
                topMargin = dp(8)
            }
            setOnClickListener {
                startActivity(
                    Intent(this@FloatingCollectorService, MainActivity::class.java).apply {
                        putExtra(QuickSaveActivity.EXTRA_OPEN_SAVED_TAB, true)
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    },
                )
                hidePanel()
            }
        }
        panelOpenSavedBtn = openSavedBtn
        root.addView(openSavedBtn)

        val widthPx = (resources.displayMetrics.widthPixels - dp(36)).coerceAtMost(dp(330))
        val params = WindowManager.LayoutParams(
            widthPx,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(90)
        }

        panelView = root
        runCatching { windowManager.addView(root, params) }

        val rawClip = clipboardHelper.readText().orEmpty()
        val savedUrls = latestSavedLinks.map { it.url }.toSet()
        val unsavedClipUrls = LinkValidator.extractAllSavableUrls(rawClip)
            .filterNot { savedUrls.contains(it) }
        if (unsavedClipUrls.isNotEmpty()) {
            val prefill = unsavedClipUrls.joinToString("\n")
            input.setText(prefill)
            input.setSelection(prefill.length)
        }
    }

    private fun updateInlineStatus(raw: String) {
        val status = panelStatus ?: return
        val feedback = LinkValidator.validate(raw)
        when (feedback.severity) {
            ValidationSeverity.EMPTY -> {
                status.setTextColor(COLOR_TEXT_MUTED)
                status.text = "Dica: toque em Colar para capturar links copiados."
            }
            ValidationSeverity.VALID -> {
                status.setTextColor(COLOR_SUCCESS)
                status.text = feedback.message
            }
            ValidationSeverity.WARNING -> {
                status.setTextColor(COLOR_WARNING)
                status.text = feedback.message
            }
            ValidationSeverity.MISSING_SCHEME -> {
                status.setTextColor(COLOR_CYAN)
                status.text = "Sem https:// — vamos completar automaticamente ao salvar."
            }
            ValidationSeverity.INVALID -> {
                status.setTextColor(COLOR_ERROR)
                status.text = feedback.message
            }
        }
    }

    private fun saveCurrentInputLink() {
        val raw = panelInput?.text?.toString().orEmpty().trim()
        val status = panelStatus ?: return
        val urls = LinkValidator.extractAllSavableUrls(raw)

        if (urls.isEmpty()) {
            val validation = LinkValidator.validate(raw)
            status.setTextColor(COLOR_ERROR)
            status.text = validation.message.ifBlank { "Cole um ou mais links válidos." }
            return
        }

        serviceScope.launch {
            runCatching {
                savedLinksRepository.saveLinksDetailed(urls, fetchMetadataAsync = true)
            }.onSuccess { result ->
                suppressTextWatcher = true
                panelInput?.setText("")
                suppressTextWatcher = false

                val msg = when {
                    result.addedCount > 1 ->
                        "${result.addedCount} novos links salvos! (Total: ${result.totalSavedCount})"
                    result.addedCount == 1 && result.duplicateCount > 0 ->
                        "1 novo salvo (${result.duplicateCount} já estava salvo) • Total: ${result.totalSavedCount}"
                    result.addedCount == 1 ->
                        "Link salvo! Total no Coletor: ${result.totalSavedCount}"
                    else ->
                        "Este link já está salvo no Coletor (Total: ${result.totalSavedCount})."
                }
                status.setTextColor(if (result.addedCount > 0) COLOR_SUCCESS else COLOR_WARNING)
                status.text = msg
            }.onFailure { err ->
                status.setTextColor(COLOR_ERROR)
                status.text = "Erro ao salvar: ${err.localizedMessage ?: "tente novamente"}"
            }
        }
    }

    private fun hidePanel() {
        panelView?.let { runCatching { windowManager.removeView(it) } }
        panelView = null
        panelInput = null
        panelStatus = null
        panelSavedListContainer = null
        panelSavedListScroll = null
        panelOpenSavedBtn = null
        isExpanded = false
        bubbleView?.visibility = View.VISIBLE
    }

    private fun removeOverlayViews() {
        panelView?.let { runCatching { windowManager.removeView(it) } }
        bubbleView?.let { runCatching { windowManager.removeView(it) } }
        panelView = null
        bubbleView = null
        badgeView = null
        isExpanded = false
    }

    private fun buildActionButton(label: String, bgColor: Int, fgColor: Int): Button {
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(12).toFloat()
            setColor(bgColor)
        }
        return Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(fgColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            background = bg
            setPadding(dp(12), dp(6), dp(12), dp(6))
        }
    }

    private fun overlayWindowType(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    companion object {
        const val ACTION_START = "com.example.baixaja.ACTION_START_FLOATING_COLLECTOR"
        const val ACTION_EXPAND = "com.example.baixaja.ACTION_EXPAND_FLOATING_COLLECTOR"
        const val ACTION_STOP = "com.example.baixaja.ACTION_STOP_FLOATING_COLLECTOR"

        private const val CHANNEL_ID = "baixaja_collector_channel"
        private const val NOTIFICATION_ID = 4201

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        private val COLOR_SURFACE_DARK = Color.parseColor("#0F1B29")
        private val COLOR_INPUT_BG = Color.parseColor("#16263A")
        private val COLOR_ACCENT_DEEP = Color.parseColor("#1D344E")
        private val COLOR_BORDER = Color.parseColor("#2A4461")
        private val COLOR_CYAN = Color.parseColor("#22D3EE")
        private val COLOR_ON_CYAN = Color.parseColor("#05232E")
        private val COLOR_TEXT_PRIMARY = Color.parseColor("#F1F5F9")
        private val COLOR_TEXT_MUTED = Color.parseColor("#94A3B8")
        private val COLOR_SUCCESS = Color.parseColor("#34D399")
        private val COLOR_WARNING = Color.parseColor("#FBBF24")
        private val COLOR_ERROR = Color.parseColor("#F87171")

        fun canDrawOverlays(context: Context): Boolean {
            return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)
        }

        fun createOverlayPermissionIntent(context: Context): Intent {
            return Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}"),
            ).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
        }

        fun start(context: Context, expandImmediately: Boolean = false): Boolean {
            if (!canDrawOverlays(context)) return false
            val intent = Intent(context, FloatingCollectorService::class.java).apply {
                action = if (expandImmediately) ACTION_EXPAND else ACTION_START
            }
            return runCatching {
                ContextCompat.startForegroundService(context, intent)
                true
            }.getOrDefault(false)
        }

        fun stop(context: Context) {
            val intent = Intent(context, FloatingCollectorService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.stopService(intent) }
            _isRunning.value = false
        }
    }
}
