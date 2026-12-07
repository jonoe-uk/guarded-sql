package dev.jonoe.guardedsql.security;

import java.util.HashMap;
import java.util.Map;

/** Per-user token bucket. In-process: correct for one replica (back with Redis to scale out). */
public class RateLimiter {
    private static final class Bucket {
        double tokens;
        double updated;

        Bucket(double tokens, double updated) {
            this.tokens = tokens;
            this.updated = updated;
        }
    }

    public record Decision(boolean allowed, double retryAfterSeconds) {}

    private final double rate;
    private final double capacity;
    private final Map<String, Bucket> buckets = new HashMap<>();

    public RateLimiter(int perMinute, int burst) {
        this.rate = perMinute / 60.0;
        this.capacity = Math.max(burst, 1);
    }

    public Decision check(String key) {
        return check(key, System.nanoTime() / 1e9);
    }

    public synchronized Decision check(String key, double now) {
        Bucket b = buckets.computeIfAbsent(key, k -> new Bucket(capacity, now));
        b.tokens = Math.min(capacity, b.tokens + (now - b.updated) * rate);
        b.updated = now;
        if (b.tokens >= 1) {
            b.tokens -= 1;
            return new Decision(true, 0);
        }
        return new Decision(false, rate > 0 ? (1 - b.tokens) / rate : 60);
    }
}
