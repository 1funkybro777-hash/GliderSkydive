import React, { useEffect, useRef, useState } from 'react';
import {
  Accessibility,
  ArrowLeft,
  ArrowUpRight,
  Check,
  ChevronDown,
  ChevronRight,
  Code2,
  Copy,
  Download,
  HelpCircle,
  Layers,
  Mic,
  MonitorUp,
  SlidersHorizontal,
  Square,
  X,
} from 'lucide-react';
import { GeminiSparkle, GliderCharacter } from './components/GliderLogo';
import { useLiveSession } from './hooks/useLiveSession';
import { captureVideoFrame } from './utils/media';
import { OfflineIndicator, PWAInstallButton } from './components/PWAInstallButton';

type AppScreen = 'home' | 'settings' | 'source';
type AgentMode = 'gemini_live' | 'visual_flash' | 'local';
type PlanningMode = 'live_only' | 'flash' | 'flash_lite';

interface AndroidFile {
  path: string;
  name: string;
  content: string;
  bytes: number;
}

const PREFS_KEY = 'glider_prefs_v1';

interface UserPrefs {
  mode: AgentMode;
  speakReplies: boolean;
  shareScreen: boolean;
  planning: PlanningMode;
  autoUpdate: boolean;
}

async function waitForVideoFrame(video: HTMLVideoElement, timeoutMs = 1800): Promise<string | null> {
  const started = Date.now();
  while (Date.now() - started < timeoutMs) {
    const frame = captureVideoFrame(video, 1024, 0.72);
    if (frame) return frame;
    await new Promise((resolve) => window.setTimeout(resolve, 50));
  }
  return captureVideoFrame(video, 1024, 0.72);
}

const DEFAULT_PREFS: UserPrefs = {
  mode: 'gemini_live',
  speakReplies: true,
  shareScreen: true,
  planning: 'live_only',
  autoUpdate: true,
};

function loadPrefs(): UserPrefs {
  try {
    const raw = localStorage.getItem(PREFS_KEY);
    if (!raw) return DEFAULT_PREFS;
    return { ...DEFAULT_PREFS, ...JSON.parse(raw) };
  } catch {
    return DEFAULT_PREFS;
  }
}

const ToggleSwitch: React.FC<{
  checked: boolean;
  onChange: (next: boolean) => void;
  label: string;
}> = ({ checked, onChange, label }) => (
  <button
    type="button"
    role="switch"
    aria-checked={checked}
    aria-label={label}
    onClick={() => onChange(!checked)}
    className={`relative inline-flex h-[32px] w-[54px] shrink-0 items-center rounded-full transition-colors duration-200 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[#5242D6] focus-visible:ring-offset-2 ${
      checked ? 'bg-[#5242D6]' : 'bg-[#DDDDE7]'
    }`}
  >
    <span
      className={`inline-block h-[24px] w-[24px] transform rounded-full bg-white shadow-sm transition-transform duration-200 ${
        checked ? 'translate-x-[26px]' : 'translate-x-[4px]'
      }`}
    />
  </button>
);

