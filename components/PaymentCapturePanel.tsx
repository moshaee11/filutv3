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
  isAccessibilityEnabled(): Promise<{ enabled: boolean }>;
  openAccessibilitySettings(): Promise<void>;
  getPendingEvents(): Promise<{ events: PaymentCandidate[] }>;
}

const PaymentCapture = registerPlugin<PaymentCaptureBridge>('PaymentCapture');

const PaymentCapturePanel: React.FC = () => {
  const [native, setNative] = useState(false);
  const [enabled, setEnabled] = useState(false);
  const [events, setEvents] = useState<PaymentCandidate[]>([]);
  const [expanded, setExpanded] = useState(true);
  const [error, setError] = useState('');

  const refresh = useCallback(async () => {
    if (!Capacitor.isNativePlatform()) return;
    try {
      const permission = await PaymentCapture.isAccessibilityEnabled();
      setEnabled(permission.enabled);
      if (permission.enabled) {
        const result = await PaymentCapture.getPendingEvents();
        setEvents(result.events || []);
      }
      setError('');
    } catch (e) {
      setError('暂时无法读取自动检测状态');
    }
  }, []);

  useEffect(() => {
    const isNative = Capacitor.isNativePlatform();
    setNative(isNative);
    if (!isNative) return;
    void refresh();
    const timer = window.setInterval(() => void refresh(), 4000);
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
        <button
          type="button"
          onClick={() => setExpanded(value => !value)}
          className="w-full flex items-center justify-between px-4 py-3 text-left"
        >
          <span className="font-bold text-sm text-gray-900">FruitPro 自动收款检测</span>
          <span className={`text-xs font-bold ${enabled ? 'text-emerald-600' : 'text-amber-600'}`}>
            {enabled ? `已开启 · 待核对 ${events.length} 笔` : '尚未开启权限'}
          </span>
        </button>
        {expanded && (
          <div className="px-4 pb-3 space-y-2">
            {!enabled ? (
              <>
                <p className="text-xs text-gray-600">开启 Android 无障碍权限后，原型会尝试识别微信和支付宝的收款成功页面。</p>
                <button
                  type="button"
                  onClick={() => void PaymentCapture.openAccessibilitySettings()}
                  className="rounded-xl bg-emerald-600 px-4 py-2 text-sm font-bold text-white"
                >
                  打开无障碍设置
                </button>
              </>
            ) : (
              <>
                <p className="text-xs text-gray-500">以下是本机识别到的候选记录，仅供测试，尚未写入正式账本。</p>
                {events.length === 0 ? (
                  <p className="rounded-xl bg-gray-50 p-3 text-xs text-gray-500">暂时没有候选收款。可在微信或支付宝中完成一笔真实测试收款后返回查看。</p>
                ) : events.slice(-4).reverse().map(item => (
                  <div key={item.id} className="flex items-center justify-between rounded-xl bg-emerald-50 px-3 py-2">
                    <div>
                      <div className="text-xs font-bold text-gray-800">{item.sourceApp === 'WECHAT' ? '微信' : item.sourceApp === 'ALIPAY' ? '支付宝' : item.sourceApp}</div>
                      <div className="text-[11px] text-gray-500">{item.marker} · {new Date(item.detectedAt).toLocaleTimeString()}</div>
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
