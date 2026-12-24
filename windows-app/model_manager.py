"""
Multi-Model Registry, Compatibility Checker & Smart Fallback Manager for Glider Desktop.

Separates Gemini models strictly by real Google API surface compatibility:
  - LIVE track (`BidiGenerateContent` WebSocket): native audio + video + function calling
      1. gemini-4-live                  (default primary; fast BLOCKING or beta LOW thinking)
      2. gemini-live-1                  (GA upgrade; user-only context seeding on Bidi WS)
      3. gemini-3.8-live                (legacy; NO thinkingLevel support)
      4. gemini-3.1-flash-live-preview  (legacy preview; sync BLOCKING tools only)
  - REST track (`generateContent`): vision grounding, verify_action, canvas bounds, AI sketching
      1. gemini-helium                  (default primary; thinkingLevel='minimal')
      2. gemini-4-hydrogen              (fallback 1; thinkingLevel='low', no 'minimal')
      3. gemini-3.5-flash-lite          (fallback 2; ultra-fast thinkingLevel='minimal')
      4. gemini-3.8-flash               (fallback 3; thinkingLevel='low')

Note: Google AI Studio explicitly marks `gemini-helium` and `gemini-4-hydrogen` as
Live API: Not supported / Audio generation: Not supported — they run on the REST track.
"""

from __future__ import annotations

import threading
import time
import urllib.parse
from dataclasses import dataclass, field
from typing import Any, Callable, Dict, List, Optional, Tuple

import requests


@dataclass(frozen=True)
class ModelSpec:
    id: str
    display_name: str
    track: str  # "live" | "rest"
    supports_live_ws: bool
    supports_audio_out: bool
    supports_video: bool
    supports_tools: bool
    supports_thinking_level: bool = False
    supports_history_model_turns: bool = False
    sync_tools_only: bool = False
    fast_thinking_level: str = ""  # "" means omit thinkingConfig
    badge: str = ""
    note: str = ""


BUILTIN_LIVE_MODELS: Tuple[ModelSpec, ...] = (
    ModelSpec(
        id="gemini-4-live",
        display_name="Gemini 4 Live",
        track="live",
        supports_live_ws=True,
        supports_audio_out=True,
        supports_video=True,
        supports_tools=True,
        supports_thinking_level=True,
        supports_history_model_turns=True,
        fast_thinking_level="",
        badge="WS · Audio · Video · Tools",
        note="Default fast BidiGenerateContent model (Free & Paid tiers).",
    ),
    ModelSpec(
        id="gemini-live-1",
        display_name="Gemini Live 1",
        track="live",
        supports_live_ws=True,
        supports_audio_out=True,
        supports_video=True,
        supports_tools=True,
        supports_thinking_level=True,
        supports_history_model_turns=False,
        fast_thinking_level="",
        badge="WS · Audio · Video · Tools · GA",
        note="Recommended GA upgrade; separate RPM/TPM quota bucket.",
    ),
    ModelSpec(
        id="gemini-3.8-live",
        display_name="Gemini 3.8 Live",
        track="live",
        supports_live_ws=True,
        supports_audio_out=True,
        supports_video=True,
        supports_tools=True,
        supports_thinking_level=False,
        supports_history_model_turns=True,
        fast_thinking_level="",
        badge="WS · Audio · Video · Tools",
        note="Previous-gen Live model (no thinkingLevel, 30 voices).",
    ),
    ModelSpec(
        id="gemini-3.1-flash-live-preview",
        display_name="Gemini 3.1 Flash Live",
        track="live",
        supports_live_ws=True,
        supports_audio_out=True,
        supports_video=False,
        supports_tools=True,
        supports_thinking_level=False,
        supports_history_model_turns=True,
        sync_tools_only=True,
        fast_thinking_level="",
        badge="WS · Legacy · Sync Tools",
        note="Legacy preview (sync tools only; shutdown Mar 31, 2027).",
    ),
)

