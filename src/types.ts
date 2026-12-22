export type AnnotationType = 'tap' | 'box' | 'arrow' | 'text';

export interface ScreenAnnotation {
  id: string;
  type: AnnotationType;
  label: string;
  detail?: string;
  x: number;
  y: number;
  width?: number;
  height?: number;
  toX?: number;
  toY?: number;
  step?: number;
  targetText?: string;
}

export type PhoneAppId =
  | 'home'
  | 'camera'
  | 'instagram'
  | 'story_picker'
  | 'story_editor'
  | 'photos'
  | 'settings'
  | 'real_screen';

export type PhoneActionType =
  | 'open_camera'
  | 'flip_camera'
  | 'snap_photo'
  | 'close_app'
  | 'open_instagram'
  | 'open_story_picker'
  | 'select_latest_photo'
  | 'add_text'
  | 'add_sticker'
  | 'move_text'
  | 'move_sticker'
  | 'post_story'
  | 'open_photos'
  | 'open_settings'
  | 'highlight';

export interface PhoneAction {
  type: PhoneActionType;
  text?: string;
  sticker?: 'sparkles' | 'stars' | 'bolt' | 'fire';
  x?: number;
  y?: number;
}

export interface StorySticker {
  id: string;
  kind: 'sparkles' | 'stars' | 'bolt' | 'fire';
  x: number; // percent 0..100
  y: number; // percent 0..100
  scale: number;
}

export interface StoryTextOverlay {
  text: string;
  x: number; // percent 0..100
  y: number; // percent 0..100
  style: 'classic' | 'pill' | 'neon';
}

export interface PostedStory {
  id: string;
  imageUrl: string;
  textOverlay: StoryTextOverlay | null;
  stickers: StorySticker[];
  postedAt: number;
}

export interface VoiceOption {
  id: string;
  displayName: string;
  description: string;
  gender?: string;
}

export interface SavedTranscriptItem {
  id: string;
  role: 'user' | 'assistant';
  text: string;
  timestamp: number;
  actionsCount?: number;
}

export interface SavedSession {
  id: string;
  title: string;
  createdAt: number;
  updatedAt: number;
  durationSec: number;
  messages: SavedTranscriptItem[];
}
