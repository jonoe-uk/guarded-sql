package dev.jonoe.guardedsql.store;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;

/** Thread-safe TTL cache with an LRU bound. Entries expire {@code ttlSeconds} after write or touch. */
public class TtlCache<V> {
    private record Entry<V>(long expiresAtMs, V value) {}

    private final long ttlMs;
    private final int maxItems;
    private final LongSupplier clock;
    private final LinkedHashMap<String, Entry<V>> data = new LinkedHashMap<>(16, 0.75f, true);

    public TtlCache(long ttlSeconds, int maxItems) {
        this(ttlSeconds, maxItems, System::currentTimeMillis);
    }

    public TtlCache(long ttlSeconds, int maxItems, LongSupplier clock) {
        this.ttlMs = ttlSeconds * 1000;
        this.maxItems = maxItems;
        this.clock = clock;
    }

    public long ttlSeconds() {
        return ttlMs / 1000;
    }

    public synchronized V get(String key) {
        Entry<V> e = data.get(key);
        if (e == null) {
            return null;
        }
        if (e.expiresAtMs() < clock.getAsLong()) {
            data.remove(key);
            return null;
        }
        return e.value();
    }

    public synchronized void put(String key, V value) {
        data.put(key, new Entry<>(clock.getAsLong() + ttlMs, value));
        while (data.size() > maxItems) {
            Iterator<String> it = data.keySet().iterator();
            it.next();
            it.remove();
        }
    }

    public synchronized void touch(String key) {
        Entry<V> e = data.get(key);
        if (e != null) {
            data.put(key, new Entry<>(clock.getAsLong() + ttlMs, e.value()));
        }
    }

    public synchronized void remove(String key) {
        data.remove(key);
    }

    public synchronized int purgeExpired() {
        long now = clock.getAsLong();
        int before = data.size();
        data.entrySet().removeIf(e -> e.getValue().expiresAtMs() < now);
        return before - data.size();
    }

    public synchronized List<V> values() {
        long now = clock.getAsLong();
        List<V> out = new ArrayList<>();
        for (Map.Entry<String, Entry<V>> e : data.entrySet()) {
            if (e.getValue().expiresAtMs() >= now) {
                out.add(e.getValue().value());
            }
        }
        return out;
    }
}