BUILTIN_REST_MODELS: Tuple[ModelSpec, ...] = (
    ModelSpec(
        id="gemini-helium",
        display_name="Gemini Helium",
        track="rest",
        supports_live_ws=False,
        supports_audio_out=False,
        supports_video=True,
        supports_tools=True,
        supports_thinking_level=True,
        fast_thinking_level="minimal",
        badge="REST · Vision · JSON · Tools",
        note="Primary vision/verify/sketch model (no Live WS audio).",
    ),
    ModelSpec(
        id="gemini-4-hydrogen",
        display_name="Gemini 4 Hydrogen",
        track="rest",
        supports_live_ws=False,
        supports_audio_out=False,
        supports_video=True,
        supports_tools=True,
        supports_thinking_level=True,
        fast_thinking_level="low",
        badge="REST · Vision · JSON · Tools",
        note="Fallback 1 for vision/verify/sketch (no Live WS; min level: low).",
    ),
    ModelSpec(
        id="gemini-3.5-flash-lite",
        display_name="Gemini 3.5 Flash-Lite",
        track="rest",
        supports_live_ws=False,
        supports_audio_out=False,
        supports_video=True,
        supports_tools=True,
        supports_thinking_level=True,
        fast_thinking_level="minimal",
        badge="REST · Fast Vision · JSON",
        note="Ultra-fast sub-second fallback for grounding & verification.",
    ),
    ModelSpec(
        id="gemini-3.8-flash",
        display_name="Gemini 3.8 Flash",
        track="rest",
        supports_live_ws=False,
        supports_audio_out=False,
        supports_video=True,
        supports_tools=True,
        supports_thinking_level=True,
        fast_thinking_level="low",
        badge="REST · Vision · JSON",
        note="Secondary flash fallback for grounding & AI sketching.",
    ),
)

DEFAULT_LIVE_PRIMARY = "gemini-4-live"
DEFAULT_LIVE_FALLBACKS = ["gemini-live-1", "gemini-3.8-live", "gemini-3.1-flash-live-preview"]
DEFAULT_REST_PRIMARY = "gemini-3.5-flash-lite"
DEFAULT_REST_FALLBACKS = ["gemini-helium", "gemini-4-hydrogen", "gemini-3.8-flash"]


def normalize_model_id(raw: str) -> str:
    clean = (raw or "").strip()
    if clean.startswith("models/"):
        clean = clean[len("models/"):]
    return clean.strip()


def full_model_name(model_id: str) -> str:
    mid = normalize_model_id(model_id)
    return f"models/{mid}" if mid else ""


def classify_error(status_code: Optional[int], message: str) -> Tuple[str, str, float]:
    """
    Classifies a Gemini API error as:
      - ("fatal", reason, 0.0)         -> invalid key / auth / permission (DO NOT fallback)
      - ("quota", reason, cooldown_s)  -> 429 / RESOURCE_EXHAUSTED / rate limit
      - ("temporary", reason, 30.0)    -> 500/502/503/504 / WS 1011 / overloaded / timeout
      - ("unsupported", reason, 600.0) -> 404 / unsupported model / not found
      - ("other", reason, 20.0)        -> transient unknown error
    """
    msg = (message or "").strip()
    low = msg.lower()

    # Check auth / API key failures FIRST so we never mask them with fallback loops.
    if status_code in (401, 403) or any(
        k in low
        for k in (
            "api_key_invalid",
            "invalid api key",
            "api key not valid",
            "permission_denied",
            "permission denied",
            "unauthenticated",
            "unauthorized",
            "forbidden",
            "http 401",
            "http 403",
        )
    ):
        return "fatal", msg[:120] or f"HTTP {status_code} auth error", 0.0

    if status_code == 429 or any(
        k in low
        for k in (
            "resource_exhausted",
            "quota",
            "rate limit",
            "rate_limit",
            "too many requests",
            "too_many_requests",
            "limit exceeded",
            "exhausted",
            "http 429",
        )
    ):
        cooldown = 300.0 if ("per day" in low or "rpd" in low or "daily" in low) else 90.0
        tag = "quota exceeded (429)" if status_code == 429 or "quota" in low else "rate limit reached"
        return "quota", tag, cooldown

    if status_code == 404 or any(
        k in low
        for k in (
            "not found",
            "does not exist",
            "not supported",
            "unknown model",
            "unsupported model",
            "http 404",
        )
    ):
        return "unsupported", "model unavailable or unsupported", 600.0

    if status_code in (500, 502, 503, 504) or any(
        k in low
        for k in (
            "unavailable",
            "overloaded",
            "temporarily",
            "timed out",
            "timeout",
            "internal error",
            "server error",
            "connection reset",
            "1011",
            "1013",
        )
    ):
        return "temporary", "temporary service error", 30.0

    return "other", (msg[:90] or "connection error"), 20.0


