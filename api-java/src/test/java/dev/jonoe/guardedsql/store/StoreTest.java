package dev.jonoe.guardedsql.store;

import static org.assertj.core.api.Assertions.assertThat;

import dev.jonoe.guardedsql.engine.QueryEngine;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class StoreTest {
    @Test
    void ttlExpiryAndTouch() {
        AtomicLong now = new AtomicLong(0);
        TtlCache<Integer> c = new TtlCache<>(10, 100, now::get);
        c.put("a", 1);
        now.set(8_000);
        c.touch("a");
        now.set(15_000);
        assertThat(c.get("a")).isEqualTo(1);
        now.set(19_000);
        assertThat(c.get("a")).isNull();
    }

    @Test
    void lruBound() {
        TtlCache<Integer> c = new TtlCache<>(10, 2);
        c.put("0", 0);
        c.put("1", 1);
        c.put("2", 2);
        assertThat(c.get("0")).isNull();
        assertThat(c.get("2")).isEqualTo(2);
    }

    @Test
    void conversationsArePrivate() {
        ConversationStore s = new ConversationStore(60);
        Conversation c = s.create("alice", "m", "hello");
        assertThat(s.get(c.id, "alice")).isSameAs(c);
        assertThat(s.get(c.id, "bob")).isNull();
        assertThat(s.delete(c.id, "bob")).isFalse();
        assertThat(s.listFor("bob")).isEmpty();
    }

    @Test
    void resultCacheKeyIsRoleScoped() {
        assertThat(QueryEngine.resultCacheKey("viewer", "SELECT 1")).isNotEqualTo(QueryEngine.resultCacheKey("admin", "SELECT 1"));
    }
}
