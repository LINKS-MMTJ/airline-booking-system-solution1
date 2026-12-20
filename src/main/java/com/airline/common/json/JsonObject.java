package com.airline.common.json;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** A JSON object with convenient typed accessors. */
public final class JsonObject {
    private final Map<String, Object> values = new LinkedHashMap<>();

    public static JsonObject of() {
        return new JsonObject();
    }

    public JsonObject put(String key, Object value) {
        values.put(key, Json.wrap(value));
        return this;
    }

    public JsonObject putIfNotNull(String key, Object value) {
        if (value != null) {
            values.put(key, Json.wrap(value));
        } else {
            values.put(key, null);
        }
        return this;
    }

    public boolean has(String key) {
        return values.containsKey(key);
    }

    public Object get(String key) {
        return values.get(key);
    }

    public Set<String> keys() {
        return Collections.unmodifiableSet(values.keySet());
    }

    /** Returns null when the key is absent or null; throws if the value is not a string. */
    public String getString(String key) {
        Object value = values.get(key);
        if (value == null) {
            return null;
        }
        if (!(value instanceof String s)) {
            throw new JsonException("Field '" + key + "' must be a string");
        }
        return s;
    }

    public String requireString(String key) {
        String value = getString(key);
        if (value == null || value.isBlank()) {
            throw new JsonException("Field '" + key + "' is required");
        }
        return value;
    }

    public Long getLong(String key) {
        Object value = values.get(key);
        if (value == null) {
            return null;
        }
        if (value instanceof Long l) {
            return l;
        }
        if (value instanceof Integer i) {
            return i.longValue();
        }
        if (value instanceof BigDecimal d) {
            try {
                return d.longValueExact();
            } catch (ArithmeticException e) {
                throw new JsonException("Field '" + key + "' must be an integer");
            }
        }
        throw new JsonException("Field '" + key + "' must be an integer");
    }

    public long requireLong(String key) {
        Long value = getLong(key);
        if (value == null) {
            throw new JsonException("Field '" + key + "' is required");
        }
        return value;
    }

    public Integer getInt(String key) {
        Long value = getLong(key);
        if (value == null) {
            return null;
        }
        if (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
            throw new JsonException("Field '" + key + "' is out of integer range");
        }
        return value.intValue();
    }

    public int requireInt(String key) {
        Integer value = getInt(key);
        if (value == null) {
            throw new JsonException("Field '" + key + "' is required");
        }
        return value;
    }

    public BigDecimal getDecimal(String key) {
        Object value = values.get(key);
        if (value == null) {
            return null;
        }
        if (value instanceof BigDecimal d) {
            return d;
        }
        if (value instanceof Long l) {
            return BigDecimal.valueOf(l);
        }
        throw new JsonException("Field '" + key + "' must be a number");
    }

    public BigDecimal requireDecimal(String key) {
        BigDecimal value = getDecimal(key);
        if (value == null) {
            throw new JsonException("Field '" + key + "' is required");
        }
        return value;
    }

    public Boolean getBoolean(String key) {
        Object value = values.get(key);
        if (value == null) {
            return null;
        }
        if (!(value instanceof Boolean b)) {
            throw new JsonException("Field '" + key + "' must be a boolean");
        }
        return b;
    }

    public boolean getBoolean(String key, boolean defaultValue) {
        Boolean value = getBoolean(key);
        return value == null ? defaultValue : value;
    }

    public JsonObject getObject(String key) {
        Object value = values.get(key);
        if (value == null) {
            return null;
        }
        if (!(value instanceof JsonObject o)) {
            throw new JsonException("Field '" + key + "' must be an object");
        }
        return o;
    }

    public JsonObject requireObject(String key) {
        JsonObject value = getObject(key);
        if (value == null) {
            throw new JsonException("Field '" + key + "' is required");
        }
        return value;
    }

    public JsonArray getArray(String key) {
        Object value = values.get(key);
        if (value == null) {
            return null;
        }
        if (!(value instanceof JsonArray a)) {
            throw new JsonException("Field '" + key + "' must be an array");
        }
        return a;
    }

    public JsonArray requireArray(String key) {
        JsonArray value = getArray(key);
        if (value == null) {
            throw new JsonException("Field '" + key + "' is required");
        }
        return value;
    }

    public Map<String, Object> asMap() {
        return Collections.unmodifiableMap(values);
    }
}
