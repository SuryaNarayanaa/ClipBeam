package app.xshare.clip;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Minimal RFC 8259 JSON parser with zero external dependencies (works on Android and plain JDK). */
final class MiniJson {
    private final String src;
    private final int len;
    private int pos;

    private MiniJson(String src) {
        this.src = src;
        this.len = src.length();
    }

    static Object parse(String json) {
        if (json == null) return null;
        MiniJson p = new MiniJson(json);
        p.skipWs();
        if (p.pos >= p.len) return null;
        return p.readValue(0);
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> asMap(Object v) {
        return v instanceof Map ? (Map<String, Object>) v : null;
    }

    @SuppressWarnings("unchecked")
    static List<Object> asList(Object v) {
        return v instanceof List ? (List<Object>) v : null;
    }

    static String asString(Object v) {
        return v instanceof String ? (String) v : null;
    }

    static long asLong(Object v, long fallback) {
        if (v instanceof Number) return ((Number) v).longValue();
        if (v instanceof String) {
            try { return Long.parseLong((String) v); } catch (NumberFormatException ignored) {}
        }
        return fallback;
    }

    static int asInt(Object v, int fallback) {
        return (int) asLong(v, fallback);
    }

    static Object findKey(Object node, String target) {
        if (node instanceof Map<?, ?>) {
            Map<?, ?> m = (Map<?, ?>) node;
            if (m.containsKey(target)) return m.get(target);
            for (Object val : m.values()) {
                Object found = findKey(val, target);
                if (found != null) return found;
            }
        } else if (node instanceof List<?>) {
            for (Object item : (List<?>) node) {
                Object found = findKey(item, target);
                if (found != null) return found;
            }
        }
        return null;
    }

    private Object readValue(int depth) {
        if (depth > 64) throw new IllegalArgumentException("JSON nesting too deep");
        skipWs();
        if (pos >= len) throw new IllegalArgumentException("Unexpected end of JSON");
        char c = src.charAt(pos);
        switch (c) {
            case '{': return readObject(depth + 1);
            case '[': return readArray(depth + 1);
            case '"': return readString();
            case 't': expect("true"); return Boolean.TRUE;
            case 'f': expect("false"); return Boolean.FALSE;
            case 'n': expect("null"); return null;
            default:
                if (c == '-' || (c >= '0' && c <= '9')) return readNumber();
                throw new IllegalArgumentException("Unexpected char at " + pos + ": " + c);
        }
    }

    private Map<String, Object> readObject(int depth) {
        pos++; // '{'
        Map<String, Object> map = new LinkedHashMap<>();
        skipWs();
        if (pos < len && src.charAt(pos) == '}') { pos++; return map; }
        while (pos < len) {
            skipWs();
            if (pos >= len || src.charAt(pos) != '"') throw new IllegalArgumentException("Expected string key at " + pos);
            String key = readString();
            skipWs();
            if (pos >= len || src.charAt(pos) != ':') throw new IllegalArgumentException("Expected ':' at " + pos);
            pos++;
            map.put(key, readValue(depth));
            skipWs();
            if (pos < len && src.charAt(pos) == ',') { pos++; continue; }
            if (pos < len && src.charAt(pos) == '}') { pos++; return map; }
            throw new IllegalArgumentException("Expected ',' or '}' at " + pos);
        }
        throw new IllegalArgumentException("Unterminated object");
    }

    private List<Object> readArray(int depth) {
        pos++; // '['
        List<Object> list = new ArrayList<>();
        skipWs();
        if (pos < len && src.charAt(pos) == ']') { pos++; return list; }
        while (pos < len) {
            list.add(readValue(depth));
            skipWs();
            if (pos < len && src.charAt(pos) == ',') { pos++; continue; }
            if (pos < len && src.charAt(pos) == ']') { pos++; return list; }
            throw new IllegalArgumentException("Expected ',' or ']' at " + pos);
        }
        throw new IllegalArgumentException("Unterminated array");
    }

    private String readString() {
        pos++; // '"'
        int start = pos;
        while (pos < len) {
            char c = src.charAt(pos);
            if (c == '"') {
                String plain = src.substring(start, pos);
                pos++;
                return plain;
            }
            if (c == '\\') break;
            pos++;
        }
        StringBuilder sb = new StringBuilder(64);
        sb.append(src, start, pos);
        while (pos < len) {
            char c = src.charAt(pos++);
            if (c == '"') return sb.toString();
            if (c != '\\') { sb.append(c); continue; }
            if (pos >= len) throw new IllegalArgumentException("Unterminated escape");
            char e = src.charAt(pos++);
            switch (e) {
                case '"': case '\\': case '/': sb.append(e); break;
                case 'b': sb.append('\b'); break;
                case 'f': sb.append('\f'); break;
                case 'n': sb.append('\n'); break;
                case 'r': sb.append('\r'); break;
                case 't': sb.append('\t'); break;
                case 'u':
                    if (pos + 4 > len) throw new IllegalArgumentException("Bad unicode escape");
                    sb.append((char) Integer.parseInt(src.substring(pos, pos + 4), 16));
                    pos += 4;
                    break;
                default: sb.append(e); break;
            }
        }
        throw new IllegalArgumentException("Unterminated string");
    }

    private Number readNumber() {
        int start = pos;
        boolean fp = false;
        if (pos < len && src.charAt(pos) == '-') pos++;
        while (pos < len && src.charAt(pos) >= '0' && src.charAt(pos) <= '9') pos++;
        if (pos < len && src.charAt(pos) == '.') {
            fp = true;
            pos++;
            while (pos < len && src.charAt(pos) >= '0' && src.charAt(pos) <= '9') pos++;
        }
        if (pos < len && (src.charAt(pos) == 'e' || src.charAt(pos) == 'E')) {
            fp = true;
            pos++;
            if (pos < len && (src.charAt(pos) == '+' || src.charAt(pos) == '-')) pos++;
            while (pos < len && src.charAt(pos) >= '0' && src.charAt(pos) <= '9') pos++;
        }
        String token = src.substring(start, pos);
        if (!fp) {
            try { return Long.parseLong(token); } catch (NumberFormatException ignored) {}
        }
        return Double.parseDouble(token);
    }

    private void expect(String lit) {
        if (!src.regionMatches(pos, lit, 0, lit.length())) {
            throw new IllegalArgumentException("Expected " + lit + " at " + pos);
        }
        pos += lit.length();
    }

    private void skipWs() {
        while (pos < len) {
            char c = src.charAt(pos);
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r') pos++;
            else break;
        }
    }
}
