package com.syxcore;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.io.*;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;

/** Word filter, anti-spam, staff chat and a searchable chat history. */
public class ChatGuard implements Listener {
    private final SyxCore pl;
    private final File file;
    private final Map<UUID, Long> lastTime = new HashMap<UUID, Long>();
    private final Map<UUID, String> lastMsg = new HashMap<UUID, String>();
    private final Map<UUID, Long> lastMsgTime = new HashMap<UUID, Long>();
    private final LinkedList<String[]> mem = new LinkedList<String[]>(); // t, name, msg (newest first)
    private final ConcurrentLinkedQueue<String> queue = new ConcurrentLinkedQueue<String>();
    private final List<String> words = new ArrayList<String>();

    public ChatGuard(SyxCore pl) {
        this.pl = pl;
        this.file = new File(pl.data, "chat.tsv");
    }

    public void load() {
        words.clear();
        for (String w : pl.getConfig().getStringList("chat.filter.words")) {
            String n = normalize(w);
            if (!n.isEmpty()) words.add(n);
        }
        synchronized (mem) {
            mem.clear();
            if (!file.exists()) return;
            try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(file), "UTF-8"))) {
                String ln;
                while ((ln = r.readLine()) != null) {
                    String[] a = ln.split("\t", 3);
                    if (a.length < 3) continue;
                    mem.addFirst(a);
                    while (mem.size() > 3000) mem.removeLast();
                }
            } catch (IOException ignored) { }
        }
    }

    public void flush() {
        if (queue.isEmpty()) return;
        try {
            if (file.exists() && file.length() > 20L * 1024 * 1024) {
                File old = new File(file.getParentFile(), "chat.old.tsv");
                if (old.exists()) old.delete();
                file.renameTo(old);
            }
            try (Writer w = new OutputStreamWriter(new FileOutputStream(file, true), "UTF-8")) {
                String s;
                while ((s = queue.poll()) != null) w.write(s + "\n");
            }
        } catch (IOException ignored) { }
    }

    private static String normalize(String s) {
        StringBuilder sb = new StringBuilder();
        for (char c : s.toLowerCase().toCharArray()) {
            switch (c) {
                case '4': case '@': c = 'a'; break;
                case '3': c = 'e'; break;
                case '1': case '!': c = 'i'; break;
                case '0': c = 'o'; break;
                case '$': case '5': c = 's'; break;
                default: break;
            }
            if (c >= 'a' && c <= 'z') sb.append(c);
        }
        return sb.toString();
    }

    public void staffChat(String from, String msg) {
        String line = Util.color("&8[&cStaff&8] &f" + from + "&7: &b" + msg);
        for (Player p : Bukkit.getOnlinePlayers()) if (p.hasPermission("syx.staff")) p.sendMessage(line);
        pl.web.push(Json.o().s("type", "action").s("text", "[StaffChat] " + from + ": " + msg).toString());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onChat(final AsyncPlayerChatEvent e) {
        final Player p = e.getPlayer();
        String msg = e.getMessage();
        String sp = pl.getConfig().getString("staffchat.prefix", "#");
        if (sp != null && !sp.isEmpty() && msg.startsWith(sp) && p.hasPermission("syx.staff")) {
            e.setCancelled(true);
            staffChat(p.getName(), msg.substring(sp.length()).trim());
            return;
        }
        if (p.hasPermission("syx.chat.bypass")) return;
        long now = System.currentTimeMillis();
        if (pl.getConfig().getBoolean("chat.spam.enabled", true)) {
            Long lt = lastTime.get(p.getUniqueId());
            lastTime.put(p.getUniqueId(), now);
            if (lt != null && now - lt < pl.getConfig().getInt("chat.spam.interval-ms", 800)) {
                e.setCancelled(true);
                p.sendMessage(pl.lang.t(p, "spam"));
                return;
            }
            String lm = lastMsg.get(p.getUniqueId());
            Long lmt = lastMsgTime.get(p.getUniqueId());
            if (lm != null && lm.equalsIgnoreCase(msg) && lmt != null && now - lmt < 10000) {
                e.setCancelled(true);
                p.sendMessage(pl.lang.t(p, "repeat"));
                return;
            }
            lastMsg.put(p.getUniqueId(), msg);
            lastMsgTime.put(p.getUniqueId(), now);
        }
        if (pl.getConfig().getBoolean("chat.filter.enabled", true) && !words.isEmpty()) {
            String n = normalize(msg);
            for (String w : words) {
                if (n.contains(w)) {
                    e.setCancelled(true);
                    p.sendMessage(pl.lang.t(p, "filter"));
                    final String original = msg;
                    Bukkit.getScheduler().runTask(pl, new Runnable() {
                        public void run() {
                            pl.notifyStaff("&8[&cFiltro&8] &f" + p.getName() + "&7: &c" + Util.cut(original, 80));
                            int pts = pl.getConfig().getInt("chat.filter.warn-points", 1);
                            if (pts > 0) pl.sanctions.warn(p.getUniqueId(), p.getName(), "Lenguaje no permitido en el chat", "SyxCore", pts);
                        }
                    });
                    return;
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void record(AsyncPlayerChatEvent e) {
        String[] a = {String.valueOf(System.currentTimeMillis()), e.getPlayer().getName(), Util.strip(e.getMessage()).replace('\t', ' ')};
        synchronized (mem) {
            mem.addFirst(a);
            while (mem.size() > 3000) mem.removeLast();
        }
        queue.add(a[0] + "\t" + a[1] + "\t" + a[2]);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        lastTime.remove(e.getPlayer().getUniqueId());
        lastMsg.remove(e.getPlayer().getUniqueId());
        lastMsgTime.remove(e.getPlayer().getUniqueId());
    }

    public String searchJson(String q, String name, int limit) {
        String ql = q == null ? "" : q.toLowerCase();
        List<String> out = new ArrayList<String>();
        synchronized (mem) {
            for (String[] a : mem) {
                if (!name.isEmpty() && !a[1].equalsIgnoreCase(name)) continue;
                if (!ql.isEmpty() && !a[2].toLowerCase().contains(ql)) continue;
                out.add(Json.o().s("t", a[0]).s("name", a[1]).s("msg", a[2]).toString());
                if (out.size() >= limit) break;
            }
        }
        return Json.arr(out);
    }
}
