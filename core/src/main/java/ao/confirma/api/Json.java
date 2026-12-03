package ao.confirma.api;

import java.util.*;

/** Leitor e escritor de JSON mínimo, sem dependências. Objetos -> LinkedHashMap, listas -> ArrayList. */
public final class Json {

    private final String s;
    private int i;

    private Json(String s) { this.s = s; }

    public static Object parse(String texto) {
        Json j = new Json(texto);
        j.espacos();
        Object v = j.valor();
        j.espacos();
        if (j.i != j.s.length()) throw new IllegalArgumentException("JSON inválido: conteúdo a mais na posição " + j.i);
        return v;
    }

    private Object valor() {
        if (i >= s.length()) throw erro("fim inesperado");
        char c = s.charAt(i);
        return switch (c) {
            case '{' -> objeto();
            case '[' -> lista();
            case '"' -> texto();
            case 't' -> literal("true", Boolean.TRUE);
            case 'f' -> literal("false", Boolean.FALSE);
            case 'n' -> literal("null", null);
            default -> numero();
        };
    }

    private Map<String, Object> objeto() {
        Map<String, Object> m = new LinkedHashMap<>();
        i++; espacos();
        if (s.charAt(i) == '}') { i++; return m; }
        while (true) {
            espacos();
            if (s.charAt(i) != '"') throw erro("esperava uma chave");
            String k = texto();
            espacos();
            if (s.charAt(i++) != ':') throw erro("esperava ':'");
            espacos();
            m.put(k, valor());
            espacos();
            char c = s.charAt(i++);
            if (c == '}') return m;
            if (c != ',') throw erro("esperava ',' ou '}'");
        }
    }

    private List<Object> lista() {
        List<Object> l = new ArrayList<>();
        i++; espacos();
        if (s.charAt(i) == ']') { i++; return l; }
        while (true) {
            espacos();
            l.add(valor());
            espacos();
            char c = s.charAt(i++);
            if (c == ']') return l;
            if (c != ',') throw erro("esperava ',' ou ']'");
        }
    }

    private String texto() {
        StringBuilder b = new StringBuilder();
        i++;
        while (true) {
            if (i >= s.length()) throw erro("texto não terminado");
            char c = s.charAt(i++);
            if (c == '"') return b.toString();
            if (c == '\\') {
                char e = s.charAt(i++);
                switch (e) {
                    case '"', '\\', '/' -> b.append(e);
                    case 'b' -> b.append('\b');
                    case 'f' -> b.append('\f');
                    case 'n' -> b.append('\n');
                    case 'r' -> b.append('\r');
                    case 't' -> b.append('\t');
                    case 'u' -> { b.append((char) Integer.parseInt(s.substring(i, i + 4), 16)); i += 4; }
                    default -> throw erro("escape inválido");
                }
            } else b.append(c);
        }
    }

    private Object numero() {
        int ini = i;
        while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) i++;
        String n = s.substring(ini, i);
        if (n.isEmpty()) throw erro("valor inválido");
        if (n.contains(".") || n.contains("e") || n.contains("E")) return Double.parseDouble(n);
        return Long.parseLong(n);
    }

    private Object literal(String lit, Object v) {
        if (!s.startsWith(lit, i)) throw erro("valor inválido");
        i += lit.length();
        return v;
    }

    private void espacos() { while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++; }

    private IllegalArgumentException erro(String m) { return new IllegalArgumentException("JSON inválido: " + m + " (posição " + i + ")"); }

    // ---------- Escrita ----------
    public static String stringify(Object v) {
        StringBuilder b = new StringBuilder();
        escreve(b, v);
        return b.toString();
    }

    private static void escreve(StringBuilder b, Object v) {
        if (v == null) b.append("null");
        else if (v instanceof String t) escreveTexto(b, t);
        else if (v instanceof Boolean || v instanceof Integer || v instanceof Long) b.append(v);
        else if (v instanceof Double d) b.append(d % 1 == 0 && Math.abs(d) < 1e15 ? String.valueOf(d.longValue()) : d.toString());
        else if (v instanceof Enum<?> e) escreveTexto(b, e.name());
        else if (v instanceof Map<?, ?> m) {
            b.append('{');
            boolean primeiro = true;
            for (var e : m.entrySet()) {
                if (!primeiro) b.append(',');
                primeiro = false;
                escreveTexto(b, String.valueOf(e.getKey()));
                b.append(':');
                escreve(b, e.getValue());
            }
            b.append('}');
        } else if (v instanceof Collection<?> c) {
            b.append('[');
            boolean primeiro = true;
            for (Object o : c) {
                if (!primeiro) b.append(',');
                primeiro = false;
                escreve(b, o);
            }
            b.append(']');
        } else escreveTexto(b, v.toString());
    }

    private static void escreveTexto(StringBuilder b, String t) {
        b.append('"');
        for (char c : t.toCharArray()) {
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                default -> { if (c < 0x20) b.append(String.format("\\u%04x", (int) c)); else b.append(c); }
            }
        }
        b.append('"');
    }
}
