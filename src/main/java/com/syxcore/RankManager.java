package com.syxcore;

import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.util.*;

public class RankManager implements Listener {

    public static class Rank {
        public String name, prefix = "", suffix = "";
        public int weight;
        public boolean def;
        public List<String> perms = new ArrayList<String>();
        public List<String> inherits = new ArrayList<String>();
        public List<String> servers = new ArrayList<String>(); // empty = all servers
    }

    public static class PData {
        public UUID id;
        public String name;
        public String rank;      // null = default rank
        public String nick, tag; // identity overrides
        public long expires;     // 0 = permanent
        public Map<String, Long> temp = new LinkedHashMap<String, Long>();
    }

    private final SyxCore pl;
    private final File rankFile, playerFile, logFile;
    private final Map<String, Rank> ranks = new LinkedHashMap<String, Rank>();
    private final Map<UUID, PData> data = new HashMap<UUID, PData>();
    private final Map<UUID, PermissionAttachment> attach = new HashMap<UUID, PermissionAttachment>();
    private final LinkedList<String> history = new LinkedList<String>();
    private volatile boolean dirty;

    public RankManager(SyxCore pl) {
        this.pl = pl;
        rankFile = new File(pl.data, "ranks.yml");
        playerFile = new File(pl.data, "players.yml");
        logFile = new File(pl.data, "grants.log");
    }

    // ------------------------------------------------------------ load / save
    public synchronized void load() {
        ranks.clear();
        data.clear();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(rankFile);
        readRanks(y.getConfigurationSection("ranks"));
        if (ranks.isEmpty()) defaults();

        YamlConfiguration p = YamlConfiguration.loadConfiguration(playerFile);
        ConfigurationSection ps = p.getConfigurationSection("players");
        if (ps != null) {
            for (String k : ps.getKeys(false)) {
                try {
                    ConfigurationSection s = ps.getConfigurationSection(k);
                    PData d = new PData();
                    d.id = UUID.fromString(k);
                    d.name = s.getString("name", "?");
                    d.rank = s.getString("rank", null);
                    d.expires = s.getLong("expires", 0);
                    d.nick = s.getString("nick", null);
                    d.tag = s.getString("tag", null);
                    for (String t : s.getStringList("temp")) {
                        String[] a = t.split("\\|");
                        d.temp.put(a[0], a.length > 1 ? Long.parseLong(a[1]) : 0L);
                    }
                    data.put(d.id, d);
                } catch (Exception ignored) { }
            }
        }
        try {
            if (logFile.exists()) {
                List<String> all = java.nio.file.Files.readAllLines(logFile.toPath(), java.nio.charset.StandardCharsets.UTF_8);
                for (int i = Math.max(0, all.size() - 200); i < all.size(); i++) history.add(all.get(i));
            }
        } catch (Exception ignored) { }
    }

    private void defaults() {
        mk("default", "&7", "", 0, true, "", "");
        mk("vip", "<gradient:#f6d365:#fda085>[VIP]</gradient> ", "", 10, false, "", "default");
        mk("helper", "<gradient:#43e97b:#38f9d7>[Helper]</gradient> ", "", 50, false, "syx.staff", "default");
        mk("mod", "<gradient:#4facfe:#00f2fe>[Mod]</gradient> ", "", 70, false, "syx.staff,syx.ticket", "helper");
        mk("admin", "<gradient:#fa709a:#fee140>[Admin]</gradient> ", "", 90, false, "syx.admin", "mod");
        mk("owner", "<gradient:#ff0844:#ffb199>[Owner]</gradient> ", "", 100, false, "syx.admin,syx.staff", "admin");
        dirty = true;
    }

    private void mk(String n, String pre, String suf, int w, boolean def, String perms, String inh) {
        Rank r = new Rank();
        r.name = n; r.prefix = pre; r.suffix = suf; r.weight = w; r.def = def;
        r.perms = Util.splitList(perms);
        r.inherits = Util.splitList(inh);
        ranks.put(n.toLowerCase(), r);
    }

    private void readRanks(ConfigurationSection rs) {
        if (rs == null) return;
        for (String k : rs.getKeys(false)) {
            ConfigurationSection s = rs.getConfigurationSection(k);
            if (s == null) continue;
            Rank r = new Rank();
            r.name = k;
            r.prefix = s.getString("prefix", "");
            r.suffix = s.getString("suffix", "");
            r.weight = s.getInt("weight", 0);
            r.def = s.getBoolean("default", false);
            r.perms = new ArrayList<String>(s.getStringList("permissions"));
            r.inherits = new ArrayList<String>(s.getStringList("inherits"));
            r.servers = new ArrayList<String>(s.getStringList("servers"));
            ranks.put(k.toLowerCase(), r);
        }
    }

