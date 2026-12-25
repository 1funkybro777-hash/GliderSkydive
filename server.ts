import 'dotenv/config';
import express, { Request, Response } from 'express';
import http from 'http';
import path from 'path';
import fs from 'fs';
import { fileURLToPath } from 'url';
import { WebSocketServer, WebSocket } from 'ws';
import {
  GoogleGenAI,
  LiveServerMessage,
  Modality,
  FunctionDeclaration,
  Type,
} from '@google/genai';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);

const PORT = Number(process.env.PORT || 3000);
const isProduction = process.env.NODE_ENV === 'production';

// Shared standard client for Interactions API (gemini-helium)
const ai = new GoogleGenAI({
  apiKey: process.env.GEMINI_API_KEY,
  httpOptions: {
    headers: {
      'User-Agent': 'aistudio-build',
    },
  },
});

// Dedicated v1beta client for Live API (gemini-4-live)
const liveAi = new GoogleGenAI({
  apiKey: process.env.GEMINI_API_KEY,
  apiVersion: 'v1beta',
  httpOptions: {
    headers: {
      'User-Agent': 'aistudio-build',
    },
  },
});

// Dedicated v1beta client for TTS (gemini-3.8-flash-lite-tts)
const audioAi = new GoogleGenAI({
  apiKey: process.env.GEMINI_API_KEY,
  apiVersion: 'v1beta',
  httpOptions: {
    headers: {
      'User-Agent': 'aistudio-build',
    },
  },
});

const CURATED_VOICES = [
  { id: 'Zephyr', displayName: 'Zephyr', description: 'Crisp, calm, balanced copilot', gender: 'female' },
  { id: 'Puck', displayName: 'Puck', description: 'Fast, upbeat, responsive guide', gender: 'male' },
  { id: 'Kore', displayName: 'Kore', description: 'Clear, steady, articulate tone', gender: 'female' },
  { id: 'Charon', displayName: 'Charon', description: 'Deep, grounded, reassuring voice', gender: 'male' },
  { id: 'Fenrir', displayName: 'Fenrir', description: 'Direct, focused, technical style', gender: 'male' },
];

const ANALYZE_SCHEMA = {
  type: 'object',
  properties: {
    goal: {
      type: 'string',
      description: 'Short 3-6 word title describing the user goal on this screen.',
    },
    summary: {
      type: 'string',
      description: 'Short, friendly spoken-ready reply (1-2 sentences).',
    },
    annotations: {
      type: 'array',
      description: 'Visual overlay markers to draw on top of the screenshot using normalized 0-1000 coordinates.',
      items: {
        type: 'object',
        properties: {
          id: { type: 'string' },
          type: { type: 'string', enum: ['tap', 'box', 'arrow', 'text'] },
          label: { type: 'string' },
          detail: { type: 'string' },
          x: { type: 'number' },
          y: { type: 'number' },
          width: { type: 'number' },
          height: { type: 'number' },
          toX: { type: 'number' },
          toY: { type: 'number' },
          step: { type: 'number' },
          targetText: { type: 'string' },
        },
        required: ['id', 'type', 'label', 'x', 'y'],
      },
    },
    steps: {
      type: 'array',
      items: {
        type: 'object',
        properties: {
          id: { type: 'string' },
          order: { type: 'number' },
          instruction: { type: 'string' },
          actionType: {
            type: 'string',
            enum: ['tap', 'type', 'scroll', 'toggle', 'read', 'verify'],
          },
          valueToType: { type: 'string' },
          annotationId: { type: 'string' },
        },
        required: ['id', 'order', 'instruction', 'actionType'],
      },
    },
  },
  required: ['goal', 'summary', 'annotations', 'steps'],
};

