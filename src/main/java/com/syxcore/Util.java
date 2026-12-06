package com.syxcore;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.text.SimpleDateFormat;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Helpers that work from 1.8 to 1.21 (no version specific API). */
public final class Util {
    private Util() {}

    /** Minor version: 8 for 1.8.x, 21 for 1.21.x */
    public static final int MINOR;

    static {
        int m = 8;
        try {
            String[] p = Bukkit.getBukkitVersion().split("-")[0].split("\\.");
            m = Integer.parseInt(p[1]);
        } catch (Throwable ignored) { }
        MINOR = m;
    }

    private static final char S = '\u00a7';
    private static final int[][] LEGACY = {
            {0x000000, '0'}, {0x0000AA, '1'}, {0x00AA00, '2'}, {0x00AAAA, '3'},
            {0xAA0000, '4'}, {0xAA00AA, '5'}, {0xFFAA00, '6'}, {0xAAAAAA, '7'},
            {0x555555, '8'}, {0x5555FF, '9'}, {0x55FF55, 'a'}, {0x55FFFF, 'b'},
            {0xFF5555, 'c'}, {0xFF55FF, 'd'}, {0xFFFF55, 'e'}, {0xFFFFFF, 'f'}};

    private static final Pattern GRAD = Pattern.compile("<gradient:([#0-9a-fA-F:]+)>(.*?)</gradient>");
    private static final Pattern HEX = Pattern.compile("<#([0-9a-fA-F]{6})>|&#([0-9a-fA-F]{6})");
    private static final Pattern TAG = Pattern.compile("<(/?)([a-z_]+)>");
    private static final Pattern STRIP = Pattern.compile("(?i)\u00a7x(?:\u00a7[0-9a-f]){6}|\u00a7[0-9a-fk-or]");
    private static final Pattern FIRST = Pattern.compile("(?i)(\u00a7x(?:\u00a7[0-9a-f]){6}|\u00a7[0-9a-f])");
    private static final Map<String, String> TAGS = new HashMap<String, String>();

    static {
        String[][] t = {{"black", "0"}, {"dark_blue", "1"}, {"dark_green", "2"}, {"dark_aqua", "3"}, {"dark_red", "4"},
                {"dark_purple", "5"}, {"gold", "6"}, {"gray", "7"}, {"dark_gray", "8"}, {"blue", "9"}, {"green", "a"},
                {"aqua", "b"}, {"red", "c"}, {"light_purple", "d"}, {"yellow", "e"}, {"white", "f"}, {"bold", "l"},
                {"italic", "o"}, {"underlined", "n"}, {"strikethrough", "m"}, {"obfuscated", "k"}, {"reset", "r"}};
        for (String[] x : t) TAGS.put(x[0], x[1]);
    }

    public static boolean hexSupported() { return MINOR >= 16; }

    public static String colorCode(int rgb) {
        if (hexSupported()) {
            String h = String.format("%06x", rgb & 0xFFFFFF);
            StringBuilder sb = new StringBuilder().append(S).append('x');
            for (char c : h.toCharArray()) sb.append(S).append(c);
            return sb.toString();
        }
        int r = (rgb >> 16) & 255, g = (rgb >> 8) & 255, b = rgb & 255;
        long bd = Long.MAX_VALUE;
        int best = 'f';
        for (int[] l : LEGACY) {
            int dr = r - ((l[0] >> 16) & 255), dg = g - ((l[0] >> 8) & 255), db = b - (l[0] & 255);
            long d = (long) dr * dr + (long) dg * dg + (long) db * db;
            if (d < bd) { bd = d; best = l[1]; }
        }
        return "" + S + (char) best;
    }

    private static int lerp(int a, int b, double t) {
        int r = (int) Math.round(((a >> 16) & 255) + (((b >> 16) & 255) - ((a >> 16) & 255)) * t);
        int g = (int) Math.round(((a >> 8) & 255) + (((b >> 8) & 255) - ((a >> 8) & 255)) * t);
        int bl = (int) Math.round((a & 255) + ((b & 255) - (a & 255)) * t);
        return (r << 16) | (g << 8) | bl;
    }