    private void writeRanks(ConfigurationSection rs) {
        for (Rank r : ranks.values()) {
            ConfigurationSection s = rs.createSection(r.name);
            s.set("prefix", r.prefix);
            s.set("suffix", r.suffix);
            s.set("weight", r.weight);
            s.set("default", r.def);
            s.set("permissions", r.perms);
            s.set("inherits", r.inherits);
            s.set("servers", r.servers);
        }
    }

    public synchronized void save() {
        if (!dirty) return;
        dirty = false;
        try {
            YamlConfiguration y = new YamlConfiguration();
            writeRanks(y.createSection("ranks"));
            y.save(rankFile);
            YamlConfiguration p = new YamlConfiguration();
            for (PData d : data.values()) {
                String k = "players." + d.id;
                p.set(k + ".name", d.name);
                if (d.rank != null) { p.set(k + ".rank", d.rank); p.set(k + ".expires", d.expires); }
                if (d.nick != null) p.set(k + ".nick", d.nick);
                if (d.tag != null) p.set(k + ".tag", d.tag);
                if (!d.temp.isEmpty()) {
                    List<String> l = new ArrayList<String>();
                    for (Map.Entry<String, Long> e : d.temp.entrySet()) l.add(e.getKey() + "|" + e.getValue());
                    p.set(k + ".temp", l);
                }
            }
            p.save(playerFile);
        } catch (IOException e) {
            pl.getLogger().warning("No se pudo guardar rangos: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------ queries
    public synchronized Rank getRank(String n) { return n == null ? null : ranks.get(n.toLowerCase()); }

    public synchronized Rank defaultRank() {
        for (Rank r : ranks.values()) if (r.def) return r;
        return ranks.values().iterator().next();
    }

    public synchronized List<Rank> sorted() {
        List<Rank> l = new ArrayList<Rank>(ranks.values());
        Collections.sort(l, new Comparator<Rank>() {
            public int compare(Rank a, Rank b) { return b.weight - a.weight; }
        });
        return l;
    }

    public synchronized Rank rankOf(UUID id) {
        PData d = data.get(id);
        if (d != null && d.rank != null && (d.expires == 0 || d.expires > System.currentTimeMillis())) {
            Rank r = getRank(d.rank);
            if (r != null && applies(r)) return r;
        }
        return defaultRank();
    }

    public synchronized PData pdata(UUID id) { return data.get(id); }

    public synchronized UUID findByName(String n) {
        for (PData d : data.values()) if (d.name != null && d.name.equalsIgnoreCase(n)) return d.id;
        return null;
    }

    private PData pd(UUID id, String name) {
        PData d = data.get(id);
        if (d == null) { d = new PData(); d.id = id; d.name = name; data.put(id, d); }
        if (name != null) d.name = name;
        return d;
    }

    public synchronized List<String> history() { return new ArrayList<String>(history); }

    private void log(String s) {
        String line = Util.date(System.currentTimeMillis()) + " " + s;
        history.add(line);
        while (history.size() > 200) history.removeFirst();
        try (FileWriter w = new FileWriter(logFile, true)) { w.write(line + "\n"); } catch (IOException ignored) { }
        pl.web.push(Json.o().s("type", "action").s("text", s).toString());
        pl.notifyStaff("&8(Silent) &7" + s);
    }

    // ------------------------------------------------------------ mutations (call on main thread)
    public synchronized boolean setRank(UUID id, String name, String rank, long durMs, String by, boolean propagate) {
        Rank r = getRank(rank);
        if (r == null) return false;
        PData d = pd(id, name);
        d.rank = r.name;
        d.expires = durMs > 0 ? System.currentTimeMillis() + durMs : 0;
        dirty = true;
        log(by + " edit rank " + name + " -> " + r.name + (durMs > 0 ? " (" + Util.fmtDur(durMs) + ")" : ""));
        Player p = Bukkit.getPlayer(id);
        if (p != null) apply(p);
        if (propagate) pl.net.syncRank(id, name, r.name, d.expires);
        return true;
    }

    public synchronized void removeRank(UUID id, String name, String by, boolean propagate) {
        PData d = pd(id, name);
        d.rank = null;
        d.expires = 0;
        dirty = true;
        log(by + " remove rank " + name);
        Player p = Bukkit.getPlayer(id);
        if (p != null) apply(p);
        if (propagate) pl.net.syncRank(id, name, "", 0);
    }

    /** used by network sync: rank may be "" for default. */
    public synchronized void applyRemote(UUID id, String name, String rank, long expires) {
        PData d = pd(id, name);
        d.rank = (rank == null || rank.isEmpty()) ? null : rank;
        d.expires = expires;
        dirty = true;
        Player p = Bukkit.getPlayer(id);
        if (p != null) apply(p);
    }

    public synchronized void addTemp(UUID id, String name, String node, long durMs, String by) {
        PData d = pd(id, name);
        d.temp.put(node, durMs > 0 ? System.currentTimeMillis() + durMs : 0L);
        dirty = true;
        log(by + " temp perm " + node + " -> " + name + " (" + Util.fmtDur(durMs) + ")");
        Player p = Bukkit.getPlayer(id);
        if (p != null) apply(p);
    }

    public synchronized void saveRank(Rank r, boolean propagate) {
        if (r.def) for (Rank o : ranks.values()) if (o != r) o.def = false;
        ranks.put(r.name.toLowerCase(), r);
        dirty = true;
        log("Rank editor: " + r.name + " (peso " + r.weight + ")");
        applyAll();
        if (propagate) pl.net.syncRanks();
    }

    public synchronized boolean deleteRank(String name, boolean propagate) {
        Rank r = getRank(name);
        if (r == null || r.def) return false;
        ranks.remove(r.name.toLowerCase());
        for (PData d : data.values()) if (r.name.equalsIgnoreCase(d.rank)) { d.rank = null; d.expires = 0; }
        for (Rank o : ranks.values()) o.inherits.remove(r.name);
        dirty = true;
        log("Rank editor: deleted " + r.name);
        applyAll();
        if (propagate) pl.net.syncRanks();
        return true;
    }

    public synchronized String exportRanks() {
        YamlConfiguration y = new YamlConfiguration();
        writeRanks(y.createSection("ranks"));
        return y.saveToString();
    }

    public synchronized void importRanks(String yaml) throws Exception {
        YamlConfiguration y = new YamlConfiguration();
        y.loadFromString(yaml);
        Map<String, Rank> backup = new LinkedHashMap<String, Rank>(ranks);
        ranks.clear();
        readRanks(y.getConfigurationSection("ranks"));
        if (ranks.isEmpty()) { ranks.putAll(backup); return; }
        dirty = true;
        applyAll();
    }

    public synchronized void checkExpiry() {
        long now = System.currentTimeMillis();
        for (PData d : data.values()) {
            boolean ch = false;
            if (d.rank != null && d.expires > 0 && d.expires < now) {
                log("Rank expired: " + d.name + " (" + d.rank + ")");
                d.rank = null; d.expires = 0; ch = true;
            }
            Iterator<Map.Entry<String, Long>> it = d.temp.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<String, Long> e = it.next();
                if (e.getValue() > 0 && e.getValue() < now) { it.remove(); ch = true; }
            }
            if (ch) {
                dirty = true;
                Player p = Bukkit.getPlayer(d.id);
                if (p != null) apply(p);
            }
        }
    }

    /** A rank limited to some servers / server groups only applies where listed (empty list = everywhere). */
    public boolean applies(Rank r) {
        if (r.servers == null || r.servers.isEmpty()) return true;
        String me = pl.serverName();
        List<String> groups = pl.getConfig().getStringList("server-groups");
        for (String x : r.servers) {
            if (x.equalsIgnoreCase(me)) return true;
            for (String g : groups) if (x.equalsIgnoreCase(g)) return true;
        }
        return false;
    }

    /** Prefix actually shown: the personal tag if one is set, otherwise the rank prefix. */
    public synchronized String prefixOf(UUID id) {
        PData d = data.get(id);
        if (d != null && d.tag != null) return d.tag + " ";
        return rankOf(id).prefix;
    }

    public synchronized String[] identity(UUID id) {
        PData d = data.get(id);
        return new String[]{d == null ? null : d.nick, d == null ? null : d.tag};
    }

    public synchronized void setIdentity(UUID id, String name, String nick, String tag, String by) {
        PData d = pd(id, name);
        d.nick = (nick == null || nick.isEmpty()) ? null : nick;
        d.tag = (tag == null || tag.isEmpty()) ? null : tag;
        dirty = true;
        log(by + " identity " + name + " nick=" + d.nick + " tag=" + d.tag);
        Player p = Bukkit.getPlayer(id);
        if (p != null) {
            p.setDisplayName(d.nick != null ? Util.color(d.nick) : p.getName());
            apply(p);
        }
    }

    public synchronized boolean hasRankPerm(UUID id, String node) {
        Map<String, Boolean> perms = new LinkedHashMap<String, Boolean>();
        collect(rankOf(id), perms, new HashSet<String>());
        PData d = data.get(id);
        long now = System.currentTimeMillis();
        if (d != null) for (Map.Entry<String, Long> e : d.temp.entrySet()) if (e.getValue() == 0 || e.getValue() > now) perms.put(e.getKey(), true);
        Boolean b = perms.get(node);
        return b != null && b;
    }

    // ------------------------------------------------------------ permissions + tab
    private void collect(Rank r, Map<String, Boolean> out, Set<String> seen) {
        if (r == null || !applies(r) || !seen.add(r.name.toLowerCase())) return;
        for (String i : r.inherits) collect(ranks.get(i.toLowerCase()), out, seen);
        for (String p : r.perms) {
            if (p.startsWith("-")) out.put(p.substring(1), false);
            else out.put(p, true);
        }
    }

    public synchronized void applyAll() {
        for (Player p : Bukkit.getOnlinePlayers()) apply(p);
    }

    public synchronized void apply(Player p) {
        PermissionAttachment old = attach.remove(p.getUniqueId());
        if (old != null) { try { p.removeAttachment(old); } catch (Throwable ignored) { } }
        PermissionAttachment a = p.addAttachment(pl);
        Map<String, Boolean> perms = new LinkedHashMap<String, Boolean>();
        collect(rankOf(p.getUniqueId()), perms, new HashSet<String>());
        PData d = data.get(p.getUniqueId());
        long now = System.currentTimeMillis();
        if (d != null) {
            for (Map.Entry<String, Long> e : d.temp.entrySet()) {
                if (e.getValue() == 0 || e.getValue() > now) {
                    String k = e.getKey();
                    if (k.startsWith("-")) perms.put(k.substring(1), false);
                    else perms.put(k, true);
                }
            }
        }
        for (Map.Entry<String, Boolean> e : perms.entrySet()) a.setPermission(e.getKey(), e.getValue());
        attach.put(p.getUniqueId(), a);
        p.recalculatePermissions();
        if (d != null && d.nick != null) p.setDisplayName(Util.color(d.nick));
        updateTab(p);
    }

    public synchronized void updateTab(Player p) {
        try {
            Rank r = rankOf(p.getUniqueId());
            Scoreboard sb = Bukkit.getScoreboardManager().getMainScoreboard();
            String tn = String.format("%03d", Math.max(0, 999 - r.weight)) + r.name;
            if (tn.length() > 16) tn = tn.substring(0, 16);
            for (Team t : sb.getTeams()) {
                String n = t.getName();
                if (n.length() > 3 && Character.isDigit(n.charAt(0)) && !n.equals(tn) && t.hasEntry(p.getName())) t.removeEntry(p.getName());
            }
            Team t = sb.getTeam(tn);
            if (t == null) t = sb.registerNewTeam(tn);
            String pre = Util.fit(Util.color(prefixOf(p.getUniqueId())), Util.MINOR >= 13 ? 64 : 16);
            try { t.setPrefix(pre); } catch (Throwable ex) { t.setPrefix(Util.fit(pre, 16)); }
            if (!t.hasEntry(p.getName())) t.addEntry(p.getName());
        } catch (Throwable ignored) { }
    }

    // ------------------------------------------------------------ listeners
    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        final Player p = e.getPlayer();
        synchronized (this) {
            PData d = data.get(p.getUniqueId());
            if (d == null) dirty = true;
            pd(p.getUniqueId(), p.getName());
        }
        Bukkit.getScheduler().runTask(pl, new Runnable() { public void run() { apply(p); } });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        synchronized (this) {
            PermissionAttachment a = attach.remove(e.getPlayer().getUniqueId());
            if (a != null) { try { e.getPlayer().removeAttachment(a); } catch (Throwable ignored) { } }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onChat(AsyncPlayerChatEvent e) {
        Player p = e.getPlayer();
        Rank r = rankOf(p.getUniqueId());
        String fmt = pl.getConfig().getString("chat.format", "{prefix}%1$s{suffix}&7: &f%2$s");
        fmt = fmt.replace("{prefix}", prefixOf(p.getUniqueId()).replace("%", "%%")).replace("{suffix}", r.suffix.replace("%", "%%"));
        try { e.setFormat(Util.color(fmt)); } catch (Throwable ignored) { }
        if (p.hasPermission("syx.chat.color")) e.setMessage(Util.color(e.getMessage()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChatWeb(AsyncPlayerChatEvent e) {
        pl.web.pushChat(e.getPlayer().getName(), Util.strip(e.getMessage()));
    }
}
