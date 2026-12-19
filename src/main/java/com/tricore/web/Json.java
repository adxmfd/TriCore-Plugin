package com.tricore.web;

import java.util.Map;

/**
 * Minimal JSON writer for the dashboard API. Only responses are JSON (requests are form-encoded, so
 * no parser is needed). Serialises {@link Map} (object), {@link Iterable} (array), {@link String},
 * {@link Number}, {@link Boolean}, and {@code null}; anything else is stringified.
 */
final class Json {

    private Json() {
    }

    static String write(Object value) {
        StringBuilder sb = new StringBuilder();
        writeTo(sb, value);
        return sb.toString();
    }

    private static void writeTo(StringBuilder sb, Object o) {
        switch (o) {
            case null -> sb.append("null");
            case String s -> quote(sb, s);
            case Boolean b -> sb.append(b.toString());
            case Number n -> sb.append(finite(n));
            case Map<?, ?> m -> {
                sb.append('{');
                boolean first = true;
                for (Map.Entry<?, ?> e : m.entrySet()) {
                    if (!first) sb.append(',');
                    first = false;
                    quote(sb, String.valueOf(e.getKey()));
                    sb.append(':');
                    writeTo(sb, e.getValue());
                }
                sb.append('}');
            }
            case Iterable<?> it -> {
                sb.append('[');
                boolean first = true;
                for (Object e : it) {
                    if (!first) sb.append(',');
                    first = false;
                    writeTo(sb, e);
                }
                sb.append(']');
            }
            default -> quote(sb, o.toString());
        }
    }

    /** JSON has no NaN/Infinity; coerce those to 0 so the payload always parses. */
    private static String finite(Number n) {
        double d = n.doubleValue();
        if (Double.isNaN(d) || Double.isInfinite(d)) return "0";
        return n.toString();
    }

    private static void quote(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        sb.append('"');
    }
}
