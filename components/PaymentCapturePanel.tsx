import React, { useCallback, useEffect, useState } from 'react';
import { Capacitor, registerPlugin } from '@capacitor/core';

interface PaymentCandidate {
  id: string;
  sourceApp: 'WECHAT' | 'ALIPAY' | string;
  amount: string;
  detectedAt: number;
  marker: string;
  status: 'NEEDS_REVIEW' | string;
  captureMethod: 'ACCESSIBILITY' | string;
}

interface PaymentCaptureBridge {
  isAccessibilityEnabled(): Promise<{ enabled: boolean; connected?: boolean; captureEnabled?: boolean; notificationAllowed?: boolean }>;
  setCaptureEnabled(options: { enabled: boolean }): Promise<{ enabled: boolean; connected: boolean }>;
  openNotificationSettings(): Promise<void>;
  openAccessibilitySettings(): Promise<void>;
  canDrawOverlays(): Promise<{ allowed: boolean }>;
  openOverlaySettings(): Promise<void>;
  getPendingEvents(): Promise<{ events: PaymentCandidate[]; selectedEventId?: string | null }>;
  markEventLinked(options: { id: string; orderId: string }): Promise<void>;
  getDiagnostics(): Promise<{ reason: string; sourcePackage: string; eventType: number; rootPackage: string; textLength: number; markerFound: boolean; amountFound: boolean; at: number; captureEnabled: boolean; serviceConnected: boolean; detail?: string; serviceFlags?: number; serviceEventTypes?: number; serviceConfigError?: string }>;
}

const PaymentCapture = registerPlugin<PaymentCaptureBridge>('PaymentCapture');
// Only unlinked events are shown in the actionable pending list.

