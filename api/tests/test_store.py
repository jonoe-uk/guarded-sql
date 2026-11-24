from app.ratelimit import RateLimiter
from app.store import ConversationStore, TTLCache, result_cache_key


def test_ttl_expiry(monkeypatch):
    cache: TTLCache[int] = TTLCache(ttl_seconds=10)
    now = [1000.0]
    monkeypatch.setattr(cache, "_now", lambda: now[0])
    cache.set("a", 1)
    assert cache.get("a") == 1
    now[0] += 11
    assert cache.get("a") is None


def test_touch_extends(monkeypatch):
    cache: TTLCache[int] = TTLCache(ttl_seconds=10)
    now = [0.0]
    monkeypatch.setattr(cache, "_now", lambda: now[0])
    cache.set("a", 1)
    now[0] = 8
    cache.touch("a")
    now[0] = 15
    assert cache.get("a") == 1


def test_lru_bound():
    cache: TTLCache[int] = TTLCache(ttl_seconds=10, max_items=2)
    for i in range(3):
        cache.set(str(i), i)
    assert cache.get("0") is None and cache.get("2") == 2


def test_conversations_are_private():
    store = ConversationStore(ttl_seconds=60)
    conv = store.create("alice", "m", "hello")
    assert store.get(conv.id, "alice") is conv
    assert store.get(conv.id, "bob") is None
    assert not store.delete(conv.id, "bob")
    assert store.list_for("bob") == []


def test_result_cache_key_is_role_scoped():
    assert result_cache_key("viewer", "SELECT 1") != result_cache_key("admin", "SELECT 1")


def test_rate_limiter():
    rl = RateLimiter(per_minute=60, burst=2)
    assert rl.check("u", now=0)[0]
    assert rl.check("u", now=0)[0]
    allowed, retry = rl.check("u", now=0)
    assert not allowed and retry > 0
    assert rl.check("u", now=1.1)[0]  # refills at 1/s
    assert rl.check("other", now=0)[0]
