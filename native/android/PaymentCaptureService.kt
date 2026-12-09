package com.fruitpro.test.capture

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Reads payment-success UI text and stores a local candidate.
 * A system overlay offers a one-tap route back to FruitPro.
 * It never writes to the business ledger automatically.
 */
class PaymentCaptureService : AccessibilityService() {
    companion object {
        private const val PREFS = "fruitpro_payment_capture"
        private const val KEY_EVENTS = "pending_events"
        private val ALLOWED_PACKAGES = ReceiptTextParser.allowedPackages
    }

    private var windowManager: WindowManager? = null
    private var overlayView: LinearLayout? = null
    private val heartbeatHandler = Handler(Looper.getMainLooper())
    private val heartbeat = object : Runnable {
        override fun run() {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean("service_connected", true)
                .putLong("service_heartbeat_at", System.currentTimeMillis())
                .apply()
            heartbeatHandler.postDelayed(this, 5000L)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        // Re-apply the required flags at runtime. Some OEM builds restore an
        // incomplete AccessibilityServiceInfo after the service is rebound.
        try {
            val info = serviceInfo
            info.flags = info.flags or
                android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                android.accessibilityservice.AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS or
                android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            info.eventTypes = info.eventTypes or
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or
                AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED or
                AccessibilityEvent.TYPE_VIEW_SCROLLED or
                AccessibilityEvent.TYPE_VIEW_FOCUSED or
                AccessibilityEvent.TYPE_VIEW_CLICKED
            info.notificationTimeout = 100
            setServiceInfo(info)
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putInt("diag_service_flags", info.flags)
                .putInt("diag_service_event_types", info.eventTypes)
                .apply()
        } catch (e: Exception) {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putString("diag_service_config_error", e.javaClass.simpleName + ": " + (e.message ?: ""))
                .apply()
        }
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean("service_connected", true)
            .putLong("service_connected_at", System.currentTimeMillis())
            .apply()
        heartbeatHandler.removeCallbacks(heartbeat)
        heartbeatHandler.post(heartbeat)
        PaymentCaptureNotification.show(this, connected = true, enabled = captureEnabled())
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.packageName == null) return
        val sourcePackage = event.packageName.toString()
        val eventType = event.eventType
        if (sourcePackage !in ALLOWED_PACKAGES) return
        recordDiagnostic("收到应用事件", sourcePackage, eventType, null, 0, false, false)
        if (!captureEnabled()) {
            recordDiagnostic("识别已暂停", sourcePackage, eventType, null, 0, false, false)
            return
        }
        if (!ReceiptTextParser.isSupportedEventType(eventType)) {
            recordDiagnostic("收到事件但类型未监听", sourcePackage, eventType, null, 0, false, false)
            return
        }

        // Capture event-owned data immediately; AccessibilityEvent must not be
        // retained past this callback. Retry target-window reads after UI transition.
        val eventTexts = mutableListOf<String>()
        var sourcePresent = false
        try {
            event.source?.let { node ->
                sourcePresent = true
                collectText(node, eventTexts, 0)
            }
        } catch (_: Exception) { }
        event.text?.forEach { value -> value?.toString()?.takeIf { it.isNotBlank() }?.let(eventTexts::add) }
        event.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let(eventTexts::add)
        processSnapshot(sourcePackage, eventType, eventTexts, sourcePresent, 0)
    }

