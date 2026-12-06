package com.syxcore;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** Tiny JSON writer so the plugin has zero dependencies. */
public final class Json {
    private Json() {}

    public static String q(String s) {
        if (s == null) return "null";
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        return sb.append('"').toString();
    }

    public static final class O {
        private final StringBuilder sb = new StringBuilder("{");
        private boolean first = true;

        private O k(String k) {
            if (!first) sb.append(',');
            first = false;
            sb.append(q(k)).append(':');
            return this;
        }

        public O s(String k, String v) { k(k); sb.append(q(v)); return this; }

        public O n(String k, Number v) {
            k(k);
            double d = v.doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) sb.append(0);
            else sb.append(v);
            return this;
        }

        public O b(String k, boolean v) { k(k); sb.append(v); return this; }

        /** raw JSON value (object / array) */
        public O r(String k, String raw) { k(k); sb.append(raw == null ? "null" : raw); return this; }

        @Override public String toString() { return sb.toString() + "}"; }
    }

    public static O o() { return new O(); }

    /** array of already-encoded JSON values */
    public static String arr(Collection<String> raw) {
        StringBuilder sb = new StringBuilder("[");
        boolean f = true;
        for (String s : raw) {
            if (!f) sb.append(',');
            f = false;
            sb.append(s);
        }
        return sb.append(']').toString();
    }

    public static String strArr(Collection<String> items) {
        List<String> l = new ArrayList<String>();
        for (String s : items) l.add(q(s));
        return arr(l);
    }
}
