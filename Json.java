import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Tiny JSON helper (no external libraries needed).
 * - obj(...) / arr(...) build JSON text
 * - parseFlat(...) reads a flat JSON object like {"username":"a","password":"b"}
 */
public final class Json {
    private Json() {}

    /** Wrapper for text that is already valid JSON (nested objects/arrays). */
    public static final class Raw {
        final String text;

        public Raw(String text) {
            this.text = text;
        }
    }

    public static String quote(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"':  b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
            }
        }
        return b.append('"').toString();
    }

    private static String value(Object v) {
        if (v == null) return "null";
        if (v instanceof Raw) return ((Raw) v).text;
        if (v instanceof Number || v instanceof Boolean) return v.toString();
        return quote(v.toString());
    }

    /** obj("a", 1, "b", "x") -> {"a":1,"b":"x"} */
    public static String obj(Object... keyValues) {
        StringBuilder b = new StringBuilder("{");
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            if (i > 0) b.append(',');
            b.append(quote(String.valueOf(keyValues[i]))).append(':').append(value(keyValues[i + 1]));
        }
        return b.append('}').toString();
    }

    /** Joins already-built JSON items into a JSON array. */
    public static String arr(List<String> jsonItems) {
        return "[" + String.join(",", jsonItems) + "]";
    }

    // ------------------------------------------------------------------ parser

    /**
     * Full JSON parser. Returns Map (object), List (array), String, Long, Double, Boolean or null.
     */
    public static Object parse(String json) {
        int[] p = {0};
        skipWs(json, p);
        Object v = readValue(json, p);
        skipWs(json, p);
        if (p[0] != json.length()) throw new IllegalArgumentException("Unexpected characters after JSON value");
        return v;
    }

    private static Object readValue(String s, int[] p) {
        char c = peek(s, p);
        if (c == '{') {
            p[0]++;
            Map<String, Object> m = new LinkedHashMap<>();
            skipWs(s, p);
            if (peek(s, p) == '}') {
                p[0]++;
                return m;
            }
            while (true) {
                skipWs(s, p);
                String k = readString(s, p);
                skipWs(s, p);
                expect(s, p, ':');
                skipWs(s, p);
                m.put(k, readValue(s, p));
                skipWs(s, p);
                char d = peek(s, p);
                p[0]++;
                if (d == ',') continue;
                if (d == '}') return m;
                throw new IllegalArgumentException("Invalid JSON object");
            }
        }
        if (c == '[') {
            p[0]++;
            List<Object> list = new ArrayList<>();
            skipWs(s, p);
            if (peek(s, p) == ']') {
                p[0]++;
                return list;
            }
            while (true) {
                skipWs(s, p);
                list.add(readValue(s, p));
                skipWs(s, p);
                char d = peek(s, p);
                p[0]++;
                if (d == ',') continue;
                if (d == ']') return list;
                throw new IllegalArgumentException("Invalid JSON array");
            }
        }
        if (c == '"') return readString(s, p);
        int start = p[0];
        while (p[0] < s.length() && ",]} \t\r\n".indexOf(s.charAt(p[0])) < 0) p[0]++;
        String t = s.substring(start, p[0]);
        if (t.equals("true")) return Boolean.TRUE;
        if (t.equals("false")) return Boolean.FALSE;
        if (t.equals("null")) return null;
        try {
            return Long.valueOf(t);
        } catch (NumberFormatException e) {
            return Double.valueOf(t); // throws NumberFormatException (an IllegalArgumentException) if invalid
        }
    }

    public static Map<String, String> parseFlat(String json) {
        Map<String, String> map = new LinkedHashMap<>();
        if (json == null || json.trim().isEmpty()) return map;
        int[] p = {0};
        skipWs(json, p);
        expect(json, p, '{');
        skipWs(json, p);
        if (peek(json, p) == '}') return map;
        while (true) {
            skipWs(json, p);
            String key = readString(json, p);
            skipWs(json, p);
            expect(json, p, ':');
            skipWs(json, p);
            String val;
            if (peek(json, p) == '"') {
                val = readString(json, p);
            } else {
                int start = p[0];
                while (p[0] < json.length() && ",} \t\r\n".indexOf(json.charAt(p[0])) < 0) p[0]++;
                val = json.substring(start, p[0]);
                if (val.isEmpty() || val.startsWith("{") || val.startsWith("[")) {
                    throw new IllegalArgumentException("Nested JSON values are not supported");
                }
                if (val.equals("null")) val = null;
            }
            map.put(key, val);
            skipWs(json, p);
            char c = peek(json, p);
            p[0]++;
            if (c == ',') continue;
            if (c == '}') break;
            throw new IllegalArgumentException("Invalid JSON");
        }
        return map;
    }

    private static char peek(String s, int[] p) {
        if (p[0] >= s.length()) throw new IllegalArgumentException("Unexpected end of JSON");
        return s.charAt(p[0]);
    }

    private static void expect(String s, int[] p, char c) {
        if (peek(s, p) != c) throw new IllegalArgumentException("Invalid JSON: expected '" + c + "'");
        p[0]++;
    }

    private static void skipWs(String s, int[] p) {
        while (p[0] < s.length() && Character.isWhitespace(s.charAt(p[0]))) p[0]++;
    }

    private static String readString(String s, int[] p) {
        expect(s, p, '"');
        StringBuilder b = new StringBuilder();
        while (true) {
            char c = peek(s, p);
            p[0]++;
            if (c == '"') break;
            if (c != '\\') {
                b.append(c);
                continue;
            }
            char e = peek(s, p);
            p[0]++;
            switch (e) {
                case '"':  b.append('"'); break;
                case '\\': b.append('\\'); break;
                case '/':  b.append('/'); break;
                case 'n':  b.append('\n'); break;
                case 'r':  b.append('\r'); break;
                case 't':  b.append('\t'); break;
                case 'b':  b.append('\b'); break;
                case 'f':  b.append('\f'); break;
                case 'u':
                    if (p[0] + 4 > s.length()) throw new IllegalArgumentException("Invalid unicode escape");
                    b.append((char) Integer.parseInt(s.substring(p[0], p[0] + 4), 16));
                    p[0] += 4;
                    break;
                default:
                    throw new IllegalArgumentException("Invalid escape in JSON string");
            }
        }
        return b.toString();
    }
}