const COMMAND_SCHEMA = {
  type: 'object',
  properties: {
    reply: {
      type: 'string',
      description: 'Very brief friendly spoken acknowledgement (2-8 words, e.g. "Opening camera" or "Adding Let\'s ride").',
    },
    actions: {
      type: 'array',
      description: 'Ordered sequence of actions for the Glider cursor to perform on the phone right now.',
      items: {
        type: 'object',
        properties: {
          type: {
            type: 'string',
            enum: [
              'open_camera',
              'flip_camera',
              'snap_photo',
              'close_app',
              'open_instagram',
              'open_story_picker',
              'select_latest_photo',
              'add_text',
              'add_sticker',
              'move_text',
              'move_sticker',
              'post_story',
              'open_photos',
              'open_settings',
              'highlight',
            ],
          },
          text: {
            type: 'string',
            description: 'Text content for add_text (e.g. "Let\'s ride") or label for highlight.',
          },
          sticker: {
            type: 'string',
            enum: ['sparkles', 'stars', 'bolt', 'fire'],
            description: 'Sticker type when type is add_sticker.',
          },
          x: {
            type: 'number',
            description: 'Target X coordinate (0-1000) for move_text, move_sticker, or highlight.',
          },
          y: {
            type: 'number',
            description: 'Target Y coordinate (0-1000) for move_text, move_sticker, or highlight.',
          },
        },
        required: ['type'],
      },
    },
  },
  required: ['reply', 'actions'],
};

const PHONE_SYSTEM_INSTRUCTION = `You are Glider, a playful, lightning-fast real-time Gemini assistant living on the user's Android phone.
You control a cute white delta-wing cursor with expressive eyes that glides around the screen, taps buttons, flips the camera, takes photos, opens Instagram, picks photos, adds text & sparkle stickers, repositions items neatly, and posts stories!

Current phone apps you can control:
- Home Screen -> open_camera, open_instagram, open_photos, open_settings
- Camera -> flip_camera, snap_photo, close_app
- Instagram Feed -> open_story_picker, close_app
- Story Picker (Add to story) -> select_latest_photo, close_app
- Story Editor -> add_text (with text), add_sticker (sparkles, stars, bolt, fire), move_text (x, y in 0..1000), move_sticker (x, y in 0..1000), post_story, close_app

Rules:
- For move_text / move_sticker, when asked to "make it look good" or place near the top, use balanced coordinates like x: 240, y: 240 (top-left clean space) for text, and x: 740, y: 290 (upper right accent) for sparkles.
- You can chain multiple actions if the user asks for several things at once (e.g. "open camera and flip it around" -> [open_camera, flip_camera]).
- Keep replies ultra-crisp (2-8 words) so the experience feels instant and effortless.
- If the user is viewing an uploaded screenshot or real camera feed, use highlight with normalized 0-1000 coordinates to move the cursor right onto the target.`;

const LIVE_TOOLS: FunctionDeclaration[] = [
  {
    name: 'execute_phone_actions',
    description:
      'Moves the animated Glider cursor on the phone and executes one or more actions like opening camera, flipping camera, snapping a photo, opening Instagram, opening story picker, selecting latest photo, adding text, adding sparkles sticker, moving text/sticker, posting story, or closing app.',
    parameters: {
      type: Type.OBJECT,
      properties: {
        actions: {
          type: Type.ARRAY,
          items: {
            type: Type.OBJECT,
            properties: {
              type: {
                type: Type.STRING,
                description:
                  'One of: open_camera, flip_camera, snap_photo, close_app, open_instagram, open_story_picker, select_latest_photo, add_text, add_sticker, move_text, move_sticker, post_story, open_photos, open_settings, highlight',
              },
              text: { type: Type.STRING, description: 'Text to type or label for highlight' },
              sticker: { type: Type.STRING, description: 'sparkles, stars, bolt, or fire' },
              x: { type: Type.NUMBER, description: '0-1000 normalized X position' },
              y: { type: Type.NUMBER, description: '0-1000 normalized Y position' },
            },
            required: ['type'],
          },
        },
      },
      required: ['actions'],
    },
  },
  {
    name: 'annotate_screen',
    description:
      'Moves the Glider cursor and highlights visual target markers directly on top of a real screenshot or camera frame (normalized 0-1000 coordinates).',
    parameters: {
      type: Type.OBJECT,
      properties: {
        annotations: {
          type: Type.ARRAY,
          items: {
            type: Type.OBJECT,
            properties: {
              id: { type: Type.STRING },
              type: { type: Type.STRING, description: 'tap, box, arrow, or text' },
              label: { type: Type.STRING },
              x: { type: Type.NUMBER },
              y: { type: Type.NUMBER },
              width: { type: Type.NUMBER },
              height: { type: Type.NUMBER },
              step: { type: Type.NUMBER },
            },
            required: ['id', 'type', 'label', 'x', 'y'],
          },
        },
        replace: { type: Type.BOOLEAN },
      },
      required: ['annotations'],
    },
  },
  {
    name: 'clear_overlays',
    description: 'Clears visual highlight markers from the screen.',
    parameters: {
      type: Type.OBJECT,
      properties: { reason: { type: Type.STRING } },
    },
  },
];

