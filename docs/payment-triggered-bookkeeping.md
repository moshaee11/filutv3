# 收款触发式记账改造方案

分支：`feature/payment-triggered-bookkeeping`

## 目标

微信/支付宝/银行收款通知出现后，Android 手机自动识别收款信息，创建一条“待关联收款”；用户只需选择客户、订单/车次和品类，确认后写入 FruitPro。不得把一笔收款直接误当成一笔新销售。

## 已检查的 FruitPro 现状

- 项目：`moshaee11/filutv3`，Vite + React + TypeScript，已配置 Capacitor 6。
- 主数据目前保存在浏览器 `localStorage`（`FRUIT_PRO_DATA_V3`）。
- `Order` 已有 `receivedAmount`、`paymentMethod`、`mixedPayments`。
- `Repayment` 有客户、金额、日期、收款人和支付方式，但没有订单关联字段。
- `addRepayment` 目前直接减少客户汇总欠款；它不能表达“这笔钱具体冲抵了哪张订单”。
- 仓库中的 `uploadToCloud` / `downloadFromCloud` 当前是占位实现，不能视为已具备跨设备实时同步。
- 因此，Android 收款手机与固定 iPad 之间要可靠共享数据，必须先建立真正的共享 API/数据库；不能只靠各设备自己的 localStorage。

## 目标流程

1. Android `NotificationListenerService` 监听支付 App 通知。
2. 解析金额、渠道、通知时间、通知来源和可见的付款人/交易标识。
3. 生成待关联收款事件；保留原始通知摘要用于人工核对，不上传无关通知。
4. 根据金额、时间、客户和未结订单推荐匹配项，但不自动最终入账。
5. 用户在手机悬浮确认页或 FruitPro 页面选择客户、订单/历史欠款、车次/品类（需要时）。
6. 后端以外部交易标识做幂等去重，确认后写入收款流水并更新订单已收款/客户欠款。
7. iPad 实时显示已确认收款及未关联收款；每日列出漏关联、重复、金额不一致和未处理事件。

## 关键数据规则

- 收款流水与销售订单分离：收款不是新订单。
- 支持一笔收款冲抵多张订单，也支持一张订单分多次收款。
- 订单当场收款应更新对应订单的已收款金额；历史欠款回款应生成还款记录，并允许分配到订单。
- 未匹配的收款只进入“待关联”，不得直接改变欠款。
- 以渠道 + 交易流水号优先去重；若通知没有流水号，使用渠道、金额、通知时间窗口和通知内容生成候选指纹，并保留人工复核，不能仅凭同金额永久合并。
- 通知缺失、权限被关闭、系统杀后台都必须在应用内显示监听状态；不得把“没有通知”当作“没有收款”。
- 金额以分为单位存储；所有写入必须记录来源、创建时间、确认人和修改历史。

## 建议数据结构（后端）

`payment_events`
- id
- source_app (WECHAT / ALIPAY / BANK / OTHER)
- external_transaction_id (nullable)
- dedupe_key
- amount_fen
- occurred_at
- payer_label (nullable)
- raw_notice_summary
- status (PENDING / CONFIRMED / IGNORED / NEEDS_REVIEW)
- created_at / confirmed_at

`payment_allocations`
- id
- payment_event_id
- order_id (nullable)
- customer_id
- amount_fen
- allocation_type (ORDER_PAYMENT / DEBT_REPAYMENT / UNALLOCATED)
- created_at

一条 payment_event 可以拆分为多条 allocation；分配金额总和不得超过收款金额。订单的已收款金额由有效分配汇总计算或在事务中同步更新，不能两套口径各自漂移。

## 实施顺序

### Phase 1：先验证 Android 通知捕获
- 用现成 Android 通知监听技术做只读验证。
- 在真实手机上测试微信收款、微信转账、支付宝收款/转账、银行到账通知。
- 记录各渠道实际通知是否出现、金额/付款人字段是否可读、重复通知情况和后台保活表现。
- 此阶段不改生产账本、不自动入账。

### Phase 2：共享数据服务
- 为 FruitPro 建立有鉴权的 API 和数据库。
- 增加待关联收款、收款分配、交易幂等、审计日志。
- 让 iPad 与 Android 都读取同一份服务端数据。
- 保留现有 JSON 导入导出作为备份，不直接迁移或覆盖用户现有数据。

### Phase 3：Android 助手与 FruitPro 联动
- Android 原生监听服务接入 API。
- 收款后弹出关联界面，显示自动识别金额。
- 支持关联已有订单、历史欠款、拆分分配、忽略/稍后处理。
- 确认后 iPad 和 FruitPro 同步刷新。

### Phase 4：漏账核对
- 监听健康状态、待关联列表、长时间未处理提醒。
- 每日对照支付事件、订单收款和还款流水。
- 输出差异清单，不自动修改存在争议的账目。

## 验收标准

- 同一笔通知重复推送不会重复入账。
- 同金额的两笔真实交易不会被错误合并。
- 收款金额必须与原通知一致，用户无需二次输入。
- 未关联事件不会修改客户欠款。
- 一笔收款可以分配给多张订单；多笔收款可以归到同一订单。
- 手机和 iPad 显示同一份数据。
- 断网/服务不可用时事件保留在本机待重试，恢复后不重复提交。
- 每笔自动识别都有来源和人工确认记录。

## 重要限制

Android 通知监听只能读取系统实际发出的通知。部分扫码收款、静默到账、通知关闭或厂商后台限制的场景可能没有可读通知。无障碍/屏幕读取作为可选兜底，需要单独评估权限、稳定性和隐私风险；不能承诺所有微信、支付宝、银行交易 100% 自动捕获。
