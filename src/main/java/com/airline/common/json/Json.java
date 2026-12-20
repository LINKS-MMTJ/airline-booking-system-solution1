package com.airline.common.json;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Map;

/**
 * Tiny dependency-free JSON parser/serializer.
 * The project deliberately uses only the JDK and H2, so no third-party JSON library is required.
 */
public final class Json {
    private Json() {
    }

    // ------------------------------------------------------------------ parse

    public static JsonObject parseObject(String text) {
        Object value = parse(text);
        if (!(value instanceof JsonObject object)) {
            throw new JsonException("Expected a JSON object");
        }
        return object;
    }

    public static Object parse(String text) {
        if (text == null) {
            throw new JsonException("JSON input is null");
        }
        Parser parser = new Parser(text);
        Object value = parser.readValue();
        parser.skipWhitespace();
        if (!parser.atEnd()) {
            throw new JsonException("Unexpected trailing characters at position " + parser.position());
        }
        return value;
    }

    // -------------------------------------------------------------- stringify

    public static String stringify(Object value) {
        StringBuilder out = new StringBuilder(256);
        writeValue(value, out, -1, 0);
        return out.toString();
    }

    public static String pretty(Object value) {
        StringBuilder out = new StringBuilder(512);
        writeValue(value, out, 2, 0);
        return out.toString();
    }

    // ---------------------------------------------------------------- helpers

    static Object wrap(Object value) {
        if (value instanceof JsonObject || value instanceof JsonArray) {
            return value;
        }
        return value;
    }

    private static void writeValue(Object value, StringBuilder out, int indent, int depth) {
        if (value == null) {
            out.append("null");
        } else if (value instanceof String s) {
            writeString(s, out);
        } else if (value instanceof BigDecimal d) {
            out.append(d.toPlainString());
        } else if (value instanceof Double || value instanceof Float) {
            double d = ((Number) value).doubleValue();
            if (!Double.isFinite(d)) {
                out.append("null");
            } else {
                out.append(BigDecimal.valueOf(d).toPlainString());
            }
        } else if (value instanceof Number || value instanceof Boolean) {
            out.append(value);
        } else if (value instanceof JsonObject object) {
            writeObject(object.asMap(), out, indent, depth);
        } else if (value instanceof JsonArray array) {
            writeArray(array.asList(), out, indent, depth);
        } else if (value instanceof Map<?, ?> map) {
            writeObject(map, out, indent, depth);
        } else if (value instanceof Collection<?> collection) {
            writeArray(collection, out, indent, depth);
        } else if (value instanceof Enum<?> e) {
            writeString(e.name(), out);
        } else {
            writeString(String.valueOf(value), out);
        }
    }

