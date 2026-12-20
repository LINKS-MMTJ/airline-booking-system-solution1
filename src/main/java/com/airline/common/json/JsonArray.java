package com.airline.common.json;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** A JSON array with convenient typed accessors. */
public final class JsonArray {
    private final List<Object> items = new ArrayList<>();

    public static JsonArray of(Object... values) {
        JsonArray array = new JsonArray();
        for (Object value : values) {
            array.add(value);
        }
        return array;
    }

    public JsonArray add(Object value) {
        items.add(Json.wrap(value));
        return this;
    }

    public int size() {
        return items.size();
    }

    public boolean isEmpty() {
        return items.isEmpty();
    }

    public Object get(int index) {
        return items.get(index);
    }

    public String getString(int index) {
        Object value = items.get(index);
        if (value == null) {
            return null;
        }
        if (!(value instanceof String s)) {
            throw new JsonException("Element " + index + " is not a string");
        }
        return s;
    }

    public JsonObject getObject(int index) {
        Object value = items.get(index);
        if (value == null) {
            return null;
        }
        if (!(value instanceof JsonObject o)) {
            throw new JsonException("Element " + index + " is not an object");
        }
        return o;
    }

    public JsonArray getArray(int index) {
        Object value = items.get(index);
        if (value == null) {
            return null;
        }
        if (!(value instanceof JsonArray a)) {
            throw new JsonException("Element " + index + " is not an array");
        }
        return a;
    }

    public List<String> asStringList() {
        List<String> result = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            String s = getString(i);
            if (s == null) {
                throw new JsonException("Element " + i + " is not a string");
            }
            result.add(s);
        }
        return result;
    }

    public List<Object> asList() {
        return Collections.unmodifiableList(items);
    }
}