def rest_thinking_config(model_id: str, spec: Optional[ModelSpec] = None) -> Optional[Dict[str, str]]:
    """Returns the documented lowest-latency thinkingConfig for a REST generateContent model."""
    mid = normalize_model_id(model_id)
    if spec is None:
        spec = next((m for m in BUILTIN_REST_MODELS if m.id == mid), None)
    if spec is not None and spec.fast_thinking_level:
        return {"thinkingLevel": spec.fast_thinking_level}
    return None


@dataclass
class SwitchEvent:
    timestamp: str
    track: str
    from_model: str
    to_model: str
    reason: str

    def to_dict(self) -> Dict[str, str]:
        return {
            "t": self.timestamp,
            "track": self.track,
            "from": self.from_model,
            "to": self.to_model,
            "reason": self.reason,
        }


@dataclass
class ModelConfig:
    live_primary: str = DEFAULT_LIVE_PRIMARY
    live_fallbacks: List[str] = field(default_factory=lambda: list(DEFAULT_LIVE_FALLBACKS))
    rest_primary: str = DEFAULT_REST_PRIMARY
    rest_fallbacks: List[str] = field(default_factory=lambda: list(DEFAULT_REST_FALLBACKS))
    auto_fallback: bool = True
    auto_return_primary: bool = True
    custom_live_models: List[str] = field(default_factory=list)
    custom_rest_models: List[str] = field(default_factory=list)


