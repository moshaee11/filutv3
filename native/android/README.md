# Android 收款识别原型（第一阶段）

当前仓库还没有生成 Capacitor 的 `android/` 原生工程，因此这些文件先作为原生工程模板保存，**尚未集成进可安装 APK**。

## 原型做什么

- 只监听微信（`com.tencent.mm`）和支付宝（`com.eg.android.AlipayGphone`）的窗口状态/内容变化。
- 仅在页面文字同时出现明确的入账方向标记（如“收款成功”“收到转账”）和人民币金额时，生成本机候选事件。
- 仅保存金额、来源、时间、命中标记和待复核状态；不保存整页文本，不上传屏幕内容。
- 事件状态固定为 `NEEDS_REVIEW`，不自动修改订单、客户欠款或正式账本。

## 当前限制

这是用于真机验证的规则原型，不代表已达到咔皮的识别能力。微信/支付宝不同页面、版本、语言和机型可能暴露不同的无障碍节点；“收款成功”等文字也可能出现在聊天内容中，因此候选事件必须人工核对。当前原型尚未处理支付方向的全部边界、商户收款码通知、银行 App、无障碍窗口不可读取、后台保活及重复交易流水号。

## 集成步骤（下一步工程工作）

1. 在项目根目录执行 `npx cap add android`，生成 Capacitor Android 工程。
2. 将本目录 Kotlin 服务复制到 Android app 对应 package，将 XML 放入 `res/xml`。
3. 在 AndroidManifest.xml 注册 `PaymentCaptureService`，并添加服务描述字符串。
4. 增加 Capacitor 插件桥接：读取本机待复核事件、打开无障碍设置、查询服务启用状态。
5. 增加 Android 构建工作流，生成 debug APK 并在真实手机上验证。
6. 只有通过真实页面样本测试后，才接入弹窗与共享账本 API。

## 权限与隐私

用户必须自行在系统设置中显式启用无障碍服务。服务只对列出的支付应用处理窗口事件；不要将无关聊天文本、密码、验证码或完整屏幕内容写入日志或服务器。

构建环境修正：CI 显式安装 platform-tools、Android 35 平台和 Build Tools 35.0.0，避免旧版 `tools` SDK 包不存在导致初始化失败。


CI 更新：Android SDK 安装参数已改为逐行传入独立 package，并使用 latest cmdline-tools，避免 sdkmanager 把逗号分隔值识别成单一不存在的包名。

CI 已改为在 runner 上直接调用 sdkmanager，并逐个传入 Android SDK package，绕过 setup-android action 的 packages 参数解析问题。

集成脚本现已兼容 Capacitor 生成的 MainActivity.java 与 MainActivity.kt；本轮 CI 曾因只查找 Kotlin 文件而中断，修复后重新构建验证。


## 后台状态通知与暂停控制（当前实现）

- 无障碍服务连接后发布一条持续通知，显示“运行中 / 已暂停 / 未连接”。
- 通知操作按钮可暂停或恢复候选收款识别；暂停不会删除已经捕获的待核对事件。
- Android 13+ 需要允许 FruitPro 发送通知；可从应用内状态面板进入系统通知设置。
- 服务每 5 秒更新一次本机心跳，应用内状态页以 15 秒有效期判断服务是否仍连接，避免只根据系统权限开关误报。
- 这条通知由已连接的 AccessibilityService 发布，不等同于 Android 前台服务。手机厂商的后台策略和系统服务重启行为仍需在真实设备验证。
- 同一个 paymentCaptureEventId 在订单写入入口同步拦截；被拦截时结算页不得显示开单成功。相同渠道、相同金额的短时间订单仍需用户确认，不能直接当成重复交易。
