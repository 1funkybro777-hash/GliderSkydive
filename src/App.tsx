import React, { useEffect, useState } from 'react';
import {
  Check,
  Copy,
  Download,
  FileCode2,
  GitBranch,
  Layers,
  Mic,
  Square,
  Terminal,
} from 'lucide-react';
import { GliderCharacter } from './components/GliderLogo';
import { useLiveSession } from './hooks/useLiveSession';
import { OfflineIndicator } from './components/PWAInstallButton';

interface AndroidFile {
  path: string;
  name: string;
  content: string;
  bytes: number;
}

type PortalTab = 'overview' | 'source' | 'build';

const ARCHITECTURE_STEPS = [
  {
    num: '01',
    title: 'Minimal GO Launch',
    file: 'MainActivity.kt',
    desc: 'Displays only the cobalt-blue GO button. Checks Overlay, Accessibility, Microphone, and Screen Capture permissions, then calls moveTaskToBack(true) to drop immediately into the background.',
  },
  {
    num: '02',
    title: 'Floating Overlay Window',
    file: 'GliderOverlayManager.kt',
    desc: 'Draws a clickable red live timer pill (● 00:00) and a non-touch-blocking gliding cursor with caption bubble over every real app on your phone using TYPE_APPLICATION_OVERLAY.',
  },
  {
    num: '03',
    title: 'Foreground Voice & Vision',
    file: 'GliderAgentService.kt',
    desc: 'Runs as a microphone + mediaProjection foreground service. Captures real screen frames at ≤ 1 FPS, streams 16 kHz PCM mic audio via AudioRecord, and plays 24 kHz PCM voice responses via AudioTrack.',
  },
  {
    num: '04',
    title: 'Real OS Control',
    file: 'GliderAccessibilityService.kt',
    desc: 'Dispatches real touch taps and drag gestures via dispatchGesture(), types into focused fields with ACTION_SET_TEXT, presses Home/Back, and launches installed apps like Camera, Instagram, Chrome, and Settings.',
  },
  {
    num: '05',
    title: 'Gemini 4 Live WebSocket',
    file: 'GeminiLiveClient.kt',
    desc: 'Connects directly from Android to gemini-4-live (v1beta BidiGenerateContent) over OkHttp WebSocket with function declarations for tap, swipe_drag, type_text, open_app, press_home, and press_back.',
  },
];