    private static String gradient(String text, String stops) {
        List<Integer> cols = new ArrayList<Integer>();
        for (String p : stops.split(":")) {
            try { cols.add(Integer.parseInt(p.replace("#", ""), 16)); } catch (Exception ignored) { }
        }
        if (cols.isEmpty()) return text;
        StringBuilder fmt = new StringBuilder();
        StringBuilder plain = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ((c == '&' || c == S) && i + 1 < text.length()) {
                char n = Character.toLowerCase(text.charAt(i + 1));
                if ("lonmk".indexOf(n) >= 0) { fmt.append(S).append(n); i++; continue; }
                if ("0123456789abcdefr".indexOf(n) >= 0) { i++; continue; }
            }
            plain.append(c);
        }
        int n = plain.length();
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < n; i++) {
            double t = n <= 1 ? 0 : (double) i / (n - 1);
            int rgb;
            if (cols.size() == 1) rgb = cols.get(0);
            else {
                double pos = t * (cols.size() - 1);
                int idx = Math.min((int) pos, cols.size() - 2);
                rgb = lerp(cols.get(idx), cols.get(idx + 1), pos - idx);
            }
            out.append(colorCode(rgb)).append(fmt).append(plain.charAt(i));
        }
        return out.toString();
    }

    /** Supports &c codes, &#rrggbb, MiniMessage-like tags (<red>, <bold>, <#ff0000>, <gradient:#a:#b>text</gradient>). */
    public static String color(String s) {
        if (s == null) return "";
        Matcher m = GRAD.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) m.appendReplacement(sb, Matcher.quoteReplacement(gradient(m.group(2), m.group(1))));
        m.appendTail(sb);
        s = sb.toString();

        m = HEX.matcher(s);
        sb = new StringBuffer();
        while (m.find()) {
            String h = m.group(1) != null ? m.group(1) : m.group(2);
            m.appendReplacement(sb, Matcher.quoteReplacement(colorCode(Integer.parseInt(h, 16))));
        }
        m.appendTail(sb);
        s = sb.toString();

        m = TAG.matcher(s);
        sb = new StringBuffer();
        while (m.find()) {
            String code = TAGS.get(m.group(2).toLowerCase());
            if (code == null) m.appendReplacement(sb, Matcher.quoteReplacement(m.group()));
            else m.appendReplacement(sb, Matcher.quoteReplacement(m.group(1).isEmpty() ? ("" + S + code) : ("" + S + "r")));
        }
        m.appendTail(sb);
        return ChatColor.translateAlternateColorCodes('&', sb.toString());
    }

    public static String strip(String s) {
        return s == null ? "" : STRIP.matcher(s).replaceAll("");
    }

    /** Shrinks a colored string to fit scoreboard prefix limits (16 chars before 1.13, 64 after). */
    public static String fit(String colored, int limit) {
        if (colored.length() <= limit) return colored;
        Matcher m = FIRST.matcher(colored);
        String first = m.find() ? m.group(1) : "";
        String s = first + strip(colored);
        return s.length() <= limit ? s : s.substring(0, limit);
    }

    public static Material mat(String name) {
        try { return Material.getMaterial(name); } catch (Throwable t) { return null; }
    }

    // ---- time helpers ----
    public static long parseDur(String s) {
        if (s == null || s.isEmpty() || s.equalsIgnoreCase("perm") || s.equalsIgnoreCase("permanent")
                || s.equalsIgnoreCase("permanente") || s.equals("0")) return 0;
        Matcher m = Pattern.compile("(\\d+)([smhdwy])").matcher(s.toLowerCase());
        long t = 0;
        boolean any = false;
        while (m.find()) {
            long n = Long.parseLong(m.group(1));
            any = true;
            switch (m.group(2).charAt(0)) {
                case 's': t += n * 1000L; break;
                case 'm': t += n * 60000L; break;
                case 'h': t += n * 3600000L; break;
                case 'd': t += n * 86400000L; break;
                case 'w': t += n * 604800000L; break;
                default: t += n * 31536000000L; break;
            }
        }
        return any ? t : -1;
    }

    public static String fmtDur(long ms) {
        if (ms <= 0) return "permanente";
        long s = ms / 1000;
        long d = s / 86400, h = (s % 86400) / 3600, m = (s % 3600) / 60;
        StringBuilder sb = new StringBuilder();
        if (d > 0) sb.append(d).append("d ");
        if (h > 0) sb.append(h).append("h ");
        if (m > 0 || sb.length() == 0) sb.append(m).append("m");
        return sb.toString().trim();
    }

    public static String ago(long ms) {
        long s = Math.max(0, ms / 1000);
        if (s < 60) return s + "s";
        if (s < 3600) return (s / 60) + "m";
        if (s < 86400) return (s / 3600) + "h";
        return (s / 86400) + "d";
    }

    public static String date(long ms) {
        if (ms <= 0) return "-";
        return new SimpleDateFormat("yyyy-MM-dd HH:mm").format(new Date(ms));
    }

    public static String cut(String s, int n) {
        if (s == null) return "";
        return s.length() <= n ? s : s.substring(0, n - 1) + "…";
    }

    public static List<String> splitList(String s) {
        List<String> out = new ArrayList<String>();
        if (s == null) return out;
        for (String p : s.split("[,\\n\\r]+")) {
            p = p.trim();
            if (!p.isEmpty()) out.add(p);
        }
        return out;
    }

    /** Sends a message with a really clickable link (Spigot/Paper chat components); falls back to plain text. */
    public static void sendLink(CommandSender s, String before, String label, String url) {
        if (s instanceof Player) {
            try {
                net.md_5.bungee.api.chat.TextComponent base = new net.md_5.bungee.api.chat.TextComponent(color(before));
                net.md_5.bungee.api.chat.TextComponent link = new net.md_5.bungee.api.chat.TextComponent(color(label));
                link.setClickEvent(new net.md_5.bungee.api.chat.ClickEvent(net.md_5.bungee.api.chat.ClickEvent.Action.OPEN_URL, url));
                link.setHoverEvent(new net.md_5.bungee.api.chat.HoverEvent(net.md_5.bungee.api.chat.HoverEvent.Action.SHOW_TEXT,
                        new net.md_5.bungee.api.chat.BaseComponent[]{new net.md_5.bungee.api.chat.TextComponent(color("&7" + url))}));
                base.addExtra(link);
                ((Player) s).spigot().sendMessage(base);
                return;
            } catch (Throwable ignored) { }
        }
        s.sendMessage(color(before + url));
    }
}
