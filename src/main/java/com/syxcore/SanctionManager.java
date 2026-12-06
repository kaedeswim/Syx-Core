package com.syxcore;

import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;

import java.io.*;
import java.util.*;

/** Mutes, warn points with automatic escalation, and a punishment history for every sanction type. */
public class SanctionManager implements Listener {

    public static class Mute { public UUID id; public String name, reason, by; public long time, expires; }
    public static class Warn { public long time; public String by, reason; public int points; }

    private final SyxCore pl;
    private final File file, hist;
    private final Map<UUID, Mute> mutes = new LinkedHashMap<UUID, Mute>();
    private final Map<UUID, List<Warn>> warns = new HashMap<UUID, List<Warn>>();

    public SanctionManager(SyxCore pl) {
        this.pl = pl;
        this.file = new File(pl.data, "sanctions.yml");
        this.hist = new File(pl.data, "punishments.tsv");
    }

    public synchronized void load() {
        mutes.clear();
        warns.clear();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection ms = y.getConfigurationSection("mutes");
        if (ms != null) {
            for (String k : ms.getKeys(false)) {
                try {
                    ConfigurationSection c = ms.getConfigurationSection(k);
                    Mute m = new Mute();
                    m.id = UUID.fromString(k);
                    m.name = c.getString("name", "?");
                    m.reason = c.getString("reason", "");
                    m.by = c.getString("by", "?");
                    m.time = c.getLong("time");
                    m.expires = c.getLong("expires");
                    mutes.put(m.id, m);
                } catch (Exception ignored) { }
            }
        }
        ConfigurationSection ws = y.getConfigurationSection("warns");
        if (ws != null) {
            for (String k : ws.getKeys(false)) {
                try {
                    List<Warn> l = new ArrayList<Warn>();
                    for (String s : ws.getStringList(k)) {
                        String[] a = s.split("\\|", 4);
                        Warn w = new Warn();
                        w.time = Long.parseLong(a[0]);
                        w.by = a[1];
                        w.points = Integer.parseInt(a[2]);
                        w.reason = a[3];
                        l.add(w);
                    }
                    warns.put(UUID.fromString(k), l);
                } catch (Exception ignored) { }
            }
        }
    }