class ModelManager:
    """Thread-safe model selector, cooldown tracker, availability probe & switch logger."""

    def __init__(self, settings: Optional[Dict[str, Any]] = None) -> None:
        self._lock = threading.RLock()
        self._cooldown_until: Dict[str, float] = {}
        self._availability: Dict[str, str] = {}
        self._switch_history: List[SwitchEvent] = []
        self._listeners: List[Callable[[], None]] = []
        self.active_live_model: str = DEFAULT_LIVE_PRIMARY
        self.active_rest_model: str = DEFAULT_REST_PRIMARY
        self.last_live_reason: str = "Ready"
        self.last_rest_reason: str = "Ready"
        self.config = ModelConfig()
        if settings:
            self.load_from_settings(settings)

    def add_listener(self, cb: Callable[[], None]) -> None:
        with self._lock:
            if cb not in self._listeners:
                self._listeners.append(cb)

    def remove_listener(self, cb: Callable[[], None]) -> None:
        with self._lock:
            if cb in self._listeners:
                self._listeners.remove(cb)

    def _notify(self) -> None:
        with self._lock:
            cbs = list(self._listeners)
        for cb in cbs:
            try:
                cb()
            except Exception:
                pass

    def _sanitize_list(self, items: Any, fallback_default: List[str]) -> List[str]:
        if not isinstance(items, list):
            return list(fallback_default)
        out: List[str] = []
        for x in items:
            mid = normalize_model_id(str(x))
            if mid and " " not in mid and "/" not in mid and mid not in out:
                out.append(mid)
        return out

    def load_from_settings(self, settings: Dict[str, Any]) -> None:
        custom_live = self._sanitize_list(settings.get("custom_live_models"), [])
        custom_rest = self._sanitize_list(settings.get("custom_rest_models"), [])
        live_p = normalize_model_id(str(settings.get("live_primary_model", DEFAULT_LIVE_PRIMARY))) or DEFAULT_LIVE_PRIMARY
        rest_p = normalize_model_id(str(settings.get("rest_primary_model", DEFAULT_REST_PRIMARY))) or DEFAULT_REST_PRIMARY
        live_fb = self._sanitize_list(settings.get("live_fallback_order"), DEFAULT_LIVE_FALLBACKS)
        rest_fb = self._sanitize_list(settings.get("rest_fallback_order"), DEFAULT_REST_FALLBACKS)

        valid_live = {m.id for m in BUILTIN_LIVE_MODELS} | set(custom_live)
        valid_rest = {m.id for m in BUILTIN_REST_MODELS} | set(custom_rest)
        if live_p not in valid_live:
            live_p = DEFAULT_LIVE_PRIMARY
        if rest_p not in valid_rest:
            rest_p = DEFAULT_REST_PRIMARY

        with self._lock:
            self.config = ModelConfig(
                live_primary=live_p,
                live_fallbacks=[m for m in live_fb if m in valid_live and m != live_p],
                rest_primary=rest_p,
                rest_fallbacks=[m for m in rest_fb if m in valid_rest and m != rest_p],
                auto_fallback=bool(settings.get("auto_fallback", True)),
                auto_return_primary=bool(settings.get("auto_return_primary", True)),
                custom_live_models=custom_live,
                custom_rest_models=custom_rest,
            )
            self.active_live_model = live_p
            self.active_rest_model = rest_p
        self._notify()

    def export_to_settings(self, settings: Dict[str, Any]) -> Dict[str, Any]:
        with self._lock:
            settings["live_primary_model"] = self.config.live_primary
            settings["live_fallback_order"] = list(self.config.live_fallbacks)
            settings["rest_primary_model"] = self.config.rest_primary
            settings["rest_fallback_order"] = list(self.config.rest_fallbacks)
            settings["auto_fallback"] = self.config.auto_fallback
            settings["auto_return_primary"] = self.config.auto_return_primary
            settings["custom_live_models"] = list(self.config.custom_live_models)
            settings["custom_rest_models"] = list(self.config.custom_rest_models)
        return settings

    def all_models(self, track: str) -> List[ModelSpec]:
        with self._lock:
            if track == "live":
                custom = [
                    ModelSpec(
                        id=mid,
                        display_name=mid,
                        track="live",
                        supports_live_ws=True,
                        supports_audio_out=True,
                        supports_video=True,
                        supports_tools=True,
                        supports_thinking_level=False,
                        supports_history_model_turns=False,
                        badge="WS · Custom",
                        note="User-added Live API model.",
                    )
                    for mid in self.config.custom_live_models
                    if all(b.id != mid for b in BUILTIN_LIVE_MODELS)
                ]
                return list(BUILTIN_LIVE_MODELS) + custom
            custom = [
                ModelSpec(
                    id=mid,
                    display_name=mid,
                    track="rest",
                    supports_live_ws=False,
                    supports_audio_out=False,
                    supports_video=True,
                    supports_tools=True,
                    supports_thinking_level=False,
                    fast_thinking_level="",
                    badge="REST · Custom",
                    note="User-added generateContent model.",
                )
                for mid in self.config.custom_rest_models
                if all(b.id != mid for b in BUILTIN_REST_MODELS)
            ]
            return list(BUILTIN_REST_MODELS) + custom

    def get_spec(self, model_id: str) -> Optional[ModelSpec]:
        mid = normalize_model_id(model_id)
        for m in self.all_models("live") + self.all_models("rest"):
            if m.id == mid:
                return m
        return None

    def display_name(self, model_id: str) -> str:
        spec = self.get_spec(model_id)
        return spec.display_name if spec else normalize_model_id(model_id)

    def add_custom_model(self, raw_id: str, track: str) -> Tuple[bool, str]:
        mid = normalize_model_id(raw_id)
        if not mid or " " in mid or "/" in mid:
            return False, "Enter a valid model ID without spaces or slashes."
        if track == "live" and any(m.id == mid for m in BUILTIN_REST_MODELS):
            return False, f"{mid} does not support Live WebSocket audio streaming (REST only)."
        with self._lock:
            if track == "live":
                if mid not in self.config.custom_live_models and all(m.id != mid for m in BUILTIN_LIVE_MODELS):
                    self.config.custom_live_models.append(mid)
                if mid != self.config.live_primary and mid not in self.config.live_fallbacks:
                    self.config.live_fallbacks.append(mid)
            else:
                if mid not in self.config.custom_rest_models and all(m.id != mid for m in BUILTIN_REST_MODELS):
                    self.config.custom_rest_models.append(mid)
                if mid != self.config.rest_primary and mid not in self.config.rest_fallbacks:
                    self.config.rest_fallbacks.append(mid)
        self._notify()
        return True, mid

    def set_primary(self, track: str, model_id: str, reason: str = "Manual selection") -> Tuple[bool, str]:
        mid = normalize_model_id(model_id)
        if track == "live" and any(m.id == mid for m in BUILTIN_REST_MODELS):
            return False, f"{self.display_name(mid)} supports REST generateContent only (no Live WebSocket)."
        all_ids = [m.id for m in self.all_models(track)]
        if mid not in all_ids:
            return False, f"Unknown {track} model: {mid}"
        with self._lock:
            if track == "live":
                old_p = self.config.live_primary
                self.config.live_primary = mid
                self.config.live_fallbacks = [m for m in self.config.live_fallbacks if m != mid]
                if old_p != mid and old_p in all_ids and old_p not in self.config.live_fallbacks:
                    self.config.live_fallbacks.insert(0, old_p)
                prev_active = self.active_live_model
                self.active_live_model = mid
                self.last_live_reason = reason
            else:
                old_p = self.config.rest_primary
                self.config.rest_primary = mid
                self.config.rest_fallbacks = [m for m in self.config.rest_fallbacks if m != mid]
                if old_p != mid and old_p in all_ids and old_p not in self.config.rest_fallbacks:
                    self.config.rest_fallbacks.insert(0, old_p)
                prev_active = self.active_rest_model
                self.active_rest_model = mid
                self.last_rest_reason = reason
            if prev_active != mid:
                self._record_switch_locked(track, prev_active, mid, reason)
        self._notify()
        return True, mid

    def set_fallback_order(self, track: str, ordered_ids: List[str]) -> None:
        valid = {m.id for m in self.all_models(track)}
        with self._lock:
            primary = self.config.live_primary if track == "live" else self.config.rest_primary
            clean = [normalize_model_id(x) for x in ordered_ids]
            dedup = []
            for mid in clean:
                if mid in valid and mid != primary and mid not in dedup:
                    dedup.append(mid)
            if track == "live":
                self.config.live_fallbacks = dedup
            else:
                self.config.rest_fallbacks = dedup
        self._notify()

    def move_fallback(self, track: str, model_id: str, delta: int) -> None:
        mid = normalize_model_id(model_id)
        with self._lock:
            lst = list(self.config.live_fallbacks if track == "live" else self.config.rest_fallbacks)
            if mid not in lst:
                return
            i = lst.index(mid)
            j = max(0, min(len(lst) - 1, i + delta))
            if i == j:
                return
            lst[i], lst[j] = lst[j], lst[i]
            if track == "live":
                self.config.live_fallbacks = lst
            else:
                self.config.rest_fallbacks = lst
        self._notify()

    def set_auto_fallback(self, enabled: bool) -> None:
        with self._lock:
            self.config.auto_fallback = bool(enabled)
        self._notify()

    def set_auto_return_primary(self, enabled: bool) -> None:
        with self._lock:
            self.config.auto_return_primary = bool(enabled)
        self._notify()

    def ordered_chain(self, track: str) -> List[str]:
        with self._lock:
            if track == "live":
                primary = self.config.live_primary
                fbs = self.config.live_fallbacks
            else:
                primary = self.config.rest_primary
                fbs = self.config.rest_fallbacks
            if not self.config.auto_fallback:
                return [primary]
            chain = [primary]
            for mid in fbs:
                if mid not in chain:
                    chain.append(mid)
            return chain

    def cooldown_remaining_s(self, model_id: str) -> int:
        mid = normalize_model_id(model_id)
        with self._lock:
            until = self._cooldown_until.get(mid, 0.0)
        return max(0, int(round(until - time.monotonic())))

    def status_label(self, model_id: str) -> str:
        rem = self.cooldown_remaining_s(model_id)
        if rem > 0:
            return f"Cooldown {rem}s"
        with self._lock:
            av = self._availability.get(normalize_model_id(model_id), "unknown")
        if av == "available":
            return "Available"
        if av == "unavailable":
            return "Not listed"
        return "Ready"

    def pick_candidates(self, track: str, exclude: Optional[set[str]] = None) -> List[str]:
        """Returns ready models in priority order; skips cooling-down models."""
        ex = exclude or set()
        chain = self.ordered_chain(track)
        now = time.monotonic()
        with self._lock:
            ready = [
                m for m in chain
                if m not in ex
                and self._cooldown_until.get(m, 0.0) <= now
                and self._availability.get(m) != "unavailable"
            ]
            if ready:
                return ready
            # Last resort: pick non-excluded model whose cooldown expires soonest (no infinite loop).
            remaining = [m for m in chain if m not in ex and self._availability.get(m) != "unavailable"]
            if remaining:
                remaining.sort(key=lambda m: self._cooldown_until.get(m, 0.0))
                return [remaining[0]]
        return []

    def mark_error(self, track: str, model_id: str, status_code: Optional[int], message: str) -> Tuple[str, str]:
        """Records cooldown on retryable errors; returns (kind, reason)."""
        mid = normalize_model_id(model_id)
        kind, reason, cooldown_s = classify_error(status_code, message)
        if kind != "fatal":
            with self._lock:
                self._cooldown_until[mid] = time.monotonic() + cooldown_s
                if kind == "unsupported":
                    self._availability[mid] = "unavailable"
            self._notify()
        return kind, reason

    def mark_active(self, track: str, model_id: str, reason: str = "") -> None:
        mid = normalize_model_id(model_id)
        with self._lock:
            if track == "live":
                prev = self.active_live_model
                self.active_live_model = mid
                if reason:
                    self.last_live_reason = reason
            else:
                prev = self.active_rest_model
                self.active_rest_model = mid
                if reason:
                    self.last_rest_reason = reason
            if prev != mid:
                self._record_switch_locked(track, prev, mid, reason or "Model switched")
        self._notify()

    def clear_cooldown(self, model_id: str) -> None:
        mid = normalize_model_id(model_id)
        with self._lock:
            self._cooldown_until.pop(mid, None)
        self._notify()

    def should_auto_return(self, track: str, current_model: str) -> Optional[str]:
        cur = normalize_model_id(current_model)
        now = time.monotonic()
        with self._lock:
            if not self.config.auto_return_primary:
                return None
            primary = self.config.live_primary if track == "live" else self.config.rest_primary
            if cur == primary:
                return None
            if self._availability.get(primary) == "unavailable":
                return None
            if self._cooldown_until.get(primary, 0.0) <= now:
                return primary
        return None

    def _record_switch_locked(self, track: str, from_m: str, to_m: str, reason: str) -> None:
        self._switch_history.append(
            SwitchEvent(
                timestamp=time.strftime("%H:%M:%S"),
                track=track,
                from_model=self.display_name(from_m),
                to_model=self.display_name(to_m),
                reason=reason[:110],
            )
        )
        if len(self._switch_history) > 30:
            del self._switch_history[:-30]

    def get_switch_history(self) -> List[Dict[str, str]]:
        with self._lock:
            return [e.to_dict() for e in self._switch_history]

    def check_availability(self, api_key: str) -> Tuple[bool, str, Dict[str, str]]:
        """Probes GET /v1beta/models to verify which configured models exist for this API key."""
        key = (api_key or "").strip()
        if not key:
            return False, "Missing Gemini API key.", {}
        encoded = urllib.parse.quote(key, safe="")
        url = f"https://generativelanguage.googleapis.com/v1beta/models?key={encoded}&pageSize=100"
        try:
            resp = requests.get(url, timeout=10.0)
            if not resp.ok:
                kind, reason, _ = classify_error(resp.status_code, resp.text[:200])
                return False, f"Model check failed ({kind}): {reason}", {}
            data = resp.json()
            found = {
                normalize_model_id(str(item.get("name", "")))
                for item in (data.get("models") or [])
                if isinstance(item, dict)
            }
            updated: Dict[str, str] = {}
            with self._lock:
                for spec in self.all_models("live") + self.all_models("rest"):
                    status = "available" if spec.id in found else "unavailable"
                    self._availability[spec.id] = status
                    if status == "available":
                        self._cooldown_until.pop(spec.id, None)
                    updated[spec.id] = status
            self._notify()
            avail_count = sum(1 for v in updated.values() if v == "available")
            return True, f"Verified {avail_count}/{len(updated)} configured models on your API key.", updated
        except Exception as exc:
            return False, f"Availability check error: {exc}", {}


# Shared process-wide instance used by launcher, live agent, vision grounder, and sketch planner.
MODEL_MANAGER = ModelManager()