    private fun processSnapshot(
        sourcePackage: String,
        eventType: Int,
        baseTexts: List<String>,
        sourcePresent: Boolean,
        attempt: Int
    ) {
        // Do not rely on rootInActiveWindow alone: WeChat can dispatch a valid
        // accessibility event while the active window root is temporarily null.
        // The event source and event payload may still contain the receipt text.
        val texts = mutableListOf<String>()
        var matchedRootPackage: String? = null
        var activeRootPackage: String? = null
        texts.addAll(baseTexts)


        try {
            val activeRoot = rootInActiveWindow
            activeRootPackage = activeRoot?.packageName?.toString()
            if (activeRoot != null && activeRootPackage == sourcePackage) {
                matchedRootPackage = sourcePackage
                collectText(activeRoot, texts, 0)
            }
        } catch (_: Exception) { }

        // Always inspect interactive windows, even when event.text contains a
        // short unrelated label. Some WeChat receipt screens expose their text only
        // through the window tree, not through the event payload or active root.
        var windowCount = 0
        val windowSummary = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            try {
                windows?.forEach { window ->
                    windowCount++
                    val windowRoot = window.root
                    val windowPackage = windowRoot?.packageName?.toString()
                    windowSummary.add("type=${window.type},pkg=${windowPackage ?: "null"},root=${windowRoot != null}")
                    // Null packageName occurs on some OEM accessibility wrappers.
                    // The event itself is already allow-listed to WeChat/Alipay.
                    if (windowRoot != null && windowPackage == sourcePackage) {
                        matchedRootPackage = sourcePackage
                        collectText(windowRoot, texts, 0)
                    }
                }
            } catch (e: Exception) {
                windowSummary.add("error=${e.javaClass.simpleName}:${e.message ?: ""}")
            }
        }

        val rootPackage = matchedRootPackage
        val pageText = texts.distinct().joinToString("\\n").take(16000)
        if (pageText.isBlank()) {
            recordDiagnostic(
                if (rootPackage == null) "事件已收到，但事件源和活动窗口均无可读节点"
                else "已取得微信窗口，但窗口节点没有可读文本",
                sourcePackage, eventType, rootPackage, 0, false, false,
                "source=${sourcePresent};eventText=${baseTexts.size};activeRoot=${activeRootPackage ?: "null"};windows=${windowCount};${windowSummary.joinToString("|")};flags=${runCatching { serviceInfo.flags }.getOrDefault(-1)};configError=${getSharedPreferences(PREFS, MODE_PRIVATE).getString("diag_service_config_error", "")}"
            )
            if (attempt < 3) {
                val delays = longArrayOf(120L, 300L, 650L)
                heartbeatHandler.postDelayed({
                    processSnapshot(sourcePackage, eventType, baseTexts, sourcePresent, attempt + 1)
                }, delays[attempt])
            }
            return
        }
        val parsed = ReceiptTextParser.parse(sourcePackage, pageText)
        if (parsed == null) {
            val markerFound = ReceiptTextParser.findMarker(pageText) != null
            val amountFound = ReceiptTextParser.findAmount(pageText) != null
            if (attempt < 3) {
                val delays = longArrayOf(120L, 300L, 650L)
                heartbeatHandler.postDelayed({
                    processSnapshot(sourcePackage, eventType, baseTexts, sourcePresent, attempt + 1)
                }, delays[attempt])
                return
            }
            recordDiagnostic(
                if (!markerFound && !amountFound) "页面文本未匹配收款标记和金额"
                else if (!markerFound) "读到页面文本，但未匹配收款标记"
                else "读到收款标记，但未解析到有效金额",
                sourcePackage, eventType, rootPackage, pageText.length, markerFound, amountFound
            )
            return
        }
        val marker = parsed.marker
        val amount = parsed.amount
        recordDiagnostic("收款页面和金额均已匹配", sourcePackage, eventType, rootPackage, pageText.length, true, true)
        if (amount <= java.math.BigDecimal.ZERO) return

        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        // Accessibility emits many content-changed callbacks while one receipt remains visible.
        // Avoid hashing the whole page: clocks, animations and node order can change its hash.
        // Prefer a transaction identifier; otherwise debounce the same receipt signature.
        val now = System.currentTimeMillis()
        val receiptFingerprint = ReceiptTextParser.fingerprint(sourcePackage, parsed)
        val previousFingerprint = prefs.getString("last_receipt_fingerprint", null)
        val previousTime = prefs.getLong("last_receipt_fingerprint_time", 0L)
        val debounceMs = ReceiptTextParser.debounceWindowMs(parsed)
        if (receiptFingerprint == previousFingerprint && now - previousTime < debounceMs) {
            recordDiagnostic("同一收款页面的重复回调，已拦截", sourcePackage, eventType, rootPackage, pageText.length, true, true)
            return
        }

        prefs.edit()
            .putString("last_receipt_fingerprint", receiptFingerprint)
            .putLong("last_receipt_fingerprint_time", now)
            .apply()

