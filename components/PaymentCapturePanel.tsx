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
  isAccessibilityEnabled(): Promise<{ enabled: boolean; connected?: boolean }>;
  openAccessibilitySettings(): Promise<void>;
  canDrawOverlays(): Promise<{ allowed: boolean }>;
  openOverlaySettings(): Promise<void>;
  getPendingEvents(): Promise<{ events: PaymentCandidate[]; selectedEventId?: string | null }>;
  markEventLinked(options: { id: string; orderId: string }): Promise<void>;
}

const PaymentCapture = registerPlugin<PaymentCaptureBridge>('PaymentCapture');
// Only unlinked events are shown in the actionable pending list.

const PaymentCapturePanel: React.FC<{ onOpenBookkeeping: (event?: PaymentCandidate) => void }> = ({ onOpenBookkeeping }) => {
  const [native, setNative] = useState(false);
  const [enabled, setEnabled] = useState(false);
  const [serviceConnected, setServiceConnected] = useState(false);
  const [overlayAllowed, setOverlayAllowed] = useState(false);
  const [events, setEvents] = useState<PaymentCandidate[]>([]);
  const [expanded, setExpanded] = useState(true);
  const [error, setError] = useState('');

  const refresh = useCallback(async () => {
    if (!Capacitor.isNativePlatform()) return;
    try {
      const permission = await PaymentCapture.isAccessibilityEnabled();
      const overlay = await PaymentCapture.canDrawOverlays();
      setEnabled(permission.enabled);
      setServiceConnected(permission.connected === true);
      setOverlayAllowed(overlay.allowed);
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
          <span className={`text-xs font-bold ${enabled && overlayAllowed ? 'text-emerald-600' : 'text-amber-600'}`}>
            {enabled && overlayAllowed ? `后台已连接 · 待核对 ${events.length} 笔` : '还差一步权限设置'}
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
            ) : !overlayAllowed ? (
              <>
                <p className="text-xs text-gray-600">识别已经开启。再允许 FruitPro“显示在其他应用上层”，收款成功时就能在微信等界面弹出悬浮记账卡片。</p>
                <button type="button" onClick={() => void PaymentCapture.openOverlaySettings()} className="rounded-xl bg-emerald-600 px-4 py-2 text-sm font-bold text-white">开启悬浮窗权限</button>
              </>
            ) : (
              <>
                <p className="text-xs text-gray-500">已启用跨应用悬浮提醒。识别到收款后会弹出卡片；点击卡片将返回 FruitPro 开单，记录仍需你确认，不会自动入账。</p>
                {events.length === 0 ? (
                  <p className="rounded-xl bg-gray-50 p-3 text-xs text-gray-500">暂时没有待核对收款。</p>
                ) : events.slice(-3).reverse().map(item => (
                  <div key={item.id} className="flex items-center justify-between rounded-xl bg-emerald-50 px-3 py-2">
                    <div>
                      <div className="text-xs font-bold text-gray-800">{item.sourceApp === 'WECHAT' ? '微信' : item.sourceApp === 'ALIPAY' ? '支付宝' : item.sourceApp}</div>
                      <div className="text-[11px] text-gray-500">{new Date(item.detectedAt).toLocaleTimeString()}</div>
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
