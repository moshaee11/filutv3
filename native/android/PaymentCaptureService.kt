package com.fruitpro.test.capture

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Read-only first-stage prototype.
 * It never writes to FruitPro's ledger. Candidate events are stored locally
 * for review by the app; false positives must be expected until device tests.
 */
class PaymentCaptureService : AccessibilityService() {
    companion object {
        private const val PREFS = "fruitpro_payment_capture"
        private const val KEY_EVENTS = "pending_events"
        private val ALLOWED_PACKAGES = setOf(
            "com.tencent.mm",                 // WeChat
            "com.eg.android.AlipayGphone"     // Alipay
        )
        private val INCOMING_MARKERS = listOf(
            "收款成功", "收款到账", "收到转账", "你收到了", "已收款", "到账金额"
        )
        private val AMOUNT_REGEX = Regex("(?:¥|￥|CNY\\s*)\\s*([0-9,]+(?:\\.[0-9]{1,2})?)")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.packageName == null) return
        val packageName = event.packageName.toString()
        if (packageName !in ALLOWED_PACKAGES) return
        if (event.eventType !in setOf(
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
            )) return

        val root = rootInActiveWindow ?: return
        val texts = mutableListOf<String>()
        collectText(root, texts, 0)
        val pageText = texts.joinToString("\n").take(12000)
        val marker = INCOMING_MARKERS.firstOrNull { pageText.contains(it) } ?: return
        val amountMatch = AMOUNT_REGEX.find(pageText) ?: return
        val amount = amountMatch.groupValues[1].replace(",", "").toBigDecimalOrNull() ?: return
        if (amount <= java.math.BigDecimal.ZERO) return

        // Throttle identical UI events from repeated accessibility callbacks.
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val fingerprint = "$packageName|$marker|$amount"
        val now = System.currentTimeMillis()
        val previousFingerprint = prefs.getString("last_fingerprint", null)
        val previousTime = prefs.getLong("last_fingerprint_time", 0L)
        if (fingerprint == previousFingerprint && now - previousTime < TimeUnit.SECONDS.toMillis(12)) return
        prefs.edit()
            .putString("last_fingerprint", fingerprint)
            .putLong("last_fingerprint_time", now)
            .apply()

        val eventJson = JSONObject().apply {
            put("id", UUID.randomUUID().toString())
            put("sourceApp", if (packageName == "com.tencent.mm") "WECHAT" else "ALIPAY")
            put("amount", amount.toPlainString())
            put("detectedAt", now)
            put("marker", marker)
            put("status", "NEEDS_REVIEW")
            put("captureMethod", "ACCESSIBILITY")
        }
        synchronized(PaymentCaptureService::class.java) {
            val current = prefs.getString(KEY_EVENTS, "[]") ?: "[]"
            val array = org.json.JSONArray(current)
            array.put(eventJson)
            // Keep a bounded local queue; no screen text is persisted.
            while (array.length() > 100) array.remove(0)
            prefs.edit().putString(KEY_EVENTS, array.toString()).apply()
        }
    }

    private fun collectText(node: AccessibilityNodeInfo?, out: MutableList<String>, depth: Int) {
        if (node == null || depth > 18 || out.size > 500) return
        node.text?.toString()?.takeIf { it.isNotBlank() }?.let(out::add)
        node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let(out::add)
        for (i in 0 until node.childCount) collectText(node.getChild(i), out, depth + 1)
    }

    override fun onInterrupt() = Unit
}