const PaymentCapturePanel: React.FC<{ onOpenBookkeeping: (event?: PaymentCandidate) => void }> = ({ onOpenBookkeeping }) => {
  const [native, setNative] = useState(false);
  const [enabled, setEnabled] = useState(false);
  const [serviceConnected, setServiceConnected] = useState(false);
  const [overlayAllowed, setOverlayAllowed] = useState(false);
  const [captureEnabled, setCaptureEnabled] = useState(true);
  const [notificationAllowed, setNotificationAllowed] = useState(false);
  const [events, setEvents] = useState<PaymentCandidate[]>([]);
  const [expanded, setExpanded] = useState(true);
  const [error, setError] = useState('');
  const [diagnostic, setDiagnostic] = useState<{ reason: string; sourcePackage: string; eventType: number; rootPackage: string; textLength: number; markerFound: boolean; amountFound: boolean; at: number; captureEnabled: boolean; serviceConnected: boolean; detail?: string; serviceFlags?: number; serviceEventTypes?: number; serviceConfigError?: string } | null>(null);

  const toggleCapture = async () => {
    const result = await PaymentCapture.setCaptureEnabled({ enabled: !captureEnabled });
    setCaptureEnabled(result.enabled);
    setServiceConnected(result.connected);
  };

  const refresh = useCallback(async () => {
    if (!Capacitor.isNativePlatform()) return;
    try {
      const permission = await PaymentCapture.isAccessibilityEnabled();
      const overlay = await PaymentCapture.canDrawOverlays();
      const diagnosticResult = await PaymentCapture.getDiagnostics();
      setDiagnostic(diagnosticResult);
      setEnabled(permission.enabled);
      setServiceConnected(permission.connected === true);
      setOverlayAllowed(overlay.allowed);
      setCaptureEnabled(permission.captureEnabled !== false);
      setNotificationAllowed(permission.notificationAllowed === true);
      if (permission.enabled) {
        const result = await PaymentCapture.getPendingEvents();
        setEvents((result.events || []).filter(item => item.status === 'NEEDS_REVIEW'));
        if (result.selectedEventId) {
          const selectedEvent = (result.events || []).find(item => item.id === result.selectedEventId);
          onOpenBookkeeping(selectedEvent);
        }
      }
      setError('');
    } catch {
      setError('暂时无法读取自动检测状态');
    }
  }, [onOpenBookkeeping]);

  useEffect(() => {
    setNative(Capacitor.isNativePlatform());
    if (!Capacitor.isNativePlatform()) return;
    void refresh();
    const timer = window.setInterval(() => void refresh(), 2000);
    window.addEventListener('focus', refresh);
    return () => {
      window.clearInterval(timer);
      window.removeEventListener('focus', refresh);
    };
  }, [refresh]);

  if (!native) return null;

  return (
    <div className="fixed top-3 left-3 right-3 z-[100] max-w-xl mx-auto">
      <div className="rounded-2xl border border-emerald-200 bg-white/95 shadow-xl backdrop-blur-md overflow-hidden">
        <button type="button" onClick={() => setExpanded(value => !value)} className="w-full flex items-center justify-between px-4 py-3 text-left">
          <span className="font-bold text-sm text-gray-900">FruitPro 自动收款检测</span>
          <span className={`text-xs font-bold ${enabled && serviceConnected && captureEnabled ? 'text-emerald-600' : 'text-amber-600'}`}>
            {enabled && serviceConnected ? (captureEnabled ? `后台运行中 · 待核对 ${events.length} 笔` : '自动记账已暂停') : '后台服务未连接'}
          </span>
        </button>
        {expanded && (
          <div className="px-4 pb-3 space-y-2">
            {!enabled ? (
              <>
                <p className="text-xs text-gray-600">先开启无障碍权限，FruitPro 才能识别微信和支付宝的收款成功页面。</p>
                <button type="button" onClick={() => void PaymentCapture.openAccessibilitySettings()} className="rounded-xl bg-emerald-600 px-4 py-2 text-sm font-bold text-white">开启无障碍权限</button>
              </>
            ) : !serviceConnected ? (
              <>
                <p className="text-xs text-amber-700">系统显示无障碍权限已开启，但 FruitPro 识别服务当前未连接。此时不会在后台识别；请重新关闭并开启该服务，若仍反复断开，需要检查手机的后台运行/自启动限制。</p>
                <button type="button" onClick={() => void PaymentCapture.openAccessibilitySettings()} className="rounded-xl bg-emerald-600 px-4 py-2 text-sm font-bold text-white">检查识别服务</button>
              </>
            ) : (
              <>
                <div className="flex flex-wrap items-center gap-2">
                  <button type="button" onClick={() => void toggleCapture()} className={`rounded-xl px-4 py-2 text-sm font-bold text-white ${captureEnabled ? 'bg-amber-600' : 'bg-emerald-600'}`}>
                    {captureEnabled ? '暂停自动记账' : '开启自动记账'}
                  </button>
                  {!notificationAllowed && <button type="button" onClick={() => void PaymentCapture.openNotificationSettings()} className="rounded-xl border border-amber-300 px-3 py-2 text-xs font-bold text-amber-700">允许状态通知</button>}
                  {!overlayAllowed && <button type="button" onClick={() => void PaymentCapture.openOverlaySettings()} className="rounded-xl border px-3 py-2 text-xs font-bold text-gray-700">开启悬浮窗</button>}
                </div>
                <p className="text-xs text-gray-500">{captureEnabled ? '识别服务已连接。通知栏可暂停识别；收款记录仍需你核对，不会自动入账。' : '自动收款识别已暂停，待核对记录不会删除。'}</p>
                <div className="rounded-xl border border-amber-200 bg-amber-50 p-3 space-y-1">
                  <div className="text-xs font-bold text-amber-900">识别诊断（本机）</div>
                  <div className="text-xs text-amber-900">最近结果：{diagnostic?.reason || '尚无诊断数据'}</div>
                  <div className="text-[11px] text-amber-800">来源：{diagnostic?.sourcePackage || '暂无'} · 窗口：{diagnostic?.rootPackage || '暂无'}</div>
                  <div className="text-[11px] text-amber-800">页面文本长度：{diagnostic?.textLength ?? 0} · 收款标记：{diagnostic?.markerFound ? '已匹配' : '未匹配'} · 金额：{diagnostic?.amountFound ? '已匹配' : '未匹配'}</div>
                  <div className="text-[11px] text-amber-800">最近事件：{diagnostic?.at ? new Date(diagnostic.at).toLocaleTimeString() : '尚未收到'}</div>
                  <div className="text-[10px] leading-relaxed text-amber-800 break-all">底层诊断：{diagnostic?.detail || '等待下一次微信/支付宝事件'}</div>
                  <div className="text-[10px] text-amber-800">服务配置：flags={diagnostic?.serviceFlags ?? 0} · events={diagnostic?.serviceEventTypes ?? 0} {diagnostic?.serviceConfigError ? '· 配置异常：' + diagnostic.serviceConfigError : ''}</div>
                </div>
                {events.length === 0 ? (
                  <p className="rounded-xl bg-gray-50 p-3 text-xs text-gray-500">暂时没有待核对收款。</p>
                ) : events.slice(-3).reverse().map(item => (
                  <div key={item.id} className="flex items-center justify-between rounded-xl bg-emerald-50 px-3 py-2">
                    <div>
                      <div className="text-xs font-bold text-gray-800">{item.sourceApp === 'WECHAT' ? '微信' : item.sourceApp === 'ALIPAY' ? '支付宝' : item.sourceApp}</div>
                      <div className="text-[11px] text-gray-500">{new Date(item.detectedAt).toLocaleString()}</div>
                      <div className="text-[10px] text-gray-400">识别依据：{item.marker} · 待人工核对</div>
                    </div>
                    <div className="text-base font-black tabular-nums text-emerald-700">¥{item.amount}</div>
                  </div>
                ))}
              </>
            )}
            {error && <p className="text-xs text-red-600">{error}</p>}
          </div>
        )}
      </div>
    </div>
  );
};

export default PaymentCapturePanel;
