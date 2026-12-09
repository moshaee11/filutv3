package com.fruitpro.test.capture

import android.content.Intent
import android.provider.Settings
import android.text.TextUtils
import com.getcapacitor.JSArray
import com.getcapacitor.JSObject
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.CapacitorPlugin
import org.json.JSONArray

@CapacitorPlugin(name = "PaymentCapture")
class PaymentCapturePlugin : Plugin() {
    @PluginMethod
    fun openAccessibilitySettings(call: PluginCall) {
        activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        call.resolve()
    }

    @PluginMethod
    fun isAccessibilityEnabled(call: PluginCall) {
        val expected = "${context.packageName}/${PaymentCaptureService::class.java.name}"
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        )?.split(':')?.any { TextUtils.equals(it, expected) } == true
        call.resolve(JSObject().put("enabled", enabled))
    }

    @PluginMethod
    fun getPendingEvents(call: PluginCall) {
        val raw = context.getSharedPreferences("fruitpro_payment_capture", 0)
            .getString("pending_events", "[]") ?: "[]"
        val stored = JSONArray(raw)
        val events = JSArray()
        for (i in 0 until stored.length()) {
            events.put(JSObject(stored.getJSONObject(i).toString()))
        }
        call.resolve(JSObject().put("events", events))
    }

    @PluginMethod
    fun acknowledgeEvent(call: PluginCall) {
        val id = call.getString("id")
        if (id.isNullOrBlank()) {
            call.reject("id is required")
            return
        }
        val prefs = context.getSharedPreferences("fruitpro_payment_capture", 0)
        val stored = JSONArray(prefs.getString("pending_events", "[]") ?: "[]")
        val remaining = JSONArray()
        for (i in 0 until stored.length()) {
            val item = stored.getJSONObject(i)
            if (item.optString("id") != id) remaining.put(item)
        }
        prefs.edit().putString("pending_events", remaining.toString()).apply()
        call.resolve()
    }
}
