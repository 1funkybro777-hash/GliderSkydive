import React, { useState } from 'react';
import { Download, Smartphone, WifiOff, X } from 'lucide-react';
import { usePWAInstall } from '../hooks/usePWAInstall';
import { useOnlineStatus } from '../hooks/useOnlineStatus';

interface PWAInstallButtonProps {
  compact?: boolean;
  onShowAndroidGuide?: () => void;
}

export const PWAInstallButton: React.FC<PWAInstallButtonProps> = ({
  compact = false,
  onShowAndroidGuide,
}) => {
  const { isInstallable, isInstalled, isIOS, isAndroid, install } = usePWAInstall();
  const [showIOSGuide, setShowIOSGuide] = useState(false);

  if (isInstalled) {
    return null;
  }

  if (isInstallable) {
    return (
      <button
        type="button"
        onClick={install}
        className={`inline-flex items-center justify-center gap-2 rounded-full bg-[#5242D6] font-medium text-white transition-colors hover:bg-[#4636C4] active:scale-[0.98] whitespace-nowrap shrink-0 ${
          compact ? 'min-h-[38px] px-3.5 py-1.5 text-xs' : 'min-h-[42px] px-4 py-2 text-sm'
        }`}
      >
        <Download className="h-4 w-4 shrink-0" />
        <span>Install</span>
      </button>
    );
  }

  if (isIOS) {
    return (
      <>
        <button
          type="button"
          onClick={() => setShowIOSGuide(true)}
          className="inline-flex min-h-[38px] items-center justify-center gap-2 rounded-full border border-[#E5E3F1] bg-white px-3.5 py-1.5 text-xs font-medium text-[#1A1829] hover:bg-[#F3F1FC] whitespace-nowrap shrink-0"
        >
          <Smartphone className="h-4 w-4 shrink-0 text-[#5242D6]" />
          <span>Add to Home</span>
        </button>

        {showIOSGuide && (
          <div className="fixed inset-0 z-50 flex items-end justify-center bg-black/35 p-4 backdrop-blur-sm sm:items-center">
            <div className="w-full max-w-sm rounded-3xl bg-white p-6 shadow-xl">
              <div className="flex items-start justify-between gap-4">
                <h3 className="font-display text-lg font-semibold text-[#1A1829]">
                  Install on iPhone or iPad
                </h3>
                <button
                  type="button"
                  onClick={() => setShowIOSGuide(false)}
                  className="flex h-9 w-9 items-center justify-center rounded-full bg-[#F3F1FC] text-[#5242D6]"
                  aria-label="Close guide"
                >
                  <X className="h-4 w-4" />
                </button>
              </div>
              <ol className="mt-4 space-y-2.5 text-sm leading-relaxed text-[#646179]">
                <li>1. Tap the Share button in Safari.</li>
                <li>2. Scroll down and tap Add to Home Screen.</li>
              </ol>
              <button
                type="button"
                onClick={() => setShowIOSGuide(false)}
                className="mt-5 min-h-[44px] w-full rounded-2xl bg-[#5242D6] text-sm font-semibold text-white"
              >
                Done
              </button>
            </div>
          </div>
        )}
      </>
    );
  }

  if (isAndroid && onShowAndroidGuide) {
    return (
      <button
        type="button"
        onClick={onShowAndroidGuide}
        className="inline-flex min-h-[38px] items-center justify-center gap-1.5 rounded-full border border-[#E5E3F1] bg-white px-3 text-xs font-medium text-[#1A1829] hover:bg-[#F3F1FC] whitespace-nowrap shrink-0"
      >
        <Smartphone className="h-3.5 w-3.5 text-[#5242D6]" />
        <span>APK</span>
      </button>
    );
  }

  return null;
};

export const OfflineIndicator: React.FC = () => {
  const isOnline = useOnlineStatus();
  if (isOnline) return null;

  return (
    <div
      role="status"
      className="fixed bottom-5 left-4 right-4 z-50 mx-auto flex max-w-sm items-center gap-2.5 rounded-2xl border border-amber-300 bg-amber-50 px-4 py-2.5 text-xs font-medium text-amber-900 shadow-lg"
    >
      <WifiOff className="h-4 w-4 shrink-0 text-amber-600" />
      <span>Offline mode — reconnect for Gemini Live voice.</span>
    </div>
  );
};
