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
        val statusPrefs = context.getSharedPreferences("fruitpro_payment_capture", 0)
        val heartbeatAt = statusPrefs.getLong("service_heartbeat_at", 0L)
        val serviceConnected = statusPrefs.getBoolean("service_connected", false) &&
            System.currentTimeMillis() - heartbeatAt < 15000L
        val captureEnabled = context.getSharedPreferences("fruitpro_payment_capture", 0)
    .getBoolean("capture_enabled", true)
val notificationAllowed = android.os.Build.VERSION.SDK_INT < 33 ||
    context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED
PaymentCaptureNotification.show(context, serviceConnected, captureEnabled)
call.resolve(JSObject().put("enabled", enabled).put("connected", serviceConnected)
    .put("captureEnabled", captureEnabled).put("notificationAllowed", notificationAllowed))
    }

    @PluginMethod
    fun setCaptureEnabled(call: PluginCall) {
        if (!call.data.has("enabled")) { call.reject("enabled is required"); return }
        val enabled = call.getBoolean("enabled") ?: false
        val prefs = context.getSharedPreferences("fruitpro_payment_capture", 0)
        prefs.edit().putBoolean("capture_enabled", enabled).apply()
        val connected = prefs.getBoolean("service_connected", false)
        PaymentCaptureNotification.show(context, connected, enabled)
        call.resolve(JSObject().put("enabled", enabled).put("connected", connected))
    }

    @PluginMethod
    fun openNotificationSettings(call: PluginCall) {
        val intent = if (android.os.Build.VERSION.SDK_INT >= 26) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName))
        }
        activity.startActivity(intent)
        call.resolve()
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
    fun getDiagnostics(call: PluginCall) {
        val prefs = context.getSharedPreferences("fruitpro_payment_capture", 0)
        val result = JSObject()
            .put("reason", prefs.getString("diag_reason", "尚未收到微信或支付宝事件"))
            .put("sourcePackage", prefs.getString("diag_source_package", ""))
            .put("eventType", prefs.getInt("diag_event_type", 0))
            .put("rootPackage", prefs.getString("diag_root_package", ""))
            .put("textLength", prefs.getInt("diag_text_length", 0))
            .put("markerFound", prefs.getBoolean("diag_marker_found", false))
            .put("amountFound", prefs.getBoolean("diag_amount_found", false))
            .put("at", prefs.getLong("diag_at", 0L))
            .put("captureEnabled", prefs.getBoolean("capture_enabled", true))
            .put("serviceConnected", prefs.getBoolean("service_connected", false))
            .put("detail", prefs.getString("diag_detail", ""))
            .put("serviceFlags", prefs.getInt("diag_service_flags", 0))
            .put("serviceEventTypes", prefs.getInt("diag_service_event_types", 0))
            .put("serviceConfigError", prefs.getString("diag_service_config_error", ""))
        call.resolve(result)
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