function extractGeminiError(err: unknown): { status: number; message: string } {
  const raw = err instanceof Error ? err.message : String(err);
  if (raw.includes('API_KEY_INVALID') || raw.includes('PERMISSION_DENIED') || raw.includes('403')) {
    return {
      status: 403,
      message: 'Your Gemini API key is missing or invalid. Check it in Settings > Secrets.',
    };
  }
  if (raw.includes('RESOURCE_EXHAUSTED') || raw.includes('429')) {
    return {
      status: 429,
      message: 'Gemini API rate limit reached. Wait a moment or check billing in Settings > Secrets.',
    };
  }
  if (raw.includes('NOT_FOUND') || raw.includes('404')) {
    return {
      status: 404,
      message: 'Requested Gemini model endpoint was not found. Please retry shortly.',
    };
  }
  return {
    status: 500,
    message: raw || 'Unexpected error communicating with Gemini API.',
  };
}

function clampCoord(n: unknown, fallback = 500): number {
  const num = Number(n);
  if (!Number.isFinite(num)) return fallback;
  return Math.max(0, Math.min(1000, Math.round(num)));
}

function normalizeAnnotations(list: unknown): Array<Record<string, unknown>> {
  if (!Array.isArray(list)) return [];
  return list.slice(0, 12).map((item, idx) => {
    const a = (item && typeof item === 'object' ? item : {}) as Record<string, unknown>;
    const rawType = String(a.type || 'tap');
    const type = ['tap', 'box', 'arrow', 'text'].includes(rawType) ? rawType : 'tap';
    return {
      id: String(a.id || `ann-${idx + 1}`),
      type,
      label: String(a.label || `Target ${idx + 1}`).slice(0, 60),
      detail: a.detail ? String(a.detail).slice(0, 200) : undefined,
      x: clampCoord(a.x, 500),
      y: clampCoord(a.y, 500),
      width: a.width !== undefined ? clampCoord(a.width, 160) : undefined,
      height: a.height !== undefined ? clampCoord(a.height, 80) : undefined,
      toX: a.toX !== undefined ? clampCoord(a.toX, 600) : undefined,
      toY: a.toY !== undefined ? clampCoord(a.toY, 600) : undefined,
      step: typeof a.step === 'number' && Number.isFinite(a.step) ? a.step : undefined,
    };
  });
}

const VALID_PHONE_ACTIONS = new Set([
  'open_camera',
  'flip_camera',
  'snap_photo',
  'close_app',
  'open_instagram',
  'open_story_picker',
  'select_latest_photo',
  'add_text',
  'add_sticker',
  'move_text',
  'move_sticker',
  'post_story',
  'open_photos',
  'open_settings',
  'highlight',
]);

