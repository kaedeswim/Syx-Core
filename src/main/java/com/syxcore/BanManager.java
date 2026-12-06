package com.syxcore;

import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;

import java.io.File;
import java.io.IOException;
import java.util.*;

public class BanManager implements Listener {

    public static class Ban {
        public UUID id;
        public String name, reason, by;
        public long time, expires;
    }

    private final SyxCore pl;
    private final File file;
    private final Map<UUID, Ban> bans = new LinkedHashMap<UUID, Ban>();

    public BanManager(SyxCore pl) {
        this.pl = pl;
        this.file = new File(pl.data, "bans.yml");
    }

    public synchronized void load() {
        bans.clear();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection s = y.getConfigurationSection("bans");
        if (s == null) return;
        for (String k : s.getKeys(false)) {
            try {
                ConfigurationSection c = s.getConfigurationSection(k);
                Ban b = new Ban();
                b.id = UUID.fromString(k);
                b.name = c.getString("name", "?");
                b.reason = c.getString("reason", "");
                b.by = c.getString("by", "?");
                b.time = c.getLong("time");
                b.expires = c.getLong("expires");
                bans.put(b.id, b);
            } catch (Exception ignored) { }
        }
    }

    public synchronized void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Ban b : bans.values()) {
            String k = "bans." + b.id;
            y.set(k + ".name", b.name);
            y.set(k + ".reason", b.reason);
            y.set(k + ".by", b.by);
            y.set(k + ".time", b.time);
            y.set(k + ".expires", b.expires);
        }
        try { y.save(file); } catch (IOException e) { pl.getLogger().warning("bans.yml: " + e.getMessage()); }
    }

    public synchronized Ban get(UUID id) {
        Ban b = bans.get(id);
        if (b != null && b.expires > 0 && b.expires < System.currentTimeMillis()) {
            bans.remove(id);
            save();
            return null;
        }
        return b;
    }

    public synchronized List<Ban> list() {
        List<Ban> l = new ArrayList<Ban>();
        for (UUID id : new ArrayList<UUID>(bans.keySet())) {
            Ban b = get(id);
            if (b != null) l.add(b);
        }
        return l;
    }

    /** Call on main thread (kicks the player if online). */
    public void ban(UUID id, String name, String reason, String by, long durMs, boolean propagate) {
        Ban b = new Ban();
        b.id = id;
        b.name = name;
        b.reason = (reason == null || reason.isEmpty()) ? "Sin razón" : reason;
        b.by = by;
        b.time = System.currentTimeMillis();
        b.expires = durMs > 0 ? b.time + durMs : 0;
        synchronized (this) { bans.put(id, b); save(); }
        if (pl.sanctions != null) pl.sanctions.record(name, "BAN", by, b.reason + " (" + Util.fmtDur(durMs) + ")");
        Player p = Bukkit.getPlayer(id);
        if (p != null) p.kickPlayer(Util.color(kickMessage(b)));
        pl.notifyStaff("&8(Silent) &c" + by + " &7banned &f" + name + " &7(" + Util.fmtDur(durMs) + "): &f" + b.reason);
        pl.web.push(Json.o().s("type", "action").s("text", by + " baneó a " + name + " (" + b.reason + ")").toString());
        pl.net.discord("🔨 **" + name + "** baneado por **" + by + "** (" + Util.fmtDur(durMs) + "): " + b.reason);
        if (propagate) pl.net.syncBan(b);
    }

    public void unban(UUID id, String name, String by, boolean propagate) {
        synchronized (this) { bans.remove(id); save(); }
        if (pl.sanctions != null) pl.sanctions.record(name, "UNBAN", by, "");
        pl.notifyStaff("&8(Silent) &a" + by + " &7unbanned &f" + name);
        pl.web.push(Json.o().s("type", "action").s("text", by + " desbaneó a " + name).toString());
        pl.net.discord("✅ **" + name + "** desbaneado por **" + by + "**");
        if (propagate) pl.net.syncUnban(id, name);
    }

    public void kick(Player p, String reason, String by) {
        if (pl.sanctions != null) pl.sanctions.record(p.getName(), "KICK", by, reason);
        p.kickPlayer(Util.color("&cHas sido expulsado\n&7" + (reason == null || reason.isEmpty() ? "Sin razón" : reason)));
        pl.notifyStaff("&8(Silent) &e" + by + " &7kicked &f" + p.getName());
    }

    public String kickMessage(Ban b) {
        String m = pl.getConfig().getString("messages.ban",
                "&c&lHas sido baneado\n\n&7Razón: &f{reason}\n&7Por: &f{by}\n&7Expira: &f{expires}\n\n&7Apela en: &b{appeal}");
        return m.replace("{reason}", b.reason).replace("{by}", b.by)
                .replace("{expires}", b.expires > 0 ? Util.date(b.expires) : "nunca")
                .replace("{appeal}", pl.web.publicUrl() + "/appeal");
    }

    public synchronized String listJson() {
        List<String> l = new ArrayList<String>();
        for (Ban b : list()) {
            l.add(Json.o().s("uuid", b.id.toString()).s("name", b.name).s("reason", b.reason).s("by", b.by)
                    .n("time", b.time).n("expires", b.expires).toString());
        }
        return Json.arr(l);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPre(AsyncPlayerPreLoginEvent e) {
        Ban b = get(e.getUniqueId());
        if (b != null) e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_BANNED, Util.color(kickMessage(b)));
    }
}