        val id = UUID.randomUUID().toString()
        val source = if (sourcePackage == "com.tencent.mm") "WECHAT" else "ALIPAY"
        val eventJson = JSONObject().apply {
            put("id", id)
            put("sourceApp", source)
            put("amount", amount.toPlainString())
            put("detectedAt", now)
            put("marker", marker)
            put("status", "NEEDS_REVIEW")
            put("captureMethod", "ACCESSIBILITY")
            put("receiptFingerprint", receiptFingerprint)
        }
        synchronized(PaymentCaptureService::class.java) {
            val current = prefs.getString(KEY_EVENTS, "[]") ?: "[]"
            val array = JSONArray(current)
            array.put(eventJson)
            while (array.length() > 100) array.remove(0)
            val saved = prefs.edit().putString(KEY_EVENTS, array.toString()).commit()
            if (!saved) {
                recordDiagnostic("收款识别成功，但待核对记录写入本机失败", sourcePackage, eventType, rootPackage, pageText.length, true, true)
                return
            }
        }
        recordDiagnostic("收款记录已写入本机", sourcePackage, eventType, rootPackage, pageText.length, true, true)
        val overlayShown = showPaymentOverlay(id, if (source == "WECHAT") "微信" else "支付宝", amount.toPlainString())
        recordDiagnostic(
            if (overlayShown) "识别、保存、悬浮窗均成功" else "记录已保存，但悬浮窗未显示（检查悬浮窗权限或系统限制）",
            sourcePackage, eventType, rootPackage, pageText.length, true, true
        )
    }

    private fun recordDiagnostic(
        reason: String, sourcePackage: String, eventType: Int, rootPackage: String?,
        textLength: Int, markerFound: Boolean, amountFound: Boolean, detail: String = ""
    ) {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString("diag_reason", reason)
            .putString("diag_source_package", sourcePackage)
            .putInt("diag_event_type", eventType)
            .putString("diag_root_package", rootPackage ?: "空")
            .putInt("diag_text_length", textLength)
            .putBoolean("diag_marker_found", markerFound)
            .putBoolean("diag_amount_found", amountFound)
            .putString("diag_detail", detail)
            .putLong("diag_at", System.currentTimeMillis())
            .apply()
    }

    private fun captureEnabled(): Boolean = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean("capture_enabled", true)

    private fun showPaymentOverlay(id: String, source: String, amount: String): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
            !android.provider.Settings.canDrawOverlays(this)
        ) return false
        val wm = windowManager ?: (getSystemService(WINDOW_SERVICE) as WindowManager)
            .also { windowManager = it }
        removeOverlay()
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(14), dp(14))
            background = GradientDrawable().apply {
                setColor(0xFF102033.toInt())
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), 0xFF2DD4A0.toInt())
            }
            elevation = dp(12).toFloat()
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            text = "${source}收款已识别"
            setTextColor(0xFF62E6B5.toInt())
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
        }
        val close = TextView(this).apply {
            text = "×"
            textSize = 24f
            setTextColor(0xFFCBD5E1.toInt())
            gravity = Gravity.CENTER
            setPadding(dp(12), 0, dp(4), 0)
            setOnClickListener { removeOverlay() }
        }
        top.addView(title, LinearLayout.LayoutParams(0, dp(34), 1f))
        top.addView(close, LinearLayout.LayoutParams(dp(34), dp(34)))
        val amountText = TextView(this).apply {
            text = "¥$amount"
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 27f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(5), 0, dp(2))
        }
        val detectedTime = TextView(this).apply {
            text = "待核对 · ${android.text.format.DateFormat.format("HH:mm:ss", System.currentTimeMillis())} · 尚未入账"
            setTextColor(0xFFB9C7D8.toInt())
            textSize = 12f
            setPadding(0, dp(3), 0, 0)
        }
        val action = TextView(this).apply {
            text = "点击打开 FruitPro 记账  →"
            setTextColor(0xFFB9C7D8.toInt())
            textSize = 13f
            setPadding(0, dp(5), 0, 0)
        }
        card.addView(top)
        card.addView(amountText)
        card.addView(detectedTime)
        card.addView(action)
        card.setOnClickListener {
            getSharedPreferences(PREFS, MODE_PRIVATE)
                .edit().putString("selected_event_id", id).apply()
            val fruitProPackage = applicationContext.packageName
            val launch = packageManager.getLaunchIntentForPackage(fruitProPackage)
            if (launch != null) {
                launch.addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
                startActivity(launch)
            }
            removeOverlay()
        }
        val params = WindowManager.LayoutParams(
            dp(328),
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(72)
        }
        try {
            wm.addView(card, params)
            overlayView = card
        } catch (_: Exception) {
            overlayView = null
            return false
        }
        return true
    }

    private fun removeOverlay() {
        val view = overlayView ?: return
        try {
            windowManager?.removeView(view)
        } catch (_: Exception) {
        }
        overlayView = null
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun collectText(node: AccessibilityNodeInfo?, out: MutableList<String>, depth: Int) {
        if (node == null || depth > 18 || out.size > 500) return
        node.text?.toString()?.takeIf { it.isNotBlank() }?.let(out::add)
        node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let(out::add)
        if (Build.VERSION.SDK_INT >= 26) node.hintText?.toString()?.takeIf { it.isNotBlank() }?.let(out::add)
        if (Build.VERSION.SDK_INT >= 28) { node.paneTitle?.toString()?.takeIf { it.isNotBlank() }?.let(out::add); node.tooltipText?.toString()?.takeIf { it.isNotBlank() }?.let(out::add) }
        if (Build.VERSION.SDK_INT >= 30) node.stateDescription?.toString()?.takeIf { it.isNotBlank() }?.let(out::add)
        for (i in 0 until node.childCount) {
            collectText(node.getChild(i), out, depth + 1)
        }
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        heartbeatHandler.removeCallbacks(heartbeat)
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean("service_connected", false)
            .apply()
        PaymentCaptureNotification.show(this, connected = false, enabled = captureEnabled())
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        heartbeatHandler.removeCallbacks(heartbeat)
        removeOverlay()
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean("service_connected", false)
            .apply()
        PaymentCaptureNotification.show(this, connected = false, enabled = captureEnabled())
        super.onDestroy()
    }
}