function normalizeActions(list: unknown): Array<Record<string, unknown>> {
  if (!Array.isArray(list)) return [];
  return list
    .map((item) => {
      const a = (item && typeof item === 'object' ? item : {}) as Record<string, unknown>;
      const type = String(a.type || '');
      if (!VALID_PHONE_ACTIONS.has(type)) return null;
      return {
        type,
        text: a.text ? String(a.text).slice(0, 120) : undefined,
        sticker: a.sticker ? String(a.sticker) : undefined,
        x: a.x !== undefined ? clampCoord(a.x, 500) : undefined,
        y: a.y !== undefined ? clampCoord(a.y, 500) : undefined,
      };
    })
    .filter(Boolean) as Array<Record<string, unknown>>;
}

const app = express();
app.use(express.json({ limit: '15mb' }));

app.get('/api/health', (_req: Request, res: Response) => {
  res.json({ ok: true, hasKey: Boolean(process.env.GEMINI_API_KEY), version: '0.2.0' });
});

app.get('/api/voices', async (_req: Request, res: Response) => {
  res.json({ voices: CURATED_VOICES });
});

// Serve real native Android Kotlin + GitHub Actions files so users can inspect/copy before exporting
const ANDROID_SOURCE_PATHS = [
  '.github/workflows/android-build.yml',
  'android-app/README.md',
  'android-app/local.properties.example',
  'android-app/settings.gradle.kts',
  'android-app/build.gradle.kts',
  'android-app/gradle.properties',
  'android-app/app/build.gradle.kts',
  'android-app/app/src/main/AndroidManifest.xml',
  'android-app/app/src/main/res/xml/accessibility_service_config.xml',
  'android-app/app/src/main/res/values/strings.xml',
  'android-app/app/src/main/res/values/themes.xml',
  'android-app/app/src/main/java/com/glider/agent/MainActivity.kt',
  'android-app/app/src/main/java/com/glider/agent/GliderAgentService.kt',
  'android-app/app/src/main/java/com/glider/agent/GliderOverlayManager.kt',
  'android-app/app/src/main/java/com/glider/agent/GliderDrawOverlayView.kt',
  'android-app/app/src/main/java/com/glider/agent/GliderShapeMath.kt',
  'android-app/app/src/main/java/com/glider/agent/GliderAccessibilityService.kt',
  'android-app/app/src/main/java/com/glider/agent/GeminiLiveClient.kt',
  'android-app/app/src/main/java/com/glider/agent/ApiKeyStore.kt',
];

app.get('/api/android-files', (_req: Request, res: Response) => {
  const rootDir = process.cwd();
  const files = ANDROID_SOURCE_PATHS.map((relPath) => {
    const abs = path.resolve(rootDir, relPath);
    if (!abs.startsWith(rootDir) || !fs.existsSync(abs)) return null;
    const content = fs.readFileSync(abs, 'utf-8');
    return { path: relPath, name: path.basename(relPath), content, bytes: Buffer.byteLength(content, 'utf-8') };
  }).filter(Boolean);
  res.json({ files });
});

// Fast natural-language command planner for the floating Glider cursor
app.post('/api/command', async (req: Request, res: Response) => {
  try {
    if (!process.env.GEMINI_API_KEY) {
      res.status(503).json({
        error: 'GEMINI_API_KEY is not configured. Please add it in Settings > Secrets.',
      });
      return;
    }

    const { prompt, currentApp, cameraFacing, photoCount, storyHasText, storyText, imageBase64 } =
      req.body ?? {};
    const cleanPrompt = String(prompt || '').trim();
    if (!cleanPrompt) {
      res.status(400).json({ error: 'Command prompt is required.' });
      return;
    }

    const stateSummary = `Current screen: ${String(currentApp || 'home')}. Camera facing: ${String(
      cameraFacing || 'environment'
    )}. Photos in gallery: ${Number(photoCount || 0)}. Story text currently shown: ${
      storyHasText ? `"${String(storyText || '')}"` : 'none'
    }.`;

    const inputBlocks: Array<
      | { type: 'image'; mime_type: string; data: string }
      | { type: 'text'; text: string }
    > = [];

    if (imageBase64 && typeof imageBase64 === 'string') {
      const cleanBase64 = imageBase64.includes(',') ? imageBase64.split(',')[1] : imageBase64;
      inputBlocks.push({
        type: 'image',
        mime_type: 'image/jpeg',
        data: cleanBase64,
      });
    }

    inputBlocks.push({
      type: 'text',
      text: `${stateSummary}\n\nUser command: "${cleanPrompt}"`,
    });

    const interaction = await ai.interactions.create({
      model: 'gemini-helium',
      system_instruction: PHONE_SYSTEM_INSTRUCTION,
      input: inputBlocks,
      response_format: {
        type: 'text',
        mime_type: 'application/json',
        schema: COMMAND_SCHEMA,
      },
      generation_config: {
        thinking_level: 'minimal',
      },
      store: false,
    });

    const rawText = interaction.output_text?.trim() || '{}';
    let parsed: Record<string, unknown>;
    try {
      parsed = JSON.parse(rawText);
    } catch {
      parsed = { reply: 'Got it', actions: [] };
    }

    res.json({
      reply: String(parsed.reply || 'On it'),
      actions: normalizeActions(parsed.actions),
    });
  } catch (err) {
    const info = extractGeminiError(err);
    console.error('[api/command]', err);
    res.status(info.status).json({ error: info.message });
  }
});