    private static void writeObject(Map<?, ?> map, StringBuilder out, int indent, int depth) {
        if (map.isEmpty()) {
            out.append("{}");
            return;
        }
        out.append('{');
        boolean first = true;
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!first) {
                out.append(',');
            }
            first = false;
            newlineAndIndent(out, indent, depth + 1);
            writeString(String.valueOf(entry.getKey()), out);
            out.append(indent >= 0 ? ": " : ":");
            writeValue(entry.getValue(), out, indent, depth + 1);
        }
        newlineAndIndent(out, indent, depth);
        out.append('}');
    }

    private static void writeArray(Collection<?> collection, StringBuilder out, int indent, int depth) {
        if (collection.isEmpty()) {
            out.append("[]");
            return;
        }
        out.append('[');
        boolean first = true;
        for (Object item : collection) {
            if (!first) {
                out.append(',');
            }
            first = false;
            newlineAndIndent(out, indent, depth + 1);
            writeValue(item, out, indent, depth + 1);
        }
        newlineAndIndent(out, indent, depth);
        out.append(']');
    }

    private static void newlineAndIndent(StringBuilder out, int indent, int depth) {
        if (indent < 0) {
            return;
        }
        out.append('\n');
        out.append(" ".repeat(indent * depth));
    }

    private static void writeString(String s, StringBuilder out) {
        out.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }

    // ---------------------------------------------------------------- parser

    private static final class Parser {
        private static final int MAX_DEPTH = 64;
        private final String text;
        private int pos;
        private int depth;

        Parser(String text) {
            this.text = text;
        }

        int position() {
            return pos;
        }

        boolean atEnd() {
            return pos >= text.length();
        }

        void skipWhitespace() {
            while (pos < text.length()) {
                char c = text.charAt(pos);
                if (c == ' ' || c == '\n' || c == '\r' || c == '\t') {
                    pos++;
                } else {
                    break;
                }
            }
        }

        Object readValue() {
            skipWhitespace();
            if (pos >= text.length()) {
                throw error("Unexpected end of JSON");
            }
            char c = text.charAt(pos);
            return switch (c) {
                case '{' -> readObject();
                case '[' -> readArray();
                case '"' -> readString();
                case 't' -> readLiteral("true", Boolean.TRUE);
                case 'f' -> readLiteral("false", Boolean.FALSE);
                case 'n' -> readLiteral("null", null);
                default -> {
                    if (c == '-' || (c >= '0' && c <= '9')) {
                        yield readNumber();
                    }
                    throw error("Unexpected character '" + c + "'");
                }
            };
        }

        private JsonObject readObject() {
            enter();
            pos++; // {
            JsonObject object = new JsonObject();
            skipWhitespace();
            if (peek('}')) {
                pos++;
                depth--;
                return object;
            }
            while (true) {
                skipWhitespace();
                if (!peek('"')) {
                    throw error("Expected a string key");
                }
                String key = readString();
                skipWhitespace();
                if (!peek(':')) {
                    throw error("Expected ':' after key");
                }
                pos++;
                Object value = readValue();
                object.put(key, value);
                skipWhitespace();
                if (peek(',')) {
                    pos++;
                } else if (peek('}')) {
                    pos++;
                    depth--;
                    return object;
                } else {
                    throw error("Expected ',' or '}'");
                }
            }
        }

        private JsonArray readArray() {
            enter();
            pos++; // [
            JsonArray array = new JsonArray();
            skipWhitespace();
            if (peek(']')) {
                pos++;
                depth--;
                return array;
            }
            while (true) {
                array.add(readValue());
                skipWhitespace();
                if (peek(',')) {
                    pos++;
                } else if (peek(']')) {
                    pos++;
                    depth--;
                    return array;
                } else {
                    throw error("Expected ',' or ']'");
                }
            }
        }

        private void enter() {
            depth++;
            if (depth > MAX_DEPTH) {
                throw error("JSON is nested too deeply");
            }
        }

        private String readString() {
            pos++; // opening quote
            StringBuilder sb = new StringBuilder();
            while (pos < text.length()) {
                char c = text.charAt(pos++);
                if (c == '"') {
                    return sb.toString();
                }
                if (c == '\\') {
                    if (pos >= text.length()) {
                        throw error("Unterminated escape sequence");
                    }
                    char esc = text.charAt(pos++);
                    switch (esc) {
                        case '"' -> sb.append('"');
                        case '\\' -> sb.append('\\');
                        case '/' -> sb.append('/');
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case 'u' -> {
                            if (pos + 4 > text.length()) {
                                throw error("Incomplete unicode escape");
                            }
                            String hex = text.substring(pos, pos + 4);
                            try {
                                sb.append((char) Integer.parseInt(hex, 16));
                            } catch (NumberFormatException e) {
                                throw error("Invalid unicode escape \\u" + hex);
                            }
                            pos += 4;
                        }
                        default -> throw error("Invalid escape sequence \\" + esc);
                    }
                } else if (c < 0x20) {
                    throw error("Unescaped control character in string");
                } else {
                    sb.append(c);
                }
            }
            throw error("Unterminated string");
        }

        private Object readNumber() {
            int start = pos;
            if (peek('-')) {
                pos++;
            }
            if (pos >= text.length()) {
                throw error("Invalid number");
            }
            if (text.charAt(pos) == '0') {
                pos++;
            } else if (text.charAt(pos) >= '1' && text.charAt(pos) <= '9') {
                while (pos < text.length() && Character.isDigit(text.charAt(pos))) {
                    pos++;
                }
            } else {
                throw error("Invalid number");
            }
            boolean decimal = false;
            if (peek('.')) {
                decimal = true;
                pos++;
                int fractionStart = pos;
                while (pos < text.length() && Character.isDigit(text.charAt(pos))) {
                    pos++;
                }
                if (pos == fractionStart) {
                    throw error("Invalid number fraction");
                }
            }
            if (peek('e') || peek('E')) {
                decimal = true;
                pos++;
                if (peek('+') || peek('-')) {
                    pos++;
                }
                int expStart = pos;
                while (pos < text.length() && Character.isDigit(text.charAt(pos))) {
                    pos++;
                }
                if (pos == expStart) {
                    throw error("Invalid number exponent");
                }
            }
            String token = text.substring(start, pos);
            try {
                if (decimal) {
                    return new BigDecimal(token);
                }
                return Long.parseLong(token);
            } catch (NumberFormatException e) {
                try {
                    return new BigDecimal(token);
                } catch (NumberFormatException ex) {
                    throw error("Invalid number '" + token + "'");
                }
            }
        }

        private Object readLiteral(String literal, Object value) {
            if (!text.startsWith(literal, pos)) {
                throw error("Expected '" + literal + "'");
            }
            pos += literal.length();
            return value;
        }

        private boolean peek(char expected) {
            return pos < text.length() && text.charAt(pos) == expected;
        }

        private JsonException error(String message) {
            return new JsonException(message + " at position " + pos);
        }
    }
}
