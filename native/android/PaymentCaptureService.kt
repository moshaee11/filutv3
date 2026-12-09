package com.fruitpro.test.capture

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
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
        private val ALLOWED_PACKAGES = setOf("com.tencent.mm", "com.eg.android.AlipayGphone")
        private val INCOMING_MARKERS = listOf("收款成功", "收款到账", "收到转账", "你收到了", "已收款", "到账金额")
        private val AMOUNT_REGEX = Regex("(?:¥|￥|CNY\\s*)\\s*([0-9,]+(?:\\.[0-9]{1,2})?)")
    }

    private var windowManager: WindowManager? = null
    private var overlayView: LinearLayout? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean("service_connected", true)
            .putLong("service_connected_at", System.currentTimeMillis())
            .apply()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.packageName == null) return
        val sourcePackage = event.packageName.toString()
        if (sourcePackage !in ALLOWED_PACKAGES) return
        if (event.eventType !in setOf(
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
            )
        ) return

        val root = rootInActiveWindow ?: return
        val texts = mutableListOf<String>()
        collectText(root, texts, 0)
        val pageText = texts.joinToString("\n").take(12000)
        val marker = INCOMING_MARKERS.firstOrNull { pageText.contains(it) } ?: return
        val amount = AMOUNT_REGEX.find(pageText)?.groupValues?.get(1)
            ?.replace(",", "")?.toBigDecimalOrNull() ?: return
        if (amount <= java.math.BigDecimal.ZERO) return

        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        // Accessibility emits many content-changed callbacks while one receipt remains visible.
        // Avoid hashing the whole page: clocks, animations and node order can change its hash.
        // Prefer a transaction identifier; otherwise debounce the same receipt signature.
        val transactionId = Regex("(?:交易单号|交易号|流水号)\\s*[:：]?\\s*([A-Za-z0-9-]{8,})")
            .find(pageText)?.groupValues?.get(1)
        val receiptFingerprint = if (!transactionId.isNullOrBlank()) {
            "$sourcePackage|$transactionId"
        } else {
            "$sourcePackage|$marker|${amount.stripTrailingZeros().toPlainString()}"
        }
        val now = System.currentTimeMillis()
        val previousFingerprint = prefs.getString("last_receipt_fingerprint", null)
        val previousTime = prefs.getLong("last_receipt_fingerprint_time", 0L)
        if (receiptFingerprint == previousFingerprint && now - previousTime < 30000L) return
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
            prefs.edit().putString(KEY_EVENTS, array.toString()).apply()
        }
        showPaymentOverlay(id, if (source == "WECHAT") "微信" else "支付宝", amount.toPlainString())
    }

    private fun showPaymentOverlay(id: String, source: String, amount: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
            !android.provider.Settings.canDrawOverlays(this)
        ) return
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
        }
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
        for (i in 0 until node.childCount) {
            collectText(node.getChild(i), out, depth + 1)
        }
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean("service_connected", false)
            .apply()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        removeOverlay()
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean("service_connected", false)
            .apply()
        super.onDestroy()
    }
}