// Screenshot visual overlay analyzer (real uploaded screenshots / camera snaps)
app.post('/api/analyze', async (req: Request, res: Response) => {
  try {
    if (!process.env.GEMINI_API_KEY) {
      res.status(503).json({
        error: 'GEMINI_API_KEY is not configured. Please add it in Settings > Secrets.',
      });
      return;
    }

    const { imageBase64, mimeType, prompt } = req.body ?? {};
    const userPrompt = String(prompt || '').trim();
    if (!userPrompt && !imageBase64) {
      res.status(400).json({ error: 'Please provide an image or a prompt.' });
      return;
    }

    const inputBlocks: Array<
      | { type: 'image'; mime_type: string; data: string }
      | { type: 'text'; text: string }
    > = [];

    if (imageBase64 && typeof imageBase64 === 'string') {
      const cleanBase64 = imageBase64.includes(',') ? imageBase64.split(',')[1] : imageBase64;
      inputBlocks.push({
        type: 'image',
        mime_type: typeof mimeType === 'string' && mimeType.startsWith('image/') ? mimeType : 'image/jpeg',
        data: cleanBase64,
      });
    }

    inputBlocks.push({
      type: 'text',
      text: userPrompt || 'Highlight the key interactive elements on this screen and tell me what to tap first.',
    });

    const interaction = await ai.interactions.create({
      model: 'gemini-helium',
      system_instruction: `${PHONE_SYSTEM_INSTRUCTION}\n\nReturn normalized 0-1000 coordinates for annotations matching exact visible UI centers.`,
      input: inputBlocks,
      response_format: {
        type: 'text',
        mime_type: 'application/json',
        schema: ANALYZE_SCHEMA,
      },
      generation_config: {
        thinking_level: 'low',
      },
      store: false,
    });

    const rawText = interaction.output_text?.trim() || '{}';
    let parsed: Record<string, unknown>;
    try {
      parsed = JSON.parse(rawText);
    } catch {
      parsed = { goal: 'Screen guide', summary: rawText, annotations: [], steps: [] };
    }

    res.json({
      goal: String(parsed.goal || 'Screen guide'),
      summary: String(parsed.summary || 'Ready.'),
      annotations: normalizeAnnotations(parsed.annotations),
      steps: Array.isArray(parsed.steps) ? parsed.steps : [],
    });
  } catch (err) {
    const info = extractGeminiError(err);
    console.error('[api/analyze]', err);
    res.status(info.status).json({ error: info.message });
  }
});

