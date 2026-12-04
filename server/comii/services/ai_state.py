"""Server-side AI state (personas + conversations) for owner/admin accounts."""

from __future__ import annotations

import json
import threading
import time

from ..config import settings

_lock = threading.Lock()


def _root():
    path = settings.data_root / "ai_state"
    path.mkdir(parents=True, exist_ok=True)
    return path


def _file(user_id: int):
    return _root() / f"{int(user_id)}.json"


def load(user_id: int) -> dict:
    try:
        raw = json.loads(_file(user_id).read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return {"updatedAt": 0, "state": None}
    if not isinstance(raw, dict):
        return {"updatedAt": 0, "state": None}
    return {"updatedAt": float(raw.get("updatedAt") or 0), "state": raw.get("state")}


def save(user_id: int, state: dict) -> float:
    updated = time.time()
    payload = {"updatedAt": updated, "state": state}
    with _lock:
        target = _file(user_id)
        tmp = target.with_suffix(".tmp")
        tmp.write_text(json.dumps(payload, ensure_ascii=False), encoding="utf-8")
        tmp.replace(target)
    return updated


def clear(user_id: int) -> None:
    with _lock:
        try:
            _file(user_id).unlink()
        except OSError:
            pass