export default function App() {
  const [tab, setTab] = useState<PortalTab>('overview');
  const [files, setFiles] = useState<AndroidFile[]>([]);
  const [selectedPath, setSelectedPath] = useState<string>('');
  const [loadingFiles, setLoadingFiles] = useState(true);
  const [copiedPath, setCopiedPath] = useState<string | null>(null);
  const [voiceError, setVoiceError] = useState<string | null>(null);
  const [lastSpoken, setLastSpoken] = useState<string>('');

  const live = useLiveSession({
    onPhoneActions: () => {},
    onAnnotations: () => {},
    onClearOverlays: () => {},
    onInputTranscript: (t) => setLastSpoken(`You: ${t}`),
    onOutputTranscript: (t) => setLastSpoken(`Glider: ${t}`),
    onTurnComplete: () => {},
    onError: (msg) => setVoiceError(msg),
  });

  useEffect(() => {
    fetch('/api/android-files')
      .then((res) => (res.ok ? res.json() : { files: [] }))
      .then((data: { files?: AndroidFile[] }) => {
        const list = Array.isArray(data.files) ? data.files : [];
        setFiles(list);
        if (list.length > 0) {
          const defaultFile =
            list.find((f) => f.name === 'GliderAgentService.kt') || list[0];
          setSelectedPath(defaultFile.path);
        }
      })
      .catch(() => {})
      .finally(() => setLoadingFiles(false));
  }, []);

  const activeFile = files.find((f) => f.path === selectedPath) || files[0] || null;

  const handleCopyFile = async (file: AndroidFile) => {
    try {
      await navigator.clipboard.writeText(file.content);
      setCopiedPath(file.path);
      window.setTimeout(() => setCopiedPath(null), 1600);
    } catch {
      // ignore
    }
  };

  const handleDownloadFile = (file: AndroidFile) => {
    const blob = new Blob([file.content], { type: 'text/plain;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = file.name;
    a.click();
    URL.revokeObjectURL(url);
  };

  const handleToggleVoice = async () => {
    setVoiceError(null);
    if (live.status === 'connected' || live.status === 'connecting') {
      live.stop();
      setLastSpoken('');
    } else {
      await live.start('Zephyr');
    }
  };

  const isLive = live.status === 'connected';

  return (
    <div className="flex min-h-[100dvh] flex-col bg-[#050608] text-slate-100">
      {/* Clean 3-zone Top Bar */}
      <header className="sticky top-0 z-30 border-b border-white/[0.08] bg-[#050608]/90 backdrop-blur-md">
        <div className="mx-auto flex h-16 max-w-6xl items-center justify-between gap-8 px-4 sm:px-6">
          {/* Zone 1: Single wordmark */}
          <button
            type="button"
            onClick={() => setTab('overview')}
            className="inline-flex items-center gap-2.5 font-display text-lg font-semibold tracking-tight text-white whitespace-nowrap shrink-0"
          >
            <span className="flex h-7 w-7 items-center justify-center rounded-full bg-[#1D5BFF]">
              <GliderCharacter className="h-4 w-4 -rotate-12" blink={false} />
            </span>
            <span>Glider</span>
          </button>

          {/* Zone 2: Concise single-line navigation links */}
          <nav className="flex items-center gap-6 text-sm font-medium">
            <button
              type="button"
              onClick={() => setTab('overview')}
              className={`border-b-2 py-1 transition-colors whitespace-nowrap shrink-0 ${
                tab === 'overview'
                  ? 'border-[#1D5BFF] text-white'
                  : 'border-transparent text-slate-400 hover:text-white'
              }`}
            >
              Overview
            </button>
            <button
              type="button"
              onClick={() => setTab('source')}
              className={`border-b-2 py-1 transition-colors whitespace-nowrap shrink-0 ${
                tab === 'source'
                  ? 'border-[#1D5BFF] text-white'
                  : 'border-transparent text-slate-400 hover:text-white'
              }`}
            >
              Source Files
            </button>
            <button
              type="button"
              onClick={() => setTab('build')}
              className={`border-b-2 py-1 transition-colors whitespace-nowrap shrink-0 ${
                tab === 'build'
                  ? 'border-[#1D5BFF] text-white'
                  : 'border-transparent text-slate-400 hover:text-white'
              }`}
            >
              Build APK
            </button>
          </nav>

          {/* Zone 3: Single primary action (test live Gemini voice) */}
          <button
            type="button"
            onClick={handleToggleVoice}
            className={`inline-flex min-h-[40px] items-center gap-2 rounded-lg px-4 py-2 text-xs font-semibold transition-colors whitespace-nowrap shrink-0 ${
              isLive
                ? 'bg-rose-500 text-white hover:bg-rose-400'
                : 'bg-[#1D5BFF] text-white hover:bg-blue-500'
            }`}
          >
            {isLive ? (
              <>
                <Square className="h-3 w-3 fill-current shrink-0" />
                <span>Stop Voice</span>
              </>
            ) : (
              <>
                <Mic className="h-3.5 w-3.5 shrink-0" />
                <span>Test Voice</span>
              </>
            )}
          </button>
        </div>
      </header>

      {/* Main Content */}
      <main className="mx-auto w-full max-w-6xl flex-1 px-4 py-10 sm:px-6 sm:py-14">
        {(voiceError || (isLive && lastSpoken)) && (
          <div className="mb-8 rounded-xl border border-white/10 bg-[#0D1017] px-4 py-3 text-sm text-slate-200">
            {voiceError ? (
              <span className="text-rose-300">{voiceError}</span>
            ) : (
              <span>{lastSpoken}</span>
            )}
          </div>
        )}

        {tab === 'overview' && (
          <div>
            {/* Hero */}
            <div className="grid grid-cols-1 items-center gap-10 lg:grid-cols-12">
              <div className="lg:col-span-8">
                <p className="text-xs font-medium text-slate-400">
                  Native Android Kotlin · Gemini 4 Live · GitHub Actions APK
                </p>
                <h1 className="mt-3 font-display text-3xl font-semibold tracking-tight text-white [text-wrap:balance] sm:text-5xl">
                  Background-only Gemini agent for real Android apps
                </h1>
                <p className="mt-4 max-w-2xl text-base leading-relaxed text-slate-400">
                  No simulated phone UI. This repository contains the native Android Kotlin app inside <span className="font-mono text-sm text-slate-200">android-app/</span> and an automated GitHub Actions build workflow that compiles a downloadable APK.
                </p>
                <div className="mt-7 flex flex-wrap items-center gap-3">
                  <button
                    type="button"
                    onClick={() => setTab('source')}
                    className="inline-flex min-h-[44px] items-center gap-2 rounded-lg bg-[#1D5BFF] px-5 py-2.5 text-sm font-semibold text-white transition-colors hover:bg-blue-500 whitespace-nowrap"
                  >
                    <FileCode2 className="h-4 w-4" />
                    <span>Inspect Source Files</span>
                  </button>
                  <button
                    type="button"
                    onClick={() => setTab('build')}
                    className="inline-flex min-h-[44px] items-center gap-2 rounded-lg border border-white/15 bg-white/[0.04] px-5 py-2.5 text-sm font-medium text-slate-200 transition-colors hover:bg-white/[0.09] whitespace-nowrap"
                  >
                    <GitBranch className="h-4 w-4" />
                    <span>How to Build APK on GitHub</span>
                  </button>
                </div>
              </div>

              <div className="flex justify-center lg:col-span-4 lg:justify-end">
                <button
                  type="button"
                  onClick={handleToggleVoice}
                  aria-label="Test Gemini 4 Live voice connection"
                  className={`flex h-44 w-44 flex-col items-center justify-center rounded-full bg-[#1D5BFF] text-white transition-transform duration-150 hover:scale-[1.03] active:scale-[0.95] ${
                    isLive
                      ? 'shadow-[0_0_0_12px_rgba(29,91,255,0.22),0_20px_60px_rgba(29,91,255,0.45)]'
                      : 'shadow-[0_20px_60px_rgba(29,91,255,0.4)]'
                  }`}
                >
                  <GliderCharacter className="h-14 w-14 -rotate-12" />
                  <span className="mt-1 font-display text-sm font-semibold tracking-wider">
                    {isLive ? 'LIVE' : 'GO'}
                  </span>
                </button>
              </div>
            </div>

            {/* Clean architectural flow list (no nested card clutter) */}
            <section className="mt-14 border-t border-white/[0.08] pt-10">
              <div className="flex items-center gap-2 text-sm font-medium text-slate-300">
                <Layers className="h-4 w-4 text-[#3B82F6]" />
                <span>How the Android background engine works</span>
              </div>

              <div className="mt-6 divide-y divide-white/[0.07]">
                {ARCHITECTURE_STEPS.map((step) => (
                  <div
                    key={step.num}
                    className="grid grid-cols-1 gap-3 py-5 sm:grid-cols-12 sm:items-baseline"
                  >
                    <div className="sm:col-span-4">
                      <span className="font-mono text-xs tabular-nums text-slate-500">
                        {step.num}.
                      </span>{' '}
                      <span className="font-display text-base font-semibold text-white">
                        {step.title}
                      </span>
                      <div className="mt-1 font-mono text-xs text-blue-400">
                        {step.file}
                      </div>
                    </div>
                    <p className="text-sm leading-relaxed text-slate-400 sm:col-span-8">
                      {step.desc}
                    </p>
                  </div>
                ))}
              </div>
            </section>
          </div>
        )}

        {tab === 'source' && (
          <div>
            <div className="flex flex-col gap-2 pb-6 sm:flex-row sm:items-end sm:justify-between">
              <div>
                <h1 className="font-display text-2xl font-semibold tracking-tight text-white">
                  Android Project Files
                </h1>
                <p className="mt-1 text-sm text-slate-400">
                  Real Kotlin, Gradle, Manifest, and GitHub Actions files included when you export this repo to GitHub.
                </p>
              </div>
              <span className="font-mono text-xs tabular-nums text-slate-500">
                {files.length} files
              </span>
            </div>

            {loadingFiles ? (
              <div className="py-12 text-sm text-slate-500">Loading source files…</div>
            ) : (
              <div className="grid grid-cols-1 gap-4 lg:grid-cols-12">
                {/* File list */}
                <div className="divide-y divide-white/[0.06] overflow-hidden rounded-xl border border-white/[0.08] bg-[#0B0E14] lg:col-span-4">
                  {files.map((f) => {
                    const active = activeFile?.path === f.path;
                    return (
                      <button
                        key={f.path}
                        type="button"
                        onClick={() => setSelectedPath(f.path)}
                        className={`flex w-full items-center justify-between gap-2 px-3.5 py-2.5 text-left transition-colors ${
                          active ? 'bg-[#1D5BFF]/18 text-white' : 'text-slate-400 hover:bg-white/[0.03] hover:text-slate-200'
                        }`}
                      >
                        <span className="truncate font-mono text-xs">{f.name}</span>
                        <span className="shrink-0 font-mono text-[10px] tabular-nums text-slate-600">
                          {Math.max(1, Math.round(f.bytes / 1024))} KB
                        </span>
                      </button>
                    );
                  })}
                </div>

                {/* File viewer */}
                <div className="flex min-w-0 flex-col overflow-hidden rounded-xl border border-white/[0.08] bg-[#0B0E14] lg:col-span-8">
                  {activeFile ? (
                    <>
                      <div className="flex items-center justify-between gap-3 border-b border-white/[0.08] px-4 py-2.5">
                        <span className="truncate font-mono text-xs text-slate-300">
                          {activeFile.path}
                        </span>
                        <div className="flex items-center gap-1.5 shrink-0">
                          <button
                            type="button"
                            onClick={() => handleCopyFile(activeFile)}
                            className="inline-flex min-h-[34px] items-center gap-1.5 rounded-md border border-white/10 bg-white/[0.04] px-2.5 text-xs text-slate-200 hover:bg-white/[0.09]"
                          >
                            {copiedPath === activeFile.path ? (
                              <Check className="h-3.5 w-3.5 text-emerald-400" />
                            ) : (
                              <Copy className="h-3.5 w-3.5" />
                            )}
                            <span>{copiedPath === activeFile.path ? 'Copied' : 'Copy'}</span>
                          </button>
                          <button
                            type="button"
                            onClick={() => handleDownloadFile(activeFile)}
                            className="inline-flex min-h-[34px] items-center gap-1.5 rounded-md bg-white/[0.08] px-2.5 text-xs text-white hover:bg-white/[0.15]"
                          >
                            <Download className="h-3.5 w-3.5" />
                            <span>Save</span>
                          </button>
                        </div>
                      </div>
                      <pre className="max-h-[580px] overflow-auto p-4 font-mono text-xs leading-relaxed text-slate-200">
                        {activeFile.content}
                      </pre>
                    </>
                  ) : null}
                </div>
              </div>
            )}
          </div>
        )}

        {tab === 'build' && (
          <div className="max-w-3xl space-y-8">
            <div>
              <h1 className="font-display text-2xl font-semibold tracking-tight text-white sm:text-3xl">
                Download your APK from GitHub
              </h1>
              <p className="mt-2 text-sm leading-relaxed text-slate-400">
                A GitHub Actions workflow is already included at <span className="font-mono text-xs text-slate-200">.github/workflows/android-build.yml</span>. It compiles the Android Kotlin project on GitHub servers so you can download and install the APK directly on your phone.
              </p>
            </div>

            <ol className="divide-y divide-white/[0.08] border-y border-white/[0.08]">
              <li className="py-5">
                <h2 className="font-display text-base font-semibold text-white">
                  1. Push this app to GitHub
                </h2>
                <p className="mt-1.5 text-sm text-slate-400">
                  Use the GitHub button in the chat below to push the repository (including <span className="font-mono text-xs text-slate-200">android-app/</span> and <span className="font-mono text-xs text-slate-200">.github/workflows/android-build.yml</span>) to your GitHub account.
                </p>
              </li>
              <li className="py-5">
                <h2 className="font-display text-base font-semibold text-white">
                  2. Add your Gemini API key as a GitHub secret
                </h2>
                <p className="mt-1.5 text-sm text-slate-400">
                  In your GitHub repository open <strong className="font-medium text-slate-200">Settings → Secrets and variables → Actions</strong>, click <strong className="font-medium text-slate-200">New repository secret</strong>, name it <span className="font-mono text-xs text-slate-200">GEMINI_API_KEY</span>, and paste your Gemini API key.
                </p>
              </li>
              <li className="py-5">
                <h2 className="font-display text-base font-semibold text-white">
                  3. Run the build &amp; install the APK
                </h2>
                <p className="mt-1.5 text-sm text-slate-400">
                  Open the <strong className="font-medium text-slate-200">Actions</strong> tab, select <strong className="font-medium text-slate-200">Build Glider Android APK</strong>, download the <span className="font-mono text-xs text-slate-200">glider-android-apk</span> artifact, and install <span className="font-mono text-xs text-slate-200">app-debug.apk</span> on your Android 8.0+ phone.
                </p>
              </li>
              <li className="py-5">
                <h2 className="font-display text-base font-semibold text-white">
                  4. Grant permissions &amp; press GO
                </h2>
                <p className="mt-1.5 text-sm text-slate-400">
                  On first tap of <strong className="font-medium text-slate-200">GO</strong>, enable <strong className="font-medium text-slate-200">Display over other apps</strong>, <strong className="font-medium text-slate-200">Glider Screen Control</strong> (Accessibility), Microphone, and Screen Capture. Glider then minimizes to the background and controls any real app you ask for.
                </p>
              </li>
            </ol>

            <div className="rounded-xl border border-white/[0.08] bg-[#0B0E14] p-5">
              <div className="flex items-center gap-2 text-sm font-medium text-slate-200">
                <Terminal className="h-4 w-4 text-blue-400" />
                <span>Optional: Build locally in Android Studio</span>
              </div>
              <pre className="mt-3 overflow-x-auto rounded-lg bg-black p-4 font-mono text-xs leading-relaxed text-slate-300">
{`cd android-app
cp local.properties.example local.properties
# Edit local.properties and set GEMINI_API_KEY=...
# Then open android-app/ in Android Studio and click Run`}
              </pre>
            </div>
          </div>
        )}
      </main>

      <footer className="border-t border-white/[0.06] py-6 text-center text-xs text-slate-500">
        Glider — Background-only Gemini 4 Live agent for Android
      </footer>

      <OfflineIndicator />
    </div>
  );
}