// Synthesize speech via Gemini TTS
app.post('/api/tts', async (req: Request, res: Response) => {
  try {
    if (!process.env.GEMINI_API_KEY) {
      res.status(503).json({
        error: 'GEMINI_API_KEY is not configured. Check Settings > Secrets.',
      });
      return;
    }

    const { text, voice } = req.body ?? {};
    const cleanText = String(text || '').trim().slice(0, 1200);
    if (!cleanText) {
      res.status(400).json({ error: 'Text is required.' });
      return;
    }

    const safeVoice = CURATED_VOICES.some((v) => v.id === voice) ? voice : 'Zephyr';

    const interaction = await audioAi.interactions.create({
      model: 'gemini-3.8-flash-lite-tts',
      input: [
        {
          type: 'text',
          text: cleanText,
          annotations: [
            {
              type: 'speech_metadata',
              style: 'Friendly, quick, upbeat mobile voice assistant',
            },
          ],
        },
      ],
      response_format: { type: 'audio' },
      generation_config: {
        speech_config: [{ language: 'en-US', voice: safeVoice }],
      },
      store: false,
    });

    const audio = interaction.output_audio;
    if (!audio?.data) {
      res.status(502).json({ error: 'No audio returned from Gemini TTS.' });
      return;
    }

    res.json({
      audioBase64: audio.data,
      mimeType: audio.mime_type || 'audio/wav',
    });
  } catch (err) {
    const info = extractGeminiError(err);
    console.error('[api/tts]', err);
    res.status(info.status).json({ error: info.message });
  }
});

