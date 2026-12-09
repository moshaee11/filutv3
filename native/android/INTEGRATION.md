# Android 原生模块集成说明

本目录当前保存无障碍识别服务与 Capacitor 桥接源码。仓库目前没有提交生成后的 `android/` 工程，所以**尚未完成 APK 集成或编译**。

## AndroidManifest.xml 注册

在 `<application>` 内增加：

```xml
<service
    android:name="com.fruitpro.app.capture.PaymentCaptureService"
    android:label="@string/payment_capture_accessibility_label"
    android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE"
    android:exported="true">
    <intent-filter>
        <action android:name="android.accessibilityservice.AccessibilityService" />
    </intent-filter>
    <meta-data
        android:name="android.accessibilityservice"
        android:resource="@xml/payment_capture_accessibility" />
</service>
```

## strings.xml

在 `res/values/strings.xml` 增加：

```xml
<string name="payment_capture_accessibility_label">FruitPro 收款识别</string>
<string name="payment_capture_accessibility_description">仅在微信和支付宝页面识别可能的收款成功信息，生成本机待核对记录；不会自动修改账本。</string>
```

## Capacitor 注册

将 `PaymentCapturePlugin.kt` 放在生成工程的 `app/src/main/java/com/fruitpro/app/capture/`。在 `MainActivity` 中注册：

```kotlin
class MainActivity : BridgeActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        registerPlugin(PaymentCapturePlugin::class.java)
        super.onCreate(savedInstanceState)
    }
}
```

具体导入路径和注册位置需以生成的 Capacitor 6 工程为准。

## JS 侧调用约定

注册完成后，前端可通过 Capacitor 插件调用以下方法：

- `isAccessibilityEnabled()` → `{ enabled: boolean }`
- `openAccessibilitySettings()` → 打开 Android 无障碍设置
- `getPendingEvents()` → `{ events: [{ id, sourceApp, amount, detectedAt, marker, status, captureMethod }] }`
- `acknowledgeEvent({ id })` → 用户处理完候选记录后从本机队列移除

候选事件只能在用户确认或明确忽略后 acknowledge；不能在读取时直接清空，避免弹窗未显示导致丢失。

## 当前待完成

- 自动生成/提交 Capacitor Android 工程并注册服务。
- 增加前端权限状态页和待核对收款列表。
- 构建 APK 并做微信、支付宝真机测试。
- 当前规则只识别部分“明确入账”文字与金额，未通过真机验证前不得作为正式记账依据。
