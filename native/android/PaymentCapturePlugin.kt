package com.fruitpro.test.capture

import android.content.Intent
import android.net.Uri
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
        val serviceConnected = context.getSharedPreferences("fruitpro_payment_capture", 0)
            .getBoolean("service_connected", false)
        call.resolve(JSObject().put("enabled", enabled).put("connected", serviceConnected))
    }

    @PluginMethod
    fun canDrawOverlays(call: PluginCall) {
        val allowed = android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.M ||
            Settings.canDrawOverlays(context)
        call.resolve(JSObject().put("allowed", allowed))
    }

    @PluginMethod
    fun openOverlaySettings(call: PluginCall) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            )
            activity.startActivity(intent)
        }
        call.resolve()
    }

    @PluginMethod
    fun getPendingEvents(call: PluginCall) {
        val prefs = context.getSharedPreferences("fruitpro_payment_capture", 0)
        val stored = JSONArray(prefs.getString("pending_events", "[]") ?: "[]")
        val events = JSArray()
        for (i in 0 until stored.length()) {
            events.put(JSObject(stored.getJSONObject(i).toString()))
        }
        val selectedId = prefs.getString("selected_event_id", null)
        prefs.edit().remove("selected_event_id").apply()
        call.resolve(JSObject().put("events", events).put("selectedEventId", selectedId))
    }

    // Keep the raw recognition event for audit; linking must not delete it.
    @PluginMethod
    fun markEventLinked(call: PluginCall) {
        updateEventStatus(call, "LINKED")
    }

    @PluginMethod
    fun markEventIgnored(call: PluginCall) {
        updateEventStatus(call, "IGNORED")
    }

    private fun updateEventStatus(call: PluginCall, status: String) {
        val id = call.getString("id")
        if (id.isNullOrBlank()) {
            call.reject("id is required")
            return
        }
        val prefs = context.getSharedPreferences("fruitpro_payment_capture", 0)
        val stored = JSONArray(prefs.getString("pending_events", "[]") ?: "[]")
        val updated = JSONArray()
        var found = false
        for (i in 0 until stored.length()) {
            val item = stored.getJSONObject(i)
            if (item.optString("id") == id) {
                item.put("status", status)
                item.put("updatedAt", System.currentTimeMillis())
                call.getString("orderId")?.takeIf { it.isNotBlank() }?.let {
                    item.put("linkedOrderId", it)
                }
                found = true
            }
            updated.put(item)
        }
        if (!found) {
            call.reject("payment event not found")
            return
        }
        prefs.edit().putString("pending_events", updated.toString()).apply()
        call.resolve()
    }
}