"""TTL stores for conversations and cached query results.

Conversations expire CONVERSATION_TTL_SECONDS after their last activity; cached result
sets expire RESULT_CACHE_TTL_SECONDS after they were written. Results are keyed by
(role, guarded SQL) so a cached result can never cross a role boundary.
"""

from __future__ import annotations

import hashlib
import threading
import time
import uuid
from collections import OrderedDict
from dataclasses import dataclass, field
from typing import Any, TypeVar

V = TypeVar("V")


class TTLCache[V]:
    def __init__(self, ttl_seconds: int, max_items: int = 10_000) -> None:
        self.ttl = ttl_seconds
        self.max_items = max_items
        self._data: OrderedDict[str, tuple[float, V]] = OrderedDict()
        self._lock = threading.Lock()

    def _now(self) -> float:
        return time.monotonic()

    def get(self, key: str) -> V | None:
        with self._lock:
            item = self._data.get(key)
            if item is None:
                return None
            expires, value = item
            if expires < self._now():
                del self._data[key]
                return None
            return value

    def set(self, key: str, value: V) -> None:
        with self._lock:
            self._data[key] = (self._now() + self.ttl, value)
            self._data.move_to_end(key)
            while len(self._data) > self.max_items:
                self._data.popitem(last=False)

    def touch(self, key: str) -> None:
        with self._lock:
            if key in self._data:
                _, value = self._data[key]
                self._data[key] = (self._now() + self.ttl, value)

    def delete(self, key: str) -> None:
        with self._lock:
            self._data.pop(key, None)

    def purge_expired(self) -> int:
        now = self._now()
        with self._lock:
            dead = [k for k, (exp, _) in self._data.items() if exp < now]
            for k in dead:
                del self._data[k]
            return len(dead)

    def values(self) -> list[V]:
        now = self._now()
        with self._lock:
            return [v for exp, v in self._data.values() if exp >= now]


@dataclass
class Turn:
    question: str
    sql: str | None
    answer: str
    columns: list[str] = field(default_factory=list)
    rows: list[list[Any]] = field(default_factory=list)
    truncated: bool = False
    error: str | None = None
    created_at: float = field(default_factory=time.time)


@dataclass
class Conversation:
    id: str
    owner: str
    model: str
    title: str
    turns: list[Turn] = field(default_factory=list)
    created_at: float = field(default_factory=time.time)
    updated_at: float = field(default_factory=time.time)


class ConversationStore:
    def __init__(self, ttl_seconds: int) -> None:
        self._cache: TTLCache[Conversation] = TTLCache(ttl_seconds)
        self.ttl = ttl_seconds

    def create(self, owner: str, model: str, title: str) -> Conversation:
        conv = Conversation(id=str(uuid.uuid4()), owner=owner, model=model, title=title[:80])
        self._cache.set(conv.id, conv)
        return conv

    def get(self, conv_id: str, owner: str) -> Conversation | None:
        conv = self._cache.get(conv_id)
        if conv is None or conv.owner != owner:  # never reveal other users' conversations
            return None
        return conv

    def append(self, conv: Conversation, turn: Turn) -> None:
        conv.turns.append(turn)
        conv.updated_at = time.time()
        self._cache.touch(conv.id)

    def list_for(self, owner: str) -> list[Conversation]:
        return sorted((c for c in self._cache.values() if c.owner == owner), key=lambda c: c.updated_at, reverse=True)

    def delete(self, conv_id: str, owner: str) -> bool:
        if self.get(conv_id, owner) is None:
            return False
        self._cache.delete(conv_id)
        return True


def result_cache_key(role: str, sql: str) -> str:
    return hashlib.sha256(f"{role}\x00{sql}".encode()).hexdigest()