async function startServer() {
  const server = http.createServer(app);
  const wss = new WebSocketServer({ server, path: '/live' });

  wss.on('connection', async (clientWs: WebSocket, req) => {
    const reqUrl = new URL(req.url || '/live', `http://localhost:${PORT}`);
    const requestedVoice = reqUrl.searchParams.get('voice') || 'Zephyr';
    const voiceName = CURATED_VOICES.some((v) => v.id === requestedVoice)
      ? requestedVoice
      : 'Zephyr';

    if (!process.env.GEMINI_API_KEY) {
      clientWs.send(
        JSON.stringify({
          type: 'error',
          message: 'GEMINI_API_KEY is not configured. Check Settings > Secrets.',
        })
      );
      clientWs.close();
      return;
    }

    let closed = false;
    let lastFrameTs = 0;

    const sendSafe = (payload: Record<string, unknown>) => {
      if (!closed && clientWs.readyState === WebSocket.OPEN) {
        clientWs.send(JSON.stringify(payload));
      }
    };

    try {
      const session = await liveAi.live.connect({
        model: 'gemini-4-live',
        config: {
          responseModalities: [Modality.AUDIO],
          speechConfig: {
            voiceConfig: { prebuiltVoiceConfig: { voiceName } },
          },
          inputAudioTranscription: {},
          outputAudioTranscription: {},
          tools: [{ functionDeclarations: LIVE_TOOLS }],
          systemInstruction: `${PHONE_SYSTEM_INSTRUCTION}

Live voice mode:
- Whenever the user asks to do something on the phone (open camera, flip it, snap a pic, close it, open Instagram, go to story, select last photo, add text, add sparkles, move text, post story), IMMEDIATELY call execute_phone_actions with the exact action list AND speak a very short friendly confirmation (2-5 words).
- When looking at a real uploaded screenshot or external camera feed, call annotate_screen to move the Glider cursor onto the target element.`,
        },
        callbacks: {
          onopen: () => {
            sendSafe({ type: 'ready', voice: voiceName });
          },
          onmessage: (message: LiveServerMessage) => {
            const content = message.serverContent;

            if (content?.inputTranscription?.text) {
              sendSafe({ type: 'input_transcript', text: content.inputTranscription.text });
            }
            if (content?.outputTranscription?.text) {
              sendSafe({ type: 'output_transcript', text: content.outputTranscription.text });
            }

            for (const part of content?.modelTurn?.parts ?? []) {
              if (part.inlineData?.data) {
                sendSafe({ type: 'audio', data: part.inlineData.data });
              }
            }

            if (content?.interrupted) {
              sendSafe({ type: 'interrupted' });
            }
            if (content?.turnComplete) {
              sendSafe({ type: 'turn_complete' });
            }

            for (const call of message.toolCall?.functionCalls ?? []) {
              const args = (call.args ?? {}) as Record<string, unknown>;
              if (call.name === 'execute_phone_actions') {
                sendSafe({
                  type: 'phone_actions',
                  actions: normalizeActions(args.actions),
                });
                session.sendToolResponse({
                  functionResponses: [
                    {
                      id: call.id,
                      name: call.name,
                      response: { status: 'executed' },
                    },
                  ],
                });
              } else if (call.name === 'annotate_screen') {
                sendSafe({
                  type: 'annotations',
                  annotations: normalizeAnnotations(args.annotations),
                  replace: Boolean(args.replace ?? true),
                });
                session.sendToolResponse({
                  functionResponses: [
                    {
                      id: call.id,
                      name: call.name,
                      response: { status: 'displayed' },
                    },
                  ],
                });
              } else if (call.name === 'clear_overlays') {
                sendSafe({ type: 'clear_overlays' });
                session.sendToolResponse({
                  functionResponses: [
                    {
                      id: call.id,
                      name: call.name,
                      response: { status: 'cleared' },
                    },
                  ],
                });
              }
            }
          },
          onerror: (err) => {
            console.error('[live] error:', err);
            sendSafe({ type: 'error', message: err?.message || 'Live session error.' });
          },
          onclose: () => {
            if (!closed) sendSafe({ type: 'closed' });
          },
        },
      });

      clientWs.on('message', (raw) => {
        if (closed) return;
        try {
          const msg = JSON.parse(raw.toString()) as {
            type?: string;
            audio?: string;
            video?: string;
            mimeType?: string;
            text?: string;
          };
          if (msg.type === 'audio' && msg.audio) {
            session.sendRealtimeInput({
              audio: { data: msg.audio, mimeType: 'audio/pcm;rate=16000' },
            });
          } else if (msg.type === 'video' && msg.video) {
            const now = Date.now();
            if (now - lastFrameTs < 950) return;
            lastFrameTs = now;
            const cleanBase64 = msg.video.includes(',') ? msg.video.split(',')[1] : msg.video;
            session.sendRealtimeInput({
              video: { data: cleanBase64, mimeType: msg.mimeType || 'image/jpeg' },
            });
          } else if (msg.type === 'text' && msg.text) {
            session.sendRealtimeInput({ text: String(msg.text) });
          } else if (msg.type === 'interrupt') {
            try {
              session.sendRealtimeInput({ audioStreamEnd: true });
            } catch {
              // ignore interrupt failures
            }
            sendSafe({ type: 'interrupted' });
          }
        } catch (err) {
          console.error('[live] parse error:', err);
        }
      });

      const cleanup = () => {
        if (closed) return;
        closed = true;
        try {
          session.close();
        } catch {
          // ignore
        }
      };

      clientWs.on('close', cleanup);
      clientWs.on('error', cleanup);
    } catch (err) {
      const info = extractGeminiError(err);
      console.error('[live] connect failed:', err);
      sendSafe({ type: 'error', message: info.message });
      clientWs.close();
    }
  });

  if (!isProduction) {
    const { createServer: createViteServer } = await import('vite');
    const vite = await createViteServer({
      server: { middlewareMode: true },
      appType: 'spa',
    });
    app.use(vite.middlewares);
  } else {
    const distCandidates = [
      path.resolve(__dirname),
      path.resolve(__dirname, 'dist'),
      path.resolve(process.cwd(), 'dist'),
    ];
    const distDir = distCandidates.find((dir) => fs.existsSync(path.join(dir, 'index.html')));
    if (distDir) {
      app.use(express.static(distDir));
      app.get('*', (_req, res) => {
        res.sendFile(path.join(distDir, 'index.html'));
      });
    } else {
      app.get('*', (_req, res) => {
        res.status(404).send('Build output not found.');
      });
    }
  }

  server.listen(PORT, '0.0.0.0', () => {
    console.log(`Glider server running at http://localhost:${PORT}`);
  });
}

startServer().catch((err) => {
  console.error('Failed to start server:', err);
  process.exit(1);
});
