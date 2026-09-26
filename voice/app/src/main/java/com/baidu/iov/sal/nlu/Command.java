package com.baidu.iov.sal.nlu;

import java.util.LinkedHashMap;
import java.util.Map;

/** One parsed command: an intent plus the entities the handlers read. */
public final class Command {
    public final String text;
    public final String intent;                 // null when nothing matched
    public final Map<String, Object> entities;

    Command(String text, String intent, Map<String, Object> entities) {
        this.text = text;
        this.intent = intent;
        this.entities = entities == null ? new LinkedHashMap<>() : entities;
    }

    public String action() { return str("action"); }

    public String unit() { return str("unit"); }

    public Double value() {
        Object v = entities.get("value");
        return v instanceof Number ? ((Number) v).doubleValue() : null;
    }

    public String str(String key) {
        Object v = entities.get(key);
        return v instanceof String ? (String) v : null;
    }

    public boolean flag(String key) {
        return Boolean.TRUE.equals(entities.get(key));
    }

    @Override
    public String toString() {
        return intent + " " + entities + "  <- '" + text + "'";
    }
}
