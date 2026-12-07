package dev.jonoe.guardedsql.store;

import java.util.ArrayList;
import java.util.List;

public class Conversation {
    public final String id;
    public final String owner;
    public volatile String model;
    public final String title;
    public final List<Turn> turns = new ArrayList<>();
    public final double createdAt;
    public volatile double updatedAt;

    public Conversation(String id, String owner, String model, String title) {
        this.id = id;
        this.owner = owner;
        this.model = model;
        this.title = title.length() > 80 ? title.substring(0, 80) : title;
        this.createdAt = now();
        this.updatedAt = createdAt;
    }

    public static double now() {
        return System.currentTimeMillis() / 1000.0;
    }

    public static final class Turn {
        public String question;
        public String sql;
        public StringBuilder answer = new StringBuilder();
        public List<String> columns = List.of();
        public List<List<Object>> rows = List.of();
        public boolean truncated;
        public String error;
        public final double createdAt = now();

        public Turn(String question) {
            this.question = question;
        }
    }

    public synchronized List<Turn> snapshot() {
        return new ArrayList<>(turns);
    }
}
