package com.syxcore;

import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

import java.io.File;
import java.io.IOException;
import java.util.*;

public class TicketManager implements Listener {

    public static class Ticket {
        public int id;
        public String type = "TICKET", player = "", message = "", status = "OPEN", source = "game", assignee = "";
        public long created, updated;
        public boolean unread;
        public List<String> replies = new ArrayList<String>(); // time|author|text
    }

    private final SyxCore pl;
    private final File file;
    private final Map<Integer, Ticket> tickets = new TreeMap<Integer, Ticket>();
    private int next = 1;

    public TicketManager(SyxCore pl) {
        this.pl = pl;
        this.file = new File(pl.data, "tickets.yml");
    }

    public synchronized void load() {
        tickets.clear();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        next = y.getInt("next", 1);
        ConfigurationSection s = y.getConfigurationSection("t");
        if (s == null) return;
        for (String k : s.getKeys(false)) {
            ConfigurationSection c = s.getConfigurationSection(k);
            Ticket t = new Ticket();
            t.id = Integer.parseInt(k);
            t.type = c.getString("type", "TICKET");
            t.player = c.getString("player", "");
            t.message = c.getString("message", "");
            t.status = c.getString("status", "OPEN");
            t.source = c.getString("source", "game");
            t.assignee = c.getString("assignee", "");
            t.created = c.getLong("created");
            t.updated = c.getLong("updated");
            t.unread = c.getBoolean("unread");
            t.replies = new ArrayList<String>(c.getStringList("replies"));
            tickets.put(t.id, t);
        }
    }

    public synchronized void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("next", next);
        for (Ticket t : tickets.values()) {
            String k = "t." + t.id;
            y.set(k + ".type", t.type);
            y.set(k + ".player", t.player);
            y.set(k + ".message", t.message);
            y.set(k + ".status", t.status);
            y.set(k + ".source", t.source);
            y.set(k + ".assignee", t.assignee);
            y.set(k + ".created", t.created);
            y.set(k + ".updated", t.updated);
            y.set(k + ".unread", t.unread);
            y.set(k + ".replies", t.replies);
        }
        try { y.save(file); } catch (IOException e) { pl.getLogger().warning("tickets.yml: " + e.getMessage()); }
    }

    public synchronized Ticket get(int id) { return tickets.get(id); }

    public synchronized List<Ticket> list(String status, String player) {
        List<Ticket> l = new ArrayList<Ticket>();
        for (Ticket t : tickets.values()) {
            if (status != null && !status.isEmpty() && !t.status.equalsIgnoreCase(status)) continue;
            if (player != null && !player.isEmpty() && !t.player.equalsIgnoreCase(player)) continue;
            l.add(t);
        }
        Collections.reverse(l);
        return l;
    }

    public int create(String type, String player, String message, String source) {
        Ticket t = new Ticket();
        synchronized (this) {
            t.id = next++;
            t.type = type;
            t.player = player;
            t.message = message;
            t.source = source;
            t.created = t.updated = System.currentTimeMillis();
            tickets.put(t.id, t);
            save();
        }
        pl.notifyStaff("&8[&b" + type + "&8] &7#" + t.id + " &f" + player + "&7: &f" + Util.cut(message, 70)
                + " &8(&7/ticket view " + t.id + "&8)");
        pl.web.push(Json.o().s("type", "ticket").n("id", t.id).s("text", type + " #" + t.id + " " + player).toString());
        pl.net.discord("🎫 **" + type + " #" + t.id + "** de **" + player + "** (" + source + "): " + Util.cut(message, 300));
        return t.id;
    }

    public boolean reply(int id, String author, String text, boolean fromStaff) {
        Ticket t;
        synchronized (this) {
            t = tickets.get(id);
            if (t == null) return false;
            t.replies.add(System.currentTimeMillis() + "|" + author + "|" + text.replace("|", "/"));
            t.updated = System.currentTimeMillis();
            if (fromStaff) t.unread = true;
            save();
        }
        if (fromStaff) {
            Player p = Bukkit.getPlayerExact(t.player);
            if (p != null) {
                p.sendMessage(Util.color("&8[&bTicket #" + id + "&8] &f" + author + "&7: &f" + text));
                t.unread = false;
            }
        } else {
            pl.notifyStaff("&8[&bTicket #" + id + "&8] &f" + author + "&7: &f" + Util.cut(text, 80));
        }
        pl.web.push(Json.o().s("type", "ticket").n("id", id).s("text", "Respuesta en #" + id).toString());
        return true;
    }

    /** Accept: for APPEAL tickets this unbans the player. */
    public boolean resolve(int id, String status, String by) {
        Ticket t;
        synchronized (this) {
            t = tickets.get(id);
            if (t == null) return false;
            t.status = status;
            t.assignee = by;
            t.updated = System.currentTimeMillis();
            t.unread = true;
            t.replies.add(System.currentTimeMillis() + "|" + by + "|[sistema] ticket " + status);
            save();
        }
        if (t.type.equals("APPEAL") && status.equals("ACCEPTED")) {
            UUID u = pl.uuidOf(t.player);
            pl.bans.unban(u, t.player, by, true);
        }
        pl.notifyStaff("&8(Silent) &7" + by + " " + status.toLowerCase() + " &f#" + id);
        pl.web.push(Json.o().s("type", "ticket").n("id", id).s("text", "#" + id + " " + status).toString());
        return true;
    }

    public String toJson(Ticket t, boolean full) {
        Json.O o = Json.o().n("id", t.id).s("type", t.type).s("player", t.player).s("status", t.status)
                .s("source", t.source).s("assignee", t.assignee).n("created", t.created).n("updated", t.updated)
                .s("message", t.message);
        if (full) {
            List<String> r = new ArrayList<String>();
            for (String line : t.replies) {
                String[] a = line.split("\\|", 3);
                if (a.length < 3) continue;
                r.add(Json.o().s("time", a[0]).s("author", a[1]).s("text", a[2]).toString());
            }
            o.r("replies", Json.arr(r));
        }
        return o.toString();
    }

    public synchronized String listJson(String status) {
        List<String> l = new ArrayList<String>();
        for (Ticket t : list(status, null)) l.add(toJson(t, true));
        return Json.arr(l);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        final Player p = e.getPlayer();
        int n = 0;
        synchronized (this) {
            for (Ticket t : tickets.values()) if (t.unread && t.player.equalsIgnoreCase(p.getName())) { n++; t.unread = false; }
            if (n > 0) save();
        }
        if (n > 0) {
            final int c = n;
            Bukkit.getScheduler().runTaskLater(pl, new Runnable() {
                public void run() { p.sendMessage(Util.color("&8[&bTicket&8] &7Tienes &f" + c + " &7actualización(es). Usa &f/ticket mine")); }
            }, 40L);
        }
        if (p.hasPermission("syx.staff")) {
            int open = 0;
            synchronized (this) { for (Ticket t : tickets.values()) if (t.status.equals("OPEN")) open++; }
            if (open > 0) {
                final int o = open;
                Bukkit.getScheduler().runTaskLater(pl, new Runnable() {
                    public void run() { p.sendMessage(Util.color("&8[&bTicket&8] &7Hay &f" + o + " &7ticket(s) abiertos. &f/ticket list")); }
                }, 60L);
            }
        }
    }
}
