import fs from 'node:fs';
import path from 'node:path';

const root = process.cwd();
const androidRoot = path.join(root, 'android');
if (!fs.existsSync(androidRoot)) {
  throw new Error('android/ not found. Run npx cap add android first.');
}

const javaRoot = path.join(androidRoot, 'app/src/main/java/com/fruitpro/app');
const captureRoot = path.join(javaRoot, 'capture');
fs.mkdirSync(captureRoot, { recursive: true });
fs.copyFileSync(path.join(root, 'native/android/PaymentCaptureService.kt'), path.join(captureRoot, 'PaymentCaptureService.kt'));
fs.copyFileSync(path.join(root, 'native/android/PaymentCapturePlugin.kt'), path.join(captureRoot, 'PaymentCapturePlugin.kt'));

const xmlRoot = path.join(androidRoot, 'app/src/main/res/xml');
fs.mkdirSync(xmlRoot, { recursive: true });
fs.copyFileSync(path.join(root, 'native/android/res/xml/payment_capture_accessibility.xml'), path.join(xmlRoot, 'payment_capture_accessibility.xml'));

const manifestPath = path.join(androidRoot, 'app/src/main/AndroidManifest.xml');
let manifest = fs.readFileSync(manifestPath, 'utf8');
if (!manifest.includes('com.fruitpro.app.capture.PaymentCaptureService')) {
  const service = `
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
`;
  manifest = manifest.replace('</application>', `${service}    </application>`);
  fs.writeFileSync(manifestPath, manifest);
}

const valuesRoot = path.join(androidRoot, 'app/src/main/res/values');
const stringsPath = path.join(valuesRoot, 'strings.xml');
let strings = fs.readFileSync(stringsPath, 'utf8');
if (!strings.includes('payment_capture_accessibility_label')) {
  strings = strings.replace('</resources>', `    <string name="payment_capture_accessibility_label">FruitPro 收款识别</string>
    <string name="payment_capture_accessibility_description">仅在微信和支付宝页面识别可能的收款成功信息，生成本机待核对记录；不会自动修改账本。</string>
</resources>`);
  fs.writeFileSync(stringsPath, strings);
}

function walk(dir) {
  return fs.readdirSync(dir, { withFileTypes: true }).flatMap(entry => {
    const full = path.join(dir, entry.name);
    return entry.isDirectory() ? walk(full) : [full];
  });
}
const sourceRoot = path.join(androidRoot, 'app/src/main/java');
const mainActivity = walk(sourceRoot).find(file => /MainActivity\\.(kt|java)$/.test(file));
if (!mainActivity) throw new Error('MainActivity.kt or MainActivity.java not found in generated Capacitor project');

let activity = fs.readFileSync(mainActivity, 'utf8');
if (!activity.includes('PaymentCapturePlugin')) {
  if (mainActivity.endsWith('.java')) {
    activity = activity.replace(
      /import com\\.getcapacitor\\.BridgeActivity;/,
      'import com.getcapacitor.BridgeActivity;\\nimport com.fruitpro.app.capture.PaymentCapturePlugin;'
    );
    activity = activity.replace(
      /public class MainActivity extends BridgeActivity\\s*\\{/,
      'public class MainActivity extends BridgeActivity {\\n    @Override\\n    public void onCreate(android.os.Bundle savedInstanceState) {\\n        registerPlugin(PaymentCapturePlugin.class);\\n        super.onCreate(savedInstanceState);\\n    }'
    );
  } else {
    activity = activity.replace(
      /import com\\.getcapacitor\\.BridgeActivity/,
      'import com.getcapacitor.BridgeActivity\\nimport com.fruitpro.app.capture.PaymentCapturePlugin'
    );
    activity = activity.replace(
      /class MainActivity : BridgeActivity\\(\\)\\s*\\{/,
      'class MainActivity : BridgeActivity() {\\n    override fun onCreate(savedInstanceState: android.os.Bundle?) {\\n        registerPlugin(PaymentCapturePlugin::class.java)\\n        super.onCreate(savedInstanceState)\\n    }'
    );
  }
  if (!activity.includes('PaymentCapturePlugin')) {
    throw new Error('Could not safely register PaymentCapturePlugin in ' + mainActivity);
  }
  fs.writeFileSync(mainActivity, activity);
}
console.log('FruitPro Android accessibility capture sources integrated.');
