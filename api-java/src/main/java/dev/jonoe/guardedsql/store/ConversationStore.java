package dev.jonoe.guardedsql.store;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** Conversations expire after CONVERSATION_TTL_SECONDS of inactivity and are visible only to their owner. */
public class ConversationStore {
    private final TtlCache<Conversation> cache;

    public ConversationStore(long ttlSeconds) {
        this.cache = new TtlCache<>(ttlSeconds, 10_000);
    }

    public long ttlSeconds() {
        return cache.ttlSeconds();
    }

    public Conversation create(String owner, String model, String title) {
        Conversation c = new Conversation(UUID.randomUUID().toString(), owner, model, title);
        cache.put(c.id, c);
        return c;
    }

    public Conversation get(String id, String owner) {
        Conversation c = cache.get(id);
        return c == null || !c.owner.equals(owner) ? null : c;
    }

    public void append(Conversation c, Conversation.Turn turn) {
        synchronized (c) {
            c.turns.add(turn);
        }
        c.updatedAt = Conversation.now();
        cache.touch(c.id);
    }

    public List<Conversation> listFor(String owner) {
        return cache.values().stream().filter(c -> c.owner.equals(owner))
                .sorted(Comparator.comparingDouble((Conversation c) -> c.updatedAt).reversed()).toList();
    }

    public boolean delete(String id, String owner) {
        if (get(id, owner) == null) {
            return false;
        }
        cache.remove(id);
        return true;
    }

    public int purgeExpired() {
        return cache.purgeExpired();
    }
}