export default function App() {
  const [screen, setScreen] = useState<AppScreen>('home');
  const [prefs, setPrefs] = useState<UserPrefs>(() => loadPrefs());
  const [modeSheetOpen, setModeSheetOpen] = useState(false);
  const [helpOpen, setHelpOpen] = useState(false);
  const [hasServerKey, setHasServerKey] = useState<boolean | null>(null);
  const [micActive, setMicActive] = useState(false);
  const [screenActive, setScreenActive] = useState(false);
  const [liveCaption, setLiveCaption] = useState('');
  const [errorMsg, setErrorMsg] = useState<string | null>(null);

  // Android Kotlin source browser state
  const [files, setFiles] = useState<AndroidFile[]>([]);
  const [filesLoading, setFilesLoading] = useState(false);
  const [filesError, setFilesError] = useState<string | null>(null);
  const [selectedPath, setSelectedPath] = useState('');
  const [copiedPath, setCopiedPath] = useState<string | null>(null);
  const [typedCommand, setTypedCommand] = useState('');

  const screenStreamRef = useRef<MediaStream | null>(null);
  const screenVideoRef = useRef<HTMLVideoElement | null>(null);

  const goHome = () => {
    setErrorMsg(null);
    setScreen('home');
  };

  const savePref = <K extends keyof UserPrefs>(key: K, value: UserPrefs[K]) => {
    setPrefs((prev) => {
      const next = { ...prev, [key]: value };
      try {
        localStorage.setItem(PREFS_KEY, JSON.stringify(next));
      } catch {
        // ignore
      }
      return next;
    });
  };

  useEffect(() => {
    if (!prefs.autoUpdate || !('serviceWorker' in navigator)) return;
    navigator.serviceWorker.getRegistration().then((reg) => reg?.update()).catch(() => {});
  }, [prefs.autoUpdate]);

  // Check real server key availability + mic permission state
  useEffect(() => {
    fetch('/api/health')
      .then((r) => (r.ok ? r.json() : null))
      .then((d) => {
        if (d && typeof d.hasKey === 'boolean') setHasServerKey(d.hasKey);
      })
      .catch(() => {});

    if (navigator.permissions?.query) {
      navigator.permissions
        .query({ name: 'microphone' as PermissionName })
        .then((res) => {
          setMicActive(res.state === 'granted');
          res.onchange = () => setMicActive(res.state === 'granted');
        })
        .catch(() => {});
    }
  }, []);

  // Load real Kotlin Android source files when opening source view
  useEffect(() => {
    if (screen !== 'source' || files.length > 0) return;
    let cancelled = false;
    setFilesLoading(true);
    setFilesError(null);
    fetch('/api/android-files')
      .then((r) => {
        if (!r.ok) throw new Error('Could not load Android source files.');
        return r.json();
      })
      .then((d: { files?: AndroidFile[] }) => {
        if (cancelled) return;
        const list = Array.isArray(d.files) ? d.files : [];
        setFiles(list);
        if (list.length > 0) {
          const preferred = list.find((f) => f.name === 'MainActivity.kt') || list[0];
          setSelectedPath(preferred.path);
        } else {
          setFilesError('No Android source files were found on this server.');
        }
      })
      .catch((err: unknown) => {
        if (!cancelled) {
          setFilesError(err instanceof Error ? err.message : 'Could not load Android source files.');
        }
      })
      .finally(() => {
        if (!cancelled) setFilesLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [screen, files.length]);

  const stopScreenShare = () => {
    if (screenStreamRef.current) {
      screenStreamRef.current.getTracks().forEach((t) => t.stop());
      screenStreamRef.current = null;
    }
    setScreenActive(false);
  };

  const live = useLiveSession({
    onPhoneActions: (actions) => {
      if (actions[0]) {
        setLiveCaption(`Action: ${actions[0].type.replace(/_/g, ' ')}`);
      }
    },
    onAnnotations: (anns) => {
      if (anns[0]) {
        setLiveCaption(anns[0].label);
      }
    },
    onClearOverlays: () => {},
    onInputTranscript: (text) => setLiveCaption(text.trim()),
    onOutputTranscript: (text) => {
      setLiveCaption(text.trim());
    },
    onTurnComplete: () => {},
    onError: (msg) => setErrorMsg(msg),
  });

  useEffect(() => {
    live.setSpeakReplies(prefs.speakReplies);
  }, [live.setSpeakReplies, prefs.speakReplies]);

  // Stream real screen frames at <= 1 FPS while live session is running & shareScreen is enabled
  useEffect(() => {
    if (live.status !== 'connected' || !screenActive || !prefs.shareScreen) return;
    const id = window.setInterval(() => {
      if (!screenVideoRef.current) return;
      const frame = captureVideoFrame(screenVideoRef.current, 1024, 0.72);
      if (frame) live.sendFrame(frame);
    }, 1500);
    return () => window.clearInterval(id);
  }, [live.status, live.sendFrame, screenActive, prefs.shareScreen]);

  const handleRequestMicPermission = async () => {
    setErrorMsg(null);
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
      stream.getTracks().forEach((t) => t.stop());
      setMicActive(true);
    } catch {
      setErrorMsg('Microphone permission denied. Allow mic access in browser settings.');
    }
  };

  const handleStartOrStop = async () => {
    setErrorMsg(null);
    if (live.status === 'connected' || live.status === 'connecting') {
      live.stop();
      stopScreenShare();
      setLiveCaption('');
      return;
    }

    if (prefs.mode === 'local') {
      setScreen('source');
      return;
    }

    if (hasServerKey === false) {
      setErrorMsg('Gemini API key is missing on the server. Add GEMINI_API_KEY, then try again.');
      return;
    }

    let initialFrame: string | null = null;
    if (prefs.shareScreen && navigator.mediaDevices?.getDisplayMedia) {
      try {
        const displayStream = await navigator.mediaDevices.getDisplayMedia({
          video: { frameRate: { ideal: 2, max: 5 } },
          audio: false,
        });
        screenStreamRef.current = displayStream;
        setScreenActive(true);
        if (screenVideoRef.current) {
          screenVideoRef.current.srcObject = displayStream;
          await screenVideoRef.current.play().catch(() => {});
          initialFrame = await waitForVideoFrame(screenVideoRef.current);
        }
        displayStream.getVideoTracks()[0]?.addEventListener('ended', stopScreenShare);
      } catch {
        // User declined screen share — continue voice-only cleanly
      }
    }

    setLiveCaption('Listening…');
    live.setSpeakReplies(prefs.speakReplies);
    await live.start('Zephyr', initialFrame);
    setMicActive(true);
  };

  const handleSendTypedCommand = () => {
    const text = typedCommand.trim();
    if (!text) return;
    if (live.sendText(text)) {
      setLiveCaption(`You: ${text}`);
      setTypedCommand('');
    } else {
      setErrorMsg('Start a live session before sending a typed command.');
    }
  };

  const modeLabel =
    prefs.mode === 'gemini_live'
      ? 'Gemini Live'
      : prefs.mode === 'visual_flash'
        ? 'Visual · Flash'
        : 'Local controls';

  const isLive = live.status === 'connected';
  const isConnecting = live.status === 'connecting';
  const activeFile = files.find((f) => f.path === selectedPath) || files[0] || null;

  const handleCopy = async (file: AndroidFile) => {
    try {
      await navigator.clipboard.writeText(file.content);
      setCopiedPath(file.path);
      window.setTimeout(() => setCopiedPath(null), 1600);
    } catch {
      // ignore
    }
  };

  const handleDownload = (file: AndroidFile) => {
    const blob = new Blob([file.content], { type: 'text/plain;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = file.path.split('/').slice(-2).join('-');
    a.click();
    URL.revokeObjectURL(url);
  };

  return (
    <div className="min-h-[100dvh] w-full bg-[#F7F7FC] text-[#1A1829]">
      {/* Hidden video element capturing optional shared screen frames */}
      <video ref={screenVideoRef} muted playsInline autoPlay className="hidden" />

      {/* Centered mobile-first container (expands cleanly on source view for desktop readability) */}
      <div
        className={`mx-auto flex min-h-[100dvh] w-full flex-col ${
          screen === 'source' ? 'max-w-5xl' : 'max-w-[460px]'
        }`}
      >
        {/* SCREEN 1: HOME (exact match to Screenshot 2!) */}
        {screen === 'home' && (
          <div className="flex flex-1 flex-col justify-between px-6 pb-8 pt-5">
            {/* Top header bar */}
            <header className="flex items-center justify-between">
              <div className="flex items-center gap-3">
                <div className="flex h-10 w-10 items-center justify-center rounded-xl bg-gradient-to-br from-[#6354E8] to-[#4A3BC8] shadow-sm">
                  <GliderCharacter className="h-8 w-8" animated={false} />
                </div>
                <span className="font-display text-[20px] font-semibold tracking-tight text-[#1A1829]">
                  Glider
                </span>
              </div>

              <div className="flex min-w-0 items-center gap-2">
                <PWAInstallButton compact onShowAndroidGuide={() => setScreen('source')} />
                <button
                  type="button"
                  onClick={() => setHelpOpen(true)}
                  aria-label="Help"
                  className="flex h-10 w-10 items-center justify-center rounded-full text-[#2E2A44] transition-colors hover:bg-[#ECEAF6]"
                >
                  <HelpCircle className="h-[22px] w-[22px]" />
                </button>
                <button
                  type="button"
                  onClick={() => {
                    setErrorMsg(null);
                    setScreen('settings');
                  }}
                  aria-label="Settings"
                  className="flex h-10 w-10 items-center justify-center rounded-full bg-[#EEECF6] text-[#2E2A44] transition-colors hover:bg-[#E4E1F2]"
                >
                  <SlidersHorizontal className="h-[20px] w-[20px]" />
                </button>
              </div>
            </header>

            {/* Centered Hero + Mascot + Audio Wave Rings */}
            <div className="my-auto flex flex-col items-center py-8 text-center">
              <h1 className="font-display text-[32px] font-bold tracking-tight text-[#1A1829] sm:text-[36px]">
                {isLive ? 'Listening…' : 'How can I help?'}
              </h1>
              <p className="mt-2 text-[15px] text-[#7A7790]">
                {isLive && liveCaption ? (
                  <span className="font-medium text-[#5242D6]">{liveCaption}</span>
                ) : (
                  <>
                    Tap Glider and say{' '}
                    <span className="font-semibold text-[#5242D6]">“Open Clock”</span>
                    . Real Android control needs the APK.
                  </>
                )}
              </p>

              {/* Concentric aura + audio waveforms + smiling cloud mascot */}
              <div className="relative my-8 flex h-[240px] w-full max-w-[340px] items-center justify-center">
                {/* Outer soft concentric rings */}
                <span
                  aria-hidden="true"
                  className={`absolute h-[230px] w-[230px] rounded-full border border-[#5242D6]/[0.08] transition-transform duration-500 ${
                    isLive ? 'scale-105 bg-[#5242D6]/[0.03]' : ''
                  }`}
                />
                <span
                  aria-hidden="true"
                  className="absolute h-[178px] w-[178px] rounded-full border border-[#5242D6]/[0.12] bg-[#EAE6FB]/35"
                />

                {/* Accent orbiting dots matching screenshot */}
                <span
                  aria-hidden="true"
                  className="absolute right-[58px] top-[34px] h-2.5 w-2.5 rounded-full bg-[#8B7CF6]"
                />
                <span
                  aria-hidden="true"
                  className="absolute bottom-[40px] left-[62px] h-2.5 w-2.5 rounded-full bg-[#4FD1C5]"
                />

                {/* Left waveform bars */}
                <div className="mr-1 flex h-12 items-center gap-[4px]" aria-hidden="true">
                  {[12, 22, 34, 26, 40, 18].map((h, i) => (
                    <span
                      key={`l-${i}`}
                      className={`w-[3.5px] rounded-full bg-[#C4BEF7] ${
                        isLive || live.isSpeaking ? 'animate-wave-bar bg-[#5242D6]' : ''
                      }`}
                      style={{
                        height: `${h}px`,
                        animationDelay: `${i * 0.12}s`,
                      }}
                    />
                  ))}
                </div>

                {/* Clickable mascot button */}
                <button
                  type="button"
                  onClick={handleStartOrStop}
                  aria-label={isLive ? 'Stop automating' : 'Start automating'}
                  className="relative z-10 shrink-0 rounded-full transition-transform duration-150 hover:scale-[1.03] active:scale-[0.96] focus-visible:outline-none focus-visible:ring-4 focus-visible:ring-[#5242D6]/25"
                >
                  <GliderCharacter
                    className="h-[146px] w-[166px] drop-shadow-[0_14px_24px_rgba(82,66,214,0.16)]"
                    isLive={isLive}
                  />
                </button>

                {/* Right waveform bars */}
                <div className="ml-1 flex h-12 items-center gap-[4px]" aria-hidden="true">
                  {[18, 40, 26, 34, 22, 12].map((h, i) => (
                    <span
                      key={`r-${i}`}
                      className={`w-[3.5px] rounded-full bg-[#C4BEF7] ${
                        isLive || live.isSpeaking ? 'animate-wave-bar bg-[#5242D6]' : ''
                      }`}
                      style={{
                        height: `${h}px`,
                        animationDelay: `${i * 0.1}s`,
                      }}
                    />
                  ))}
                </div>
              </div>

              {/* Error banner if needed */}
              {errorMsg && (
                <div className="mb-4 flex w-full items-start justify-between gap-3 rounded-2xl border border-rose-200 bg-rose-50 px-4 py-2.5 text-left text-xs text-rose-700">
                  <span>{errorMsg}</span>
                  <button
                    type="button"
                    onClick={() => setErrorMsg(null)}
                    className="shrink-0 font-semibold text-rose-800"
                    aria-label="Dismiss error"
                  >
                    Dismiss
                  </button>
                </div>
              )}

              {/* Primary CTA button */}
              <button
                type="button"
                onClick={handleStartOrStop}
                disabled={isConnecting}
                className={`inline-flex min-h-[56px] w-full items-center justify-center gap-2.5 rounded-2xl px-6 text-[16px] font-semibold text-white shadow-[0_12px_28px_rgba(82,66,214,0.3)] transition-all active:scale-[0.98] ${
                  isLive
                    ? 'bg-rose-500 shadow-rose-500/25 hover:bg-rose-600'
                    : 'bg-[#5242D6] hover:bg-[#4636C4]'
                }`}
              >
                {isLive ? (
                  <>
                    <Square className="h-4 w-4 fill-current" />
                    <span>Stop automating</span>
                  </>
                ) : (
                  <>
                    {prefs.mode === 'local' ? <Code2 className="h-5 w-5" /> : <Mic className="h-5 w-5" />}
                    <span>
                      {isConnecting
                        ? 'Connecting…'
                        : prefs.mode === 'local'
                          ? 'Browse Android source'
                          : 'Start automating'}
                    </span>
                  </>
                )}
              </button>

              {isLive && (
                <form
                  className="mt-3 flex w-full items-center gap-2"
                  onSubmit={(e) => {
                    e.preventDefault();
                    handleSendTypedCommand();
                  }}
                >
                  <input
                    value={typedCommand}
                    onChange={(e) => setTypedCommand(e.target.value)}
                    placeholder="Type a command instead of speaking"
                    aria-label="Typed command"
                    className="min-h-[48px] flex-1 rounded-2xl border border-[#EAE8F5] bg-white px-4 text-sm text-[#1A1829] outline-none ring-[#5242D6]/20 focus:ring-4"
                  />
                  <button
                    type="submit"
                    className="min-h-[48px] rounded-2xl bg-[#5242D6] px-4 text-sm font-semibold text-white"
                  >
                    Send
                  </button>
                </form>
              )}

              {/* Mode dropdown button matching screenshot */}
              <button
                type="button"
                onClick={() => setModeSheetOpen(true)}
                className="mt-4 inline-flex min-h-[48px] items-center gap-2.5 rounded-2xl border border-[#EAE8F5] bg-white px-5 py-2.5 text-sm font-semibold text-[#1A1829] shadow-[0_4px_14px_rgba(26,24,41,0.04)] transition-colors hover:bg-[#FAF9FF]"
              >
                <GeminiSparkle className="h-4 w-4 shrink-0" />
                <span>{modeLabel}</span>
                <span className="rounded-full bg-[#ECE9FE] px-2 py-0.5 text-[11px] font-medium text-[#5242D6]">
                  Beta
                </span>
                <ChevronDown className="h-4 w-4 text-[#7A7790]" />
              </button>
            </div>

            {/* Quiet footer link matching screenshot */}
            <footer className="flex justify-center pt-2">
              <button
                type="button"
                onClick={() => {
                  setErrorMsg(null);
                  setScreen('source');
                }}
                className="inline-flex items-center gap-1.5 text-xs font-medium text-[#7A7790] transition-colors hover:text-[#5242D6]"
              >
                <Code2 className="h-3.5 w-3.5" />
                <span>Android APK &amp; GitHub source</span>
                <ArrowUpRight className="h-3.5 w-3.5" />
              </button>
            </footer>
          </div>
        )}

        {/* SCREEN 2: SETTINGS (exact match to Screenshots 1, 3, 5!) */}
        {screen === 'settings' && (
          <div className="flex flex-1 flex-col px-5 pb-10 pt-5">
            {/* Header */}
            <header className="flex items-center justify-between pb-5">
              <div className="flex items-center gap-2">
                <button
                  type="button"
                  onClick={goHome}
                  aria-label="Back to home"
                  className="flex h-10 w-10 items-center justify-center rounded-full text-[#1A1829] hover:bg-[#ECEAF6]"
                >
                  <ArrowLeft className="h-5 w-5" />
                </button>
                <h1 className="font-display text-[24px] font-bold tracking-tight text-[#1A1829]">
                  Settings
                </h1>
              </div>
              <span className="font-mono text-xs text-[#8C89A0]">v0.2.0</span>
            </header>

            {/* Card 1: Gemini Live Configuration */}
            <section className="rounded-[24px] border border-[#E8E6F3] bg-white p-5 shadow-[0_6px_24px_rgba(26,24,41,0.03)]">
              <button
                type="button"
                onClick={() => setModeSheetOpen(true)}
                className="flex w-full items-center justify-between pb-4 border-b border-[#F1EFF9]"
              >
                <div className="flex items-center gap-2.5">
                  <GeminiSparkle className="h-5 w-5" />
                  <span className="font-display text-base font-semibold text-[#1A1829]">
                    {modeLabel}
                  </span>
                  <span className="rounded-full bg-[#ECE9FE] px-2.5 py-0.5 text-[11px] font-medium text-[#5242D6]">
                    Beta
                  </span>
                </div>
                <ChevronRight className="h-4 w-4 text-[#8C89A0]" />
              </button>

              <p className="mt-4 text-[13.5px] leading-relaxed text-[#646179]">
                Google receives live audio and visible screen labels during live sessions.
                {hasServerKey === false
                  ? ' Configure GEMINI_API_KEY on the server to connect.'
                  : hasServerKey
                    ? ' Connected securely via the server environment.'
                    : ' Checking server configuration…'}
              </p>

              {/* Status line (no API key input UI per security & Gemini guidelines) */}
              <div className="mt-3 flex items-center justify-between rounded-xl bg-[#F7F7FC] px-3.5 py-2.5 text-xs">
                <span className="font-medium text-[#646179]">Gemini API status</span>
                <span
                  className={`font-semibold ${
                    hasServerKey === true
                      ? 'text-emerald-600'
                      : hasServerKey === false
                        ? 'text-amber-600'
                        : 'text-[#8C89A0]'
                  }`}
                >
                  {hasServerKey === null
                    ? 'Checking…'
                    : hasServerKey
                      ? 'Connected'
                      : 'Key needed in Secrets'}
                </span>
              </div>

              {/* Speak replies toggle */}
              <div className="mt-6 flex items-start justify-between gap-4">
                <div className="min-w-0">
                  <div className="text-[15px] font-semibold text-[#1A1829]">
                    Speak replies
                  </div>
                  <p className="mt-1 text-[13px] leading-relaxed text-[#7A7790]">
                    Glider stays quiet during actions. Muting playback does not reduce audio charges.
                  </p>
                </div>
                <ToggleSwitch
                  checked={prefs.speakReplies}
                  onChange={(v) => savePref('speakReplies', v)}
                  label="Speak replies"
                />
              </div>

              {/* Share screen images toggle */}
              <div className="mt-6 flex items-start justify-between gap-4">
                <div className="min-w-0">
                  <div className="text-[15px] font-semibold text-[#1A1829]">
                    Share screen images
                  </div>
                  <p className="mt-1 text-[13px] leading-relaxed text-[#7A7790]">
                    During live sessions only. Images can contain private information.
                  </p>
                </div>
                <ToggleSwitch
                  checked={prefs.shareScreen}
                  onChange={(v) => savePref('shareScreen', v)}
                  label="Share screen images"
                />
              </div>

              {/* Visual planning radio options */}
              <div className="mt-7">
                <div className="text-[15px] font-semibold text-[#1A1829]">
                  Visual planning
                </div>

                <div
                  className="mt-3 space-y-3"
                  role="radiogroup"
                  aria-label="Visual planning"
                  onKeyDown={(e) => {
                    const order = ['live_only', 'flash', 'flash_lite'] as const;
                    const idx = order.indexOf(prefs.planning);
                    if (e.key === 'ArrowDown' || e.key === 'ArrowRight') {
                      e.preventDefault();
                      savePref('planning', order[(idx + 1) % order.length]);
                    } else if (e.key === 'ArrowUp' || e.key === 'ArrowLeft') {
                      e.preventDefault();
                      savePref('planning', order[(idx - 1 + order.length) % order.length]);
                    }
                  }}
                >
                  {(
                    [
                      { id: 'live_only', label: 'Live tools only' },
                      { id: 'flash', label: 'Computer Use · Flash' },
                      { id: 'flash_lite', label: 'Computer Use · Flash-Lite' },
                    ] as const
                  ).map((opt) => {
                    const selected = prefs.planning === opt.id;
                    return (
                      <button
                        key={opt.id}
                        type="button"
                        role="radio"
                        aria-checked={selected}
                        onClick={() => savePref('planning', opt.id)}
                        className="flex w-full items-center gap-3 text-left text-[15px] text-[#2B2840]"
                      >
                        <span
                          className={`flex h-5 w-5 shrink-0 items-center justify-center rounded-full border-2 transition-colors ${
                            selected ? 'border-[#5242D6]' : 'border-[#3C3854]'
                          }`}
                        >
                          {selected && (
                            <span className="h-2.5 w-2.5 rounded-full bg-[#5242D6]" />
                          )}
                        </span>
                        <span>{opt.label}</span>
                      </button>
                    );
                  })}
                </div>

                <p className="mt-4 text-[13px] leading-relaxed text-[#7A7790]">
                  These planning presets are saved for the Android agent. The browser preview currently uses Gemini Live tools only.
                </p>
              </div>
            </section>

            {/* Section 2: Permissions (matching Screenshot 5!) */}
            <h2 className="mt-7 mb-3 px-1 font-display text-[17px] font-bold text-[#1A1829]">
              Permissions
            </h2>
            <section className="divide-y divide-[#F1EFF9] rounded-[24px] border border-[#E8E6F3] bg-white px-4 shadow-[0_6px_24px_rgba(26,24,41,0.03)]">
              <button
                type="button"
                onClick={() => setScreen('source')}
                className="flex w-full items-center justify-between gap-3 py-4 text-left"
              >
                <div className="flex items-center gap-3.5">
                  <div className="flex h-10 w-10 items-center justify-center rounded-2xl bg-[#EFEAFE] text-[#5242D6]">
                    <Accessibility className="h-5 w-5" />
                  </div>
                  <span className="text-[15px] font-semibold text-[#1A1829]">
                    Accessibility
                  </span>
                </div>
                <div className="flex items-center gap-1.5 text-xs font-semibold text-[#646179]">
                  <span>In APK</span>
                  <ChevronRight className="h-4 w-4 text-[#A4A1B8]" />
                </div>
              </button>

              <button
                type="button"
                onClick={handleRequestMicPermission}
                className="flex w-full items-center justify-between gap-3 py-4 text-left"
              >
                <div className="flex items-center gap-3.5">
                  <div className="flex h-10 w-10 items-center justify-center rounded-2xl bg-[#EFEAFE] text-[#5242D6]">
                    <Mic className="h-5 w-5" />
                  </div>
                  <span className="text-[15px] font-semibold text-[#1A1829]">
                    Microphone
                  </span>
                </div>
                <div className="flex items-center gap-1.5 text-xs font-semibold">
                  <span className={micActive ? 'text-emerald-600' : 'text-[#8C89A0]'}>
                    {micActive ? 'Active' : 'Tap to allow'}
                  </span>
                  <ChevronRight className="h-4 w-4 text-[#A4A1B8]" />
                </div>
              </button>

              <div className="flex w-full items-center justify-between gap-3 py-4">
                <div className="flex items-center gap-3.5">
                  <div className="flex h-10 w-10 items-center justify-center rounded-2xl bg-[#EFEAFE] text-[#5242D6]">
                    <MonitorUp className="h-5 w-5" />
                  </div>
                  <span className="text-[15px] font-semibold text-[#1A1829]">
                    Screen Capture
                  </span>
                </div>
                <span
                  className={`text-xs font-semibold ${
                    screenActive ? 'text-emerald-600' : 'text-[#8C89A0]'
                  }`}
                >
                  {screenActive ? 'Active' : 'On start'}
                </span>
              </div>
            </section>

            {/* Auto-update Card */}
            <section className="mt-4 flex items-center justify-between gap-4 rounded-[24px] border border-[#E8E6F3] bg-white px-5 py-4 shadow-[0_6px_24px_rgba(26,24,41,0.03)]">
              <div>
                <div className="text-[15px] font-semibold text-[#1A1829]">
                  Auto-update
                </div>
                <p className="mt-0.5 text-[12.5px] text-[#7A7790]">
                  Checks daily. You approve installs.
                </p>
              </div>
              <ToggleSwitch
                checked={prefs.autoUpdate}
                onChange={(v) => savePref('autoUpdate', v)}
                label="Auto-update"
              />
            </section>

            <button
              type="button"
              onClick={() => setScreen('source')}
              className="mt-6 text-center text-sm font-semibold text-[#5242D6] hover:underline"
            >
              Open-source Android APK &amp; files
            </button>
          </div>
        )}

        {/* SCREEN 3: ANDROID KOTLIN SOURCE & GITHUB APK INSTRUCTIONS */}
        {screen === 'source' && (
          <div className="flex flex-1 flex-col px-5 pb-10 pt-5">
            <header className="flex items-center justify-between pb-5">
              <div className="flex items-center gap-2">
                <button
                  type="button"
                  onClick={goHome}
                  aria-label="Back to home"
                  className="flex h-10 w-10 items-center justify-center rounded-full text-[#1A1829] hover:bg-[#ECEAF6]"
                >
                  <ArrowLeft className="h-5 w-5" />
                </button>
                <h1 className="font-display text-2xl font-bold tracking-tight text-[#1A1829]">
                  Android APK &amp; Source
                </h1>
              </div>
            </header>

            {/* Build steps card */}
            <section className="rounded-[24px] border border-[#E8E6F3] bg-white p-5 shadow-[0_6px_24px_rgba(26,24,41,0.03)]">
              <h2 className="font-display text-base font-semibold text-[#1A1829]">
                Build your background Android APK on GitHub
              </h2>
              <ol className="mt-3 space-y-2 text-sm text-[#646179]">
                <li>1. Push this repo to GitHub using the GitHub button in chat.</li>
                <li>
                  2. In GitHub open <strong className="font-semibold text-[#1A1829]">Settings → Secrets and variables → Actions</strong> and add <span className="font-mono text-xs text-[#5242D6]">GEMINI_API_KEY</span>.
                </li>
                <li>
                  3. Run <strong className="font-semibold text-[#1A1829]">Build Glider Android APK</strong> in the <strong className="font-semibold text-[#1A1829]">Actions</strong> tab and download <span className="font-mono text-xs text-[#5242D6]">glider-android-apk</span>.
                </li>
              </ol>
            </section>

            {filesLoading && (
              <p className="mt-5 text-sm text-[#646179]">Loading Android source files…</p>
            )}
            {filesError && (
              <p className="mt-5 rounded-2xl border border-rose-200 bg-rose-50 px-4 py-3 text-sm text-rose-700">
                {filesError}
              </p>
            )}

            {/* Real Kotlin & Gradle source browser */}
            <div className="mt-5 grid grid-cols-1 gap-4 lg:grid-cols-12">
              <div className="divide-y divide-[#F1EFF9] overflow-hidden rounded-[22px] border border-[#E8E6F3] bg-white lg:col-span-4">
                {files.map((f) => {
                  const selected = activeFile?.path === f.path;
                  return (
                    <button
                      key={f.path}
                      type="button"
                      onClick={() => setSelectedPath(f.path)}
                      className={`flex w-full items-center justify-between gap-2 px-4 py-3 text-left text-xs transition-colors ${
                        selected
                          ? 'bg-[#EFEAFE] font-semibold text-[#5242D6]'
                          : 'text-[#4B4861] hover:bg-[#F7F7FC]'
                      }`}
                    >
                      <span className="min-w-0 truncate font-mono">
                        {files.filter((item) => item.name === f.name).length > 1
                          ? f.path.split('/').slice(-2).join('/')
                          : f.name}
                      </span>
                      <span className="shrink-0 font-mono text-[10px] text-[#9A97B0]">
                        {Math.max(1, Math.round(f.bytes / 1024))} KB
                      </span>
                    </button>
                  );
                })}
              </div>

              <div className="flex min-w-0 flex-col overflow-hidden rounded-[22px] border border-[#E8E6F3] bg-white lg:col-span-8">
                {activeFile && (
                  <>
                    <div className="flex items-center justify-between gap-3 border-b border-[#F1EFF9] px-4 py-3">
                      <span className="min-w-0 break-all font-mono text-xs text-[#646179]">
                        {activeFile.path}
                      </span>
                      <div className="flex items-center gap-1.5 shrink-0">
                        <button
                          type="button"
                          onClick={() => handleCopy(activeFile)}
                          className="inline-flex min-h-[34px] items-center gap-1.5 rounded-full bg-[#F3F1FC] px-3 text-xs font-medium text-[#5242D6] hover:bg-[#E7E3FA]"
                        >
                          {copiedPath === activeFile.path ? (
                            <Check className="h-3.5 w-3.5" />
                          ) : (
                            <Copy className="h-3.5 w-3.5" />
                          )}
                          <span>{copiedPath === activeFile.path ? 'Copied' : 'Copy'}</span>
                        </button>
                        <button
                          type="button"
                          onClick={() => handleDownload(activeFile)}
                          className="inline-flex min-h-[34px] items-center gap-1.5 rounded-full bg-[#5242D6] px-3 text-xs font-medium text-white hover:bg-[#4636C4]"
                        >
                          <Download className="h-3.5 w-3.5" />
                          <span>Save</span>
                        </button>
                      </div>
                    </div>
                    <pre className="max-h-[540px] overflow-auto bg-[#1A1829] p-4 font-mono text-xs leading-relaxed text-[#E9E7F8]">
                      {activeFile.content}
                    </pre>
                  </>
                )}
              </div>
            </div>
          </div>
        )}
      </div>

      {/* BOTTOM SHEET: Choose a mode (exact match to Screenshot 4!) */}
      {modeSheetOpen && (
        <div
          className="fixed inset-0 z-50 flex items-end justify-center bg-black/35 backdrop-blur-[2px] sm:items-center sm:p-4"
          onClick={() => setModeSheetOpen(false)}
        >
          <div
            onClick={(e) => e.stopPropagation()}
            className="animate-sheet-up w-full max-w-[460px] rounded-t-[30px] bg-[#F7F7FC] px-5 pb-7 pt-3 shadow-2xl sm:rounded-[30px]"
          >
            <div className="mx-auto mb-5 h-1.5 w-11 rounded-full bg-[#D0CEDD]" />
            <div className="mb-4 flex items-center gap-2.5 px-1">
              <Layers className="h-5 w-5 text-[#5242D6]" />
              <h2 className="font-display text-[21px] font-bold text-[#1A1829]">
                Choose a mode
              </h2>
            </div>

            <div className="space-y-3">
              {/* Mode 1: Gemini Live */}
              <button
                type="button"
                onClick={() => {
                  savePref('mode', 'gemini_live');
                  savePref('planning', 'live_only');
                  setModeSheetOpen(false);
                }}
                className={`flex w-full items-start gap-3.5 rounded-[22px] border bg-white p-4 text-left transition-colors ${
                  prefs.mode === 'gemini_live'
                    ? 'border-[#5242D6] ring-1 ring-[#5242D6]'
                    : 'border-[#E8E6F3] hover:border-[#CFCBE8]'
                }`}
              >
                <div className="mt-1 flex h-8 w-8 shrink-0 items-center justify-center">
                  <GeminiSparkle className="h-6 w-6" />
                </div>
                <div className="min-w-0 flex-1">
                  <div className="flex items-center gap-2">
                    <span className="text-[15px] font-semibold text-[#1A1829]">
                      Gemini Live
                    </span>
                    <span className="rounded-full bg-[#ECE9FE] px-2 py-0.5 text-[11px] font-medium text-[#5242D6]">
                      Beta
                    </span>
                  </div>
                  <p className="mt-1 text-[13px] leading-snug text-[#646179]">
                    Live voice, optional screen images, real-time OS actions.
                  </p>
                </div>
                {prefs.mode === 'gemini_live' && (
                  <span className="mt-1 flex h-6 w-6 shrink-0 items-center justify-center rounded-full bg-[#5242D6] text-white">
                    <Check className="h-3.5 w-3.5 stroke-[3]" />
                  </span>
                )}
              </button>

              {/* Mode 2: Visual Planning · Flash */}
              <button
                type="button"
                onClick={() => {
                  savePref('mode', 'visual_flash');
                  savePref('planning', 'flash');
                  setModeSheetOpen(false);
                }}
                className={`flex w-full items-start gap-3.5 rounded-[22px] border bg-white p-4 text-left transition-colors ${
                  prefs.mode === 'visual_flash'
                    ? 'border-[#5242D6] ring-1 ring-[#5242D6]'
                    : 'border-[#E8E6F3] hover:border-[#CFCBE8]'
                }`}
              >
                <div className="mt-1 flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-[#EFEAFE] text-[#5242D6]">
                  <MonitorUp className="h-4 w-4" />
                </div>
                <div className="min-w-0 flex-1">
                  <div className="flex items-center gap-2">
                    <span className="text-[15px] font-semibold text-[#1A1829]">
                      Visual Planning · Flash
                    </span>
                    <span className="rounded-full bg-[#ECE9FE] px-2 py-0.5 text-[11px] font-medium text-[#5242D6]">
                      Beta
                    </span>
                  </div>
                  <p className="mt-1 text-[13px] leading-snug text-[#646179]">
                    Adds separate Gemini screen planning for complex multi-step tasks.
                  </p>
                </div>
                {prefs.mode === 'visual_flash' && (
                  <span className="mt-1 flex h-6 w-6 shrink-0 items-center justify-center rounded-full bg-[#5242D6] text-white">
                    <Check className="h-3.5 w-3.5 stroke-[3]" />
                  </span>
                )}
              </button>

              {/* Mode 3: Local controls / APK source */}
              <button
                type="button"
                onClick={() => {
                  savePref('mode', 'local');
                  setModeSheetOpen(false);
                  setScreen('source');
                }}
                className={`flex w-full items-start gap-3.5 rounded-[22px] border bg-white p-4 text-left transition-colors ${
                  prefs.mode === 'local'
                    ? 'border-[#5242D6] ring-1 ring-[#5242D6]'
                    : 'border-[#E8E6F3] hover:border-[#CFCBE8]'
                }`}
              >
                <div className="mt-1 flex h-8 w-8 shrink-0 items-center justify-center">
                  <GliderCharacter className="h-8 w-8" animated={false} />
                </div>
                <div className="min-w-0 flex-1">
                  <div className="flex items-center gap-2">
                    <span className="text-[15px] font-semibold text-[#1A1829]">
                      Local controls
                    </span>
                    <span className="rounded-full bg-[#ECE9FE] px-2 py-0.5 text-[11px] font-medium text-[#5242D6]">
                      Beta
                    </span>
                  </div>
                  <p className="mt-1 text-[13px] leading-snug text-[#646179]">
                    Open Android apps offline and browse the APK Kotlin source.
                  </p>
                </div>
                {prefs.mode === 'local' && (
                  <span className="mt-1 flex h-6 w-6 shrink-0 items-center justify-center rounded-full bg-[#5242D6] text-white">
                    <Check className="h-3.5 w-3.5 stroke-[3]" />
                  </span>
                )}
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Help dialog */}
      {helpOpen && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-black/35 p-4 backdrop-blur-[2px]"
          onClick={() => setHelpOpen(false)}
        >
          <div
            onClick={(e) => e.stopPropagation()}
            className="w-full max-w-sm rounded-[28px] bg-white p-6 shadow-2xl"
          >
            <div className="flex items-center justify-between">
              <h3 className="font-display text-lg font-bold text-[#1A1829]">
                How Glider works
              </h3>
              <button
                type="button"
                onClick={() => setHelpOpen(false)}
                className="flex h-8 w-8 items-center justify-center rounded-full bg-[#F3F1FC] text-[#5242D6]"
                aria-label="Close help"
              >
                <X className="h-4 w-4" />
              </button>
            </div>
            <p className="mt-3 text-sm leading-relaxed text-[#646179]">
              Tap <strong className="font-semibold text-[#1A1829]">Start automating</strong> to launch a live Gemini voice session with optional screen sharing. Browser sessions can listen, speak, and highlight, but they cannot tap other Android apps. Install the APK from <span className="font-mono text-xs text-[#5242D6]">android-app/</span> for background control over real apps using Accessibility and Screen Capture.
            </p>
            <button
              type="button"
              onClick={() => {
                setHelpOpen(false);
                setScreen('source');
              }}
              className="mt-5 min-h-[46px] w-full rounded-2xl bg-[#5242D6] text-sm font-semibold text-white"
            >
              View Android APK Source
            </button>
          </div>
        </div>
      )}

      <OfflineIndicator />
    </div>
  );
}