    public synchronized void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Mute m : mutes.values()) {
            String k = "mutes." + m.id;
            y.set(k + ".name", m.name);
            y.set(k + ".reason", m.reason);
            y.set(k + ".by", m.by);
            y.set(k + ".time", m.time);
            y.set(k + ".expires", m.expires);
        }
        for (Map.Entry<UUID, List<Warn>> e : warns.entrySet()) {
            List<String> l = new ArrayList<String>();
            for (Warn w : e.getValue()) l.add(w.time + "|" + w.by.replace("|", "/") + "|" + w.points + "|" + w.reason.replace("|", "/"));
            y.set("warns." + e.getKey(), l);
        }
        try { y.save(file); } catch (IOException ex) { pl.getLogger().warning("sanctions.yml: " + ex.getMessage()); }
    }

    // ------------------------------------------------------------ history
    public void record(String name, String type, String by, String detail) {
        try (Writer w = new OutputStreamWriter(new FileOutputStream(hist, true), "UTF-8")) {
            w.write(System.currentTimeMillis() + "\t" + name + "\t" + type + "\t" + by + "\t" + (detail == null ? "" : detail.replace('\t', ' ').replace('\n', ' ')) + "\n");
        } catch (IOException ignored) { }
    }

    /** newest first: {ts, type, by, detail} */
    public List<String[]> history(String name, int limit) {
        List<String[]> out = new ArrayList<String[]>();
        if (!hist.exists()) return out;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(hist), "UTF-8"))) {
            String ln;
            while ((ln = r.readLine()) != null) {
                String[] a = ln.split("\t", 5);
                if (a.length < 5 || !a[1].equalsIgnoreCase(name)) continue;
                out.add(new String[]{a[0], a[2], a[3], a[4]});
            }
        } catch (IOException ignored) { }
        Collections.reverse(out);
        return out.size() > limit ? new ArrayList<String[]>(out.subList(0, limit)) : out;
    }

    // ------------------------------------------------------------ mutes
    public synchronized Mute getMute(UUID id) {
        Mute m = mutes.get(id);
        if (m != null && m.expires > 0 && m.expires < System.currentTimeMillis()) {
            mutes.remove(id);
            save();
            return null;
        }
        return m;
    }

    public void mute(UUID id, String name, String reason, String by, long durMs, boolean propagate) {
        Mute m = new Mute();
        m.id = id;
        m.name = name;
        m.reason = (reason == null || reason.isEmpty()) ? "Sin razón" : reason;
        m.by = by;
        m.time = System.currentTimeMillis();
        m.expires = durMs > 0 ? m.time + durMs : 0;
        synchronized (this) { mutes.put(id, m); save(); }
        record(name, "MUTE", by, m.reason + " (" + Util.fmtDur(durMs) + ")");
        Player p = Bukkit.getPlayer(id);
        if (p != null) p.sendMessage(pl.lang.t(p, "muted", m.reason, m.expires > 0 ? Util.date(m.expires) : "∞"));
        pl.notifyStaff("&8(Silent) &e" + by + " &7muted &f" + name + " &7(" + Util.fmtDur(durMs) + "): &f" + m.reason);
        pl.web.push(Json.o().s("type", "action").s("text", by + " silenció a " + name).toString());
        if (propagate) pl.net.syncMute(m);
    }

    public void unmute(UUID id, String name, String by, boolean propagate) {
        synchronized (this) { mutes.remove(id); save(); }
        record(name, "UNMUTE", by, "");
        Player p = Bukkit.getPlayer(id);
        if (p != null) p.sendMessage(pl.lang.t(p, "unmuted"));
        pl.notifyStaff("&8(Silent) &a" + by + " &7unmuted &f" + name);
        if (propagate) pl.net.syncUnmute(id, name);
    }

    // ------------------------------------------------------------ warns
    public synchronized int activePoints(UUID id) {
        List<Warn> l = warns.get(id);
        if (l == null) return 0;
        long min = System.currentTimeMillis() - pl.getConfig().getInt("warns.expire-days", 30) * 86400000L;
        int n = 0;
        for (Warn w : l) if (w.time >= min) n += w.points;
        return n;
    }

    public synchronized List<Warn> warnsOf(UUID id) {
        List<Warn> l = warns.get(id);
        return l == null ? new ArrayList<Warn>() : new ArrayList<Warn>(l);
    }

    /** Main thread. Returns the new active points. */
    public int warn(UUID id, String name, String reason, String by, int points) {
        int before, after;
        Warn w = new Warn();
        w.time = System.currentTimeMillis();
        w.by = by;
        w.reason = (reason == null || reason.isEmpty()) ? "Sin razón" : reason;
        w.points = Math.max(1, points);
        synchronized (this) {
            before = activePoints(id);
            List<Warn> l = warns.get(id);
            if (l == null) { l = new ArrayList<Warn>(); warns.put(id, l); }
            l.add(w);
            save();
            after = activePoints(id);
        }
        record(name, "WARN", by, w.reason + " (+" + w.points + ")");
        Player p = Bukkit.getPlayer(id);
        if (p != null) p.sendMessage(pl.lang.t(p, "warned", w.reason, after));
        pl.notifyStaff("&8(Silent) &e" + by + " &7warned &f" + name + " &7(+" + w.points + " = " + after + " pts): &f" + w.reason);
        pl.web.push(Json.o().s("type", "action").s("text", by + " warneó a " + name + " (" + after + " pts)").toString());
        escalate(id, name, before, after);
        return after;
    }

    private void escalate(UUID id, String name, int before, int after) {
        int bestPts = -1;
        String bestAct = null;
        long bestDur = 0;
        for (String e : pl.getConfig().getStringList("warns.escalation")) {
            try {
                String[] a = e.split(":");
                int pts = Integer.parseInt(a[0].trim());
                if (before < pts && after >= pts && pts > bestPts) {
                    bestPts = pts;
                    bestAct = a[1].trim().toLowerCase();
                    bestDur = a.length > 2 ? Math.max(0, Util.parseDur(a[2].trim())) : 0;
                }
            } catch (Exception ignored) { }
        }
        if (bestAct == null) return;
        String why = "Escalada automática por warns (" + after + " pts)";
        if (bestAct.equals("mute")) mute(id, name, why, "SyxCore", bestDur, true);
        else if (bestAct.equals("ban")) pl.bans.ban(id, name, why, "SyxCore", bestDur, true);
        else if (bestAct.equals("kick")) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) pl.bans.kick(p, why, "SyxCore");
        }
    }

    public String toJson(UUID id, String name) {
        Mute m = getMute(id);
        List<String> w = new ArrayList<String>();
        for (Warn x : warnsOf(id)) w.add(Json.o().n("time", x.time).s("by", x.by).s("reason", x.reason).n("points", x.points).toString());
        List<String> h = new ArrayList<String>();
        for (String[] a : history(name, 40)) h.add(Json.o().s("t", a[0]).s("type", a[1]).s("by", a[2]).s("detail", a[3]).toString());
        Json.O o = Json.o().n("points", activePoints(id)).r("warns", Json.arr(w)).r("history", Json.arr(h));
        if (m != null) o.r("mute", Json.o().s("reason", m.reason).s("by", m.by).n("expires", m.expires).toString());
        return o.toString();
    }

    // ------------------------------------------------------------ listeners
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onChat(AsyncPlayerChatEvent e) {
        Mute m = getMute(e.getPlayer().getUniqueId());
        if (m == null) return;
        e.setCancelled(true);
        e.getPlayer().sendMessage(pl.lang.t(e.getPlayer(), "muted", m.reason, m.expires > 0 ? Util.date(m.expires) : "∞"));
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onCmd(PlayerCommandPreprocessEvent e) {
        if (getMute(e.getPlayer().getUniqueId()) == null) return;
        String root = e.getMessage().substring(1).trim().toLowerCase().split("\\s+")[0];
        if (root.contains(":")) root = root.substring(root.indexOf(':') + 1);
        if (pl.getConfig().getStringList("mute.blocked-commands").contains(root)) {
            e.setCancelled(true);
            e.getPlayer().sendMessage(pl.lang.t(e.getPlayer(), "cmd_muted"));
        }
    }
}
