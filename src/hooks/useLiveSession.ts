import { useCallback, useEffect, useRef, useState } from 'react';
import { PhoneAction, ScreenAnnotation } from '../types';
import { float32ToPcmBase64, pcmBase64ToFloat32, resampleFloat32 } from '../utils/media';

export type LiveStatus = 'idle' | 'connecting' | 'connected' | 'error';

interface LiveCallbacks {
  onPhoneActions: (actions: PhoneAction[]) => void;
  onAnnotations: (annotations: ScreenAnnotation[], replace: boolean) => void;
  onClearOverlays: () => void;
  onInputTranscript: (text: string) => void;
  onOutputTranscript: (text: string) => void;
  onTurnComplete: () => void;
  onError: (message: string) => void;
}

export function useLiveSession(callbacks: LiveCallbacks) {
  const [status, setStatus] = useState<LiveStatus>('idle');
  const [isMuted, setIsMuted] = useState(false);
  const [isSpeaking, setIsSpeaking] = useState(false);
  const [micLevel, setMicLevel] = useState(0);

  const callbacksRef = useRef(callbacks);
  callbacksRef.current = callbacks;

  const isMutedRef = useRef(isMuted);
  isMutedRef.current = isMuted;

  const speakRepliesRef = useRef(true);

  const wsRef = useRef<WebSocket | null>(null);
  const inputCtxRef = useRef<AudioContext | null>(null);
  const outputCtxRef = useRef<AudioContext | null>(null);
  const micStreamRef = useRef<MediaStream | null>(null);
  const processorRef = useRef<ScriptProcessorNode | null>(null);
  const silentGainRef = useRef<GainNode | null>(null);
  const nextStartTimeRef = useRef(0);
  const activeSourcesRef = useRef<Set<AudioBufferSourceNode>>(new Set());
  const speakingTimerRef = useRef<number | null>(null);
  const lastFrameSentRef = useRef(0);

  const clearPlayback = useCallback(() => {
    activeSourcesRef.current.forEach((src) => {
      try {
        src.stop();
      } catch {
        // ignore
      }
    });
    activeSourcesRef.current.clear();
    nextStartTimeRef.current = 0;
    setIsSpeaking(false);
  }, []);

  const stop = useCallback(() => {
    clearPlayback();
    if (speakingTimerRef.current) {
      window.clearTimeout(speakingTimerRef.current);
      speakingTimerRef.current = null;
    }
    if (processorRef.current) {
      try {
        processorRef.current.disconnect();
      } catch {
        // ignore
      }
      processorRef.current = null;
    }
    if (silentGainRef.current) {
      try {
        silentGainRef.current.disconnect();
      } catch {
        // ignore
      }
      silentGainRef.current = null;
    }
    if (micStreamRef.current) {
      micStreamRef.current.getTracks().forEach((t) => t.stop());
      micStreamRef.current = null;
    }
    if (inputCtxRef.current) {
      inputCtxRef.current.close().catch(() => {});
      inputCtxRef.current = null;
    }
    if (outputCtxRef.current) {
      outputCtxRef.current.close().catch(() => {});
      outputCtxRef.current = null;
    }
    if (wsRef.current) {
      const ws = wsRef.current;
      wsRef.current = null;
      if (ws.readyState === WebSocket.OPEN || ws.readyState === WebSocket.CONNECTING) {
        ws.close();
      }
    }
    setMicLevel(0);
    setStatus('idle');
  }, [clearPlayback]);

  const playChunk = useCallback((base64Audio: string) => {
    if (!speakRepliesRef.current) return;
    let ctx = outputCtxRef.current;
    if (!ctx) {
      ctx = new AudioContext({ sampleRate: 24000 });
      outputCtxRef.current = ctx;
    }
    if (ctx.state === 'suspended') {
      ctx.resume().catch(() => {});
    }

    const samples = pcmBase64ToFloat32(base64Audio);
    if (samples.length === 0) return;

    const buffer = ctx.createBuffer(1, samples.length, 24000);
    buffer.getChannelData(0).set(samples);

    const source = ctx.createBufferSource();
    source.buffer = buffer;
    source.connect(ctx.destination);

    const now = ctx.currentTime;
    const startAt = Math.max(now + 0.02, nextStartTimeRef.current);
    source.start(startAt);
    nextStartTimeRef.current = startAt + buffer.duration;

    activeSourcesRef.current.add(source);
    setIsSpeaking(true);

    source.onended = () => {
      activeSourcesRef.current.delete(source);
      if (activeSourcesRef.current.size === 0) {
        if (speakingTimerRef.current) window.clearTimeout(speakingTimerRef.current);
        speakingTimerRef.current = window.setTimeout(() => {
          if (activeSourcesRef.current.size === 0) {
            setIsSpeaking(false);
          }
        }, 120);
      }
    };
  }, []);

  const start = useCallback(
    async (voice: string, initialImageDataUrl?: string | null) => {
      if (wsRef.current) stop();
      setStatus('connecting');
      setIsMuted(false);
      isMutedRef.current = false;

      try {
        if (!navigator.mediaDevices?.getUserMedia) {
          throw Object.assign(new Error('Microphone access needs HTTPS or localhost.'), {
            name: 'NotSupportedError',
          });
        }
        const micStream = await navigator.mediaDevices.getUserMedia({
          audio: {
            channelCount: 1,
            sampleRate: 16000,
            echoCancellation: true,
            noiseSuppression: true,
            autoGainControl: true,
          },
        });
        micStreamRef.current = micStream;

        // Browsers often ignore a requested 16 kHz capture rate, so resample later.
        const inputCtx = new AudioContext();
        inputCtxRef.current = inputCtx;
        const outputCtx = new AudioContext({ sampleRate: 24000 });
        outputCtxRef.current = outputCtx;
        if (inputCtx.state === 'suspended') {
          await inputCtx.resume().catch(() => {});
        }
        if (outputCtx.state === 'suspended') {
          await outputCtx.resume().catch(() => {});
        }

        const proto = window.location.protocol === 'https:' ? 'wss' : 'ws';
        const ws = new WebSocket(`${proto}://${window.location.host}/live?voice=${encodeURIComponent(voice)}`);
        wsRef.current = ws;

        ws.onopen = () => {
          const source = inputCtx.createMediaStreamSource(micStream);
          const processor = inputCtx.createScriptProcessor(4096, 1, 1);
          processorRef.current = processor;

          const silentGain = inputCtx.createGain();
          silentGain.gain.value = 0;
          silentGainRef.current = silentGain;
          source.connect(processor);
          processor.connect(silentGain);
          silentGain.connect(inputCtx.destination);

          processor.onaudioprocess = (event) => {
            if (ws.readyState !== WebSocket.OPEN) return;
            const channel = event.inputBuffer.getChannelData(0);

            let sum = 0;
            for (let i = 0; i < channel.length; i += 8) {
              sum += channel[i] * channel[i];
            }
            const rms = Math.sqrt(sum / (channel.length / 8));
            setMicLevel(isMutedRef.current ? 0 : Math.min(1, rms * 5.5));

            const pcm = isMutedRef.current
              ? new Float32Array(Math.max(1, Math.round(channel.length * (16000 / inputCtx.sampleRate))))
              : resampleFloat32(channel, inputCtx.sampleRate, 16000);
            ws.send(JSON.stringify({ type: 'audio', audio: float32ToPcmBase64(pcm) }));
          };
        };

        ws.onmessage = (event) => {
          try {
            const msg = JSON.parse(event.data) as {
              type?: string;
              data?: string;
              text?: string;
              message?: string;
              actions?: PhoneAction[];
              annotations?: ScreenAnnotation[];
              replace?: boolean;
            };

            if (msg.type === 'ready') {
              setStatus('connected');
              if (initialImageDataUrl) {
                ws.send(
                  JSON.stringify({
                    type: 'video',
                    video: initialImageDataUrl,
                    mimeType: 'image/jpeg',
                  })
                );
                lastFrameSentRef.current = Date.now();
              }
            } else if (msg.type === 'audio' && msg.data) {
              playChunk(msg.data);
            } else if (msg.type === 'interrupted') {
              clearPlayback();
            } else if (msg.type === 'input_transcript' && msg.text) {
              callbacksRef.current.onInputTranscript(msg.text);
            } else if (msg.type === 'output_transcript' && msg.text) {
              callbacksRef.current.onOutputTranscript(msg.text);
            } else if (msg.type === 'turn_complete') {
              callbacksRef.current.onTurnComplete();
            } else if (msg.type === 'phone_actions' && Array.isArray(msg.actions)) {
              callbacksRef.current.onPhoneActions(msg.actions);
            } else if (msg.type === 'annotations' && Array.isArray(msg.annotations)) {
              callbacksRef.current.onAnnotations(msg.annotations, Boolean(msg.replace ?? true));
            } else if (msg.type === 'clear_overlays') {
              callbacksRef.current.onClearOverlays();
            } else if (msg.type === 'error') {
              callbacksRef.current.onError(msg.message || 'Live voice session error.');
              setStatus('error');
            } else if (msg.type === 'closed') {
              stop();
            }
          } catch {
            // ignore malformed
          }
        };

        ws.onerror = () => {
          callbacksRef.current.onError('Could not connect to Gemini Live voice.');
          setStatus('error');
        };

        ws.onclose = () => {
          if (wsRef.current === ws) stop();
        };
      } catch (err) {
        const name = err instanceof Error ? err.name : '';
        const message =
          name === 'NotAllowedError'
            ? 'Microphone permission denied. Allow mic access, then try again.'
            : name === 'NotFoundError'
              ? 'No microphone was found on this device.'
              : name === 'NotSupportedError' || name === 'NotReadableError'
                ? err instanceof Error && err.message.includes('HTTPS')
                  ? err.message
                  : 'This browser could not start the microphone. Try Chrome or Safari and allow mic access.'
                : err instanceof Error
                  ? err.message
                  : 'Failed to start live voice.';
        callbacksRef.current.onError(message);
        stop();
        setStatus('error');
      }
    },
    [clearPlayback, playChunk, stop]
  );

  const sendFrame = useCallback((dataUrl: string, force = false) => {
    const ws = wsRef.current;
    if (!ws || ws.readyState !== WebSocket.OPEN) return;
    const now = Date.now();
    if (!force && now - lastFrameSentRef.current < 1000) return;
    lastFrameSentRef.current = now;
    ws.send(JSON.stringify({ type: 'video', video: dataUrl, mimeType: 'image/jpeg' }));
  }, []);

  const sendText = useCallback((text: string) => {
    const ws = wsRef.current;
    if (!ws || ws.readyState !== WebSocket.OPEN) return false;
    ws.send(JSON.stringify({ type: 'text', text }));
    return true;
  }, []);

  const interrupt = useCallback(() => {
    clearPlayback();
    const ws = wsRef.current;
    if (ws && ws.readyState === WebSocket.OPEN) {
      ws.send(JSON.stringify({ type: 'interrupt' }));
    }
  }, [clearPlayback]);

  const toggleMute = useCallback(() => {
    setIsMuted((prev) => !prev);
  }, []);

  const setSpeakReplies = useCallback((enabled: boolean) => {
    speakRepliesRef.current = enabled;
    if (!enabled) clearPlayback();
  }, [clearPlayback]);

  useEffect(() => {
    return () => stop();
  }, [stop]);

  return {
    status,
    isMuted,
    isSpeaking,
    micLevel,
    start,
    stop,
    sendFrame,
    sendText,
    interrupt,
    toggleMute,
    setSpeakReplies,
  };
}
