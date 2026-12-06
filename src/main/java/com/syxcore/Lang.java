package com.syxcore;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Per-player language (es / en) for player-facing messages of the moderation modules. */
public class Lang {
    private static final Map<String, String[]> M = new HashMap<String, String[]>();

    private static void p(String k, String es, String en) { M.put(k, new String[]{es, en}); }

    static {
        p("muted", "&cEstás silenciado. Razón: &f{0} &7(expira: {1})", "&cYou are muted. Reason: &f{0} &7(expires: {1})");
        p("warned", "&e⚠ Has recibido un warn: &f{0} &7(puntos activos: {1})", "&e⚠ You received a warning: &f{0} &7(active points: {1})");
        p("unmuted", "&aYa puedes hablar de nuevo.", "&aYou can talk again.");
        p("filter", "&cTu mensaje fue bloqueado por el filtro del chat.", "&cYour message was blocked by the chat filter.");
        p("spam", "&cNo hagas spam: espera un momento.", "&cDon't spam: wait a moment.");
        p("repeat", "&cNo repitas el mismo mensaje.", "&cDon't repeat the same message.");
        p("wl", "&cLa whitelist de la network está activada.\n&7No estás autorizado.", "&cThe network whitelist is enabled.\n&7You are not authorized.");
        p("lang_set", "&aIdioma cambiado a Español.", "&aLanguage set to English.");
        p("lang_usage", "&7Uso: /lang <es|en>", "&7Usage: /lang <es|en>");
        p("cmd_muted", "&cNo puedes usar ese comando mientras estás silenciado.", "&cYou can't use that command while muted.");
        p("no_perm", "&cNo tienes permiso.", "&cYou don't have permission.");
    }

    private final SyxCore pl;
    private final File file;
    private YamlConfiguration y;

    public Lang(SyxCore pl) {
        this.pl = pl;
        this.file = new File(pl.data, "langs.yml");
        load();
    }

    public synchronized void load() { y = YamlConfiguration.loadConfiguration(file); }

    public synchronized String of(UUID id) {
        String l = y.getString("p." + id, null);
        return l != null ? l : pl.getConfig().getString("language", "es");
    }

    public synchronized void set(UUID id, String lang) {
        y.set("p." + id, lang);
        try { y.save(file); } catch (IOException ignored) { }
    }

    public String t(UUID id, String key, Object... args) {
        String[] v = M.get(key);
        if (v == null) return key;
        String s = of(id).equalsIgnoreCase("en") ? v[1] : v[0];
        for (int i = 0; i < args.length; i++) s = s.replace("{" + i + "}", String.valueOf(args[i]));
        return Util.color(s);
    }

    public String t(Player p, String key, Object... args) { return t(p.getUniqueId(), key, args); }
}