/** Persistent notification with direct pause/resume actions. */
object PaymentCaptureNotification {
    const val ACTION_PAUSE = "com.fruitpro.test.capture.PAUSE"
    const val ACTION_RESUME = "com.fruitpro.test.capture.RESUME"
    private const val CHANNEL_ID = "fruitpro_payment_capture_status"
    private const val NOTIFICATION_ID = 7319
    private const val PREFS = "fruitpro_payment_capture"

    fun show(context: Context, connected: Boolean, enabled: Boolean) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "FruitPro 自动记账状态", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "显示收款识别服务状态和快捷控制"
                    setShowBadge(false)
                }
            )
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return

        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val contentIntent = launch?.let {
            PendingIntent.getActivity(
                context, 7318, it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
        val action = if (enabled) ACTION_PAUSE else ACTION_RESUME
        val actionTitle = if (enabled) "暂停自动记账" else "开启自动记账"
        val broadcast = PendingIntent.getBroadcast(
            context, if (enabled) 7320 else 7321,
            Intent(context, PaymentCaptureControlReceiver::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val title = when {
            !connected -> "FruitPro 自动记账未连接"
            enabled -> "FruitPro 自动记账运行中"
            else -> "FruitPro 自动记账已暂停"
        }
        val detail = when {
            !connected -> "请检查无障碍服务是否已开启"
            enabled -> "正在监听微信、支付宝收款"
            else -> "收款识别已暂停，点击可恢复"
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            Notification.Builder(context, CHANNEL_ID) else Notification.Builder(context)
        val notification = builder
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setContentTitle(title)
            .setContentText(detail)
            .setStyle(Notification.BigTextStyle().bigText(detail))
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(android.R.drawable.ic_media_pause, actionTitle, broadcast)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }
}

class PaymentCaptureControlReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val prefs = context.getSharedPreferences("fruitpro_payment_capture", Context.MODE_PRIVATE)
        val enabled = when (intent?.action) {
            PaymentCaptureNotification.ACTION_PAUSE -> false
            PaymentCaptureNotification.ACTION_RESUME -> true
            else -> return
        }
        prefs.edit().putBoolean("capture_enabled", enabled).apply()
        val connected = prefs.getBoolean("service_connected", false)
        PaymentCaptureNotification.show(context, connected, enabled)
    }
}
