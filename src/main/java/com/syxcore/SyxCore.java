package com.syxcore;

import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * SyxCore - All-in-One admin core (web panel, native ranks, replay, block inspector, tickets).
 * Compiled against the 1.8.8 API, uses no version specific calls, so it loads on 1.8 - 1.21.
 */
public class SyxCore extends JavaPlugin implements Listener {

    public static SyxCore I;

    public RankManager ranks;
    public BanManager bans;
    public TicketManager tickets;
    public BlockLog blocks;
    public ReplayManager replays;
    public DeathVault vault;
    public WebServer web;
    public Net net;
    public Gui gui;
    public Lang lang;
    public AuditLog audit;
    public SanctionManager sanctions;
    public Security security;
    public NetWhitelist wl;
    public ChatGuard chatGuard;
    public StaffMode staffMode;
    public CheatWatch cheat;
    public Backup backup;
    public File data;
    private ConsoleTail tail;

    private final Map<UUID, Consumer<String>> prompts = new ConcurrentHashMap<UUID, Consumer<String>>();
    private final LinkedList<double[]> history = new LinkedList<double[]>(); // time, tps, memMB, players, staffActions
    private final AtomicInteger staffActs = new AtomicInteger();
    private volatile double tps = 20.0;
    private long lastTick = System.nanoTime();

    // alts (ip -> names)
    private final File ipFile = new File("plugins/SyxCore/data/ips.yml");
    private YamlConfiguration ips;

    @Override
    public void onEnable() {
        I = this;
        saveDefaultConfig();
        data = new File(getDataFolder(), "data");
        data.mkdirs();

        net = new Net(this);
        web = new WebServer(this);
        ranks = new RankManager(this);
        bans = new BanManager(this);
        tickets = new TicketManager(this);
        blocks = new BlockLog(this);
        replays = new ReplayManager(this);
        vault = new DeathVault(this);
        gui = new Gui(this);
        lang = new Lang(this);
        audit = new AuditLog(this);
        sanctions = new SanctionManager(this);
        security = new Security(this);
        wl = new NetWhitelist(this);
        chatGuard = new ChatGuard(this);
        staffMode = new StaffMode(this);
        cheat = new CheatWatch(this);
        backup = new Backup(this);

        ranks.load();
        bans.load();
        tickets.load();
        blocks.load();
        audit.load();
        sanctions.load();
        wl.load();
        chatGuard.load();
        ips = YamlConfiguration.loadConfiguration(new File(data, "ips.yml"));

        PluginManager pm = Bukkit.getPluginManager();
        pm.registerEvents(this, this);
        pm.registerEvents(ranks, this);
        pm.registerEvents(bans, this);
        pm.registerEvents(tickets, this);
        pm.registerEvents(blocks, this);
        pm.registerEvents(replays, this);
        pm.registerEvents(vault, this);
        pm.registerEvents(gui, this);
        pm.registerEvents(sanctions, this);
        pm.registerEvents(security, this);
        pm.registerEvents(wl, this);
        pm.registerEvents(chatGuard, this);
        pm.registerEvents(staffMode, this);

        Commands c = new Commands(this);
        for (String n : new String[]{"syx", "rank", "grant", "ticket", "report", "replay", "alts", "gm"}) {
            PluginCommand pc = getCommand(n);
            if (pc != null) { pc.setExecutor(c); pc.setTabCompleter(c); }
        }
        Commands2 c2 = new Commands2(this);
        for (String n : new String[]{"mute", "unmute", "warn", "punishments", "swl", "vanish", "sc", "security", "lang"}) {
            PluginCommand pc = getCommand(n);
            if (pc != null) { pc.setExecutor(c2); pc.setTabCompleter(c2); }
        }

        // TPS measurement (version independent)
        Bukkit.getScheduler().runTaskTimer(this, new Runnable() {
            public void run() {
                long n = System.nanoTime();
                double ms = (n - lastTick) / 1e6;
                lastTick = n;
                if (ms > 0) tps = tps * 0.7 + Math.min(20.0, 20000.0 / ms) * 0.3;
            }
        }, 20L, 20L);
        // stats sample every 10s
        Bukkit.getScheduler().runTaskTimer(this, new Runnable() { public void run() { sample(); } }, 200L, 200L);
        // temp rank expiry every 30s
        Bukkit.getScheduler().runTaskTimer(this, new Runnable() { public void run() { ranks.checkExpiry(); } }, 600L, 600L);
        // async flush
        Bukkit.getScheduler().runTaskTimerAsynchronously(this, new Runnable() {
            public void run() { blocks.flush(); ranks.save(); chatGuard.flush(); }
        }, 200L, 200L);
        int bh = getConfig().getInt("backup.hours", 6);
        if (bh > 0) {
            Bukkit.getScheduler().runTaskTimerAsynchronously(this, new Runnable() {
                public void run() { backup.create(); }
            }, 20L * 60 * 5, 20L * 3600 * bh);
        }

        Hooks.init(this);
        replays.start();
        web.start();
        tail = new ConsoleTail(this);
        tail.start();

        getLogger().info("SyxCore activado (MC " + Bukkit.getBukkitVersion() + ").");
        getLogger().info("Panel web: " + web.publicUrl() + "/  -> usa /syx web en el juego/consola para tu link de acceso.");
        if (!net.syncEnabled()) getLogger().info("Sync de network desactivado: cambia network.secret en config.yml para activarlo.");
    }

    @Override
    public void onDisable() {
        try { replays.stopAll(); } catch (Throwable ignored) { }
        if (tail != null) tail.stop();
        if (web != null) web.stop();
        if (blocks != null) blocks.flush();
        if (chatGuard != null) chatGuard.flush();
        if (sanctions != null) sanctions.save();
        if (wl != null) wl.save();
        if (ranks != null) ranks.save();
        if (bans != null) bans.save();
        if (tickets != null) tickets.save();
        try { ips.save(new File(data, "ips.yml")); } catch (IOException ignored) { }
    }

    // ------------------------------------------------------------ helpers
    public double tps() { return tps; }

    public String serverName() { return getConfig().getString("server-name", "server"); }

    /** Run something on the main thread and wait for the result (used by the web threads). */
    public <T> T sync(Callable<T> c) throws Exception {
        if (Bukkit.isPrimaryThread()) return c.call();
        FutureTask<T> f = new FutureTask<T>(c);
        Bukkit.getScheduler().runTask(this, f);
        try {
            return f.get(8, TimeUnit.SECONDS);
        } catch (java.util.concurrent.ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException) throw (RuntimeException) cause;
            if (cause instanceof Exception) throw (Exception) cause;
            throw e;
        }
    }

    public void notifyStaff(final String msg) {
        if (!isEnabled()) return;
        Runnable r = new Runnable() {
            public void run() {
                String s = Util.color(msg);
                for (Player p : Bukkit.getOnlinePlayers()) if (p.hasPermission("syx.staff")) p.sendMessage(s);
            }
        };
        if (Bukkit.isPrimaryThread()) r.run();
        else Bukkit.getScheduler().runTask(this, r);
    }

    public void staffAction(String who, String what) {
        staffActs.incrementAndGet();
        getLogger().info("[Web] " + who + ": " + what);
        if (audit != null) audit.add(who, "web", what);
    }

    /** UUID of a name: online player, known player, or offline lookup. Main thread. */
    public UUID uuidOf(String name) {
        Player p = Bukkit.getPlayerExact(name);
        if (p != null) return p.getUniqueId();
        UUID u = ranks.findByName(name);
        if (u != null) return u;
        return Bukkit.getOfflinePlayer(name).getUniqueId();
    }

    public void prompt(Player p, String msg, Consumer<String> c) {
        prompts.put(p.getUniqueId(), c);
        p.sendMessage(Util.color(msg));
    }

    private void sample() {
        double mem = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / 1048576.0;
        double[] h = {System.currentTimeMillis(), Math.round(tps * 10) / 10.0, Math.round(mem), Bukkit.getOnlinePlayers().size(), staffActs.getAndSet(0)};
        synchronized (history) {
            history.add(h);
            while (history.size() > 180) history.removeFirst();
        }
        web.push(Json.o().s("type", "stats").n("tps", h[1]).n("mem", h[2]).n("players", h[3]).n("staff", h[4]).toString());
    }

    public String statsJson() {
        StringBuilder[] sb = new StringBuilder[5];
        for (int i = 0; i < 5; i++) sb[i] = new StringBuilder("[");
        synchronized (history) {
            boolean first = true;
            for (double[] h : history) {
                for (int i = 0; i < 5; i++) {
                    if (!first) sb[i].append(',');
                    sb[i].append(i == 0 ? String.valueOf((long) h[0]) : String.valueOf(h[i]));
                }
                first = false;
            }
        }
        return "{\"t\":" + sb[0] + "],\"tps\":" + sb[1] + "],\"mem\":" + sb[2] + "],\"players\":" + sb[3] + "],\"staff\":" + sb[4] + "]}";
    }

    /** Main thread: reload config and every data file. */
    public void reloadAll() {
        reloadConfig();
        ranks.load();
        bans.load();
        tickets.load();
        blocks.load();
        sanctions.load();
        wl.load();
        chatGuard.load();
        lang.load();
        cheat.reload();
        web.loadTokens();
        ranks.applyAll();
    }

    private void joinQuit(String kind, Player p) {
        String t = getConfig().getString("join-quit." + kind, "");
        if (t == null || t.isEmpty()) return;
        String raw = t.replace("{prefix}", ranks.prefixOf(p.getUniqueId())).replace("{player}", p.getName());
        Bukkit.broadcastMessage(Util.color(raw));
        if ("network".equalsIgnoreCase(getConfig().getString("join-quit.mode", "network"))) net.syncBroadcast(raw);
    }

    private static final Set<String> AUDITED = new HashSet<String>(Arrays.asList(
            "syx", "syxcore", "rank", "grant", "mute", "unmute", "warn", "swl", "vanish", "replay", "security", "punishments", "history", "sanctions"));

    // ------------------------------------------------------------ alts
    public synchronized List<String> altsOf(String name) {
        Set<String> out = new LinkedHashSet<String>();
        List<String> myIps = ips.getStringList("players." + name.toLowerCase());
        for (String ip : myIps) {
            for (String n : ips.getStringList("ips." + ip.replace('.', '_').replace(':', '_'))) {
                if (!n.equalsIgnoreCase(name)) out.add(n);
            }
        }
        return new ArrayList<String>(out);
    }

    public synchronized String lastIp(String name) {
        List<String> l = ips.getStringList("players." + name.toLowerCase());
        return l.isEmpty() ? "" : l.get(l.size() - 1);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (getConfig().getBoolean("join-quit.enabled", true)) {
            e.setJoinMessage(null);
            joinQuit("join", p);
        }
        if (p.getAddress() != null) {
            String ip = p.getAddress().getAddress().getHostAddress();
            synchronized (this) {
                String pk = "players." + p.getName().toLowerCase();
                List<String> mine = ips.getStringList(pk);
                if (!mine.contains(ip)) { mine.add(ip); ips.set(pk, mine); }
                String ik = "ips." + ip.replace('.', '_').replace(':', '_');
                List<String> names = ips.getStringList(ik);
                if (!names.contains(p.getName())) { names.add(p.getName()); ips.set(ik, names); }
            }
            List<String> alts = altsOf(p.getName());
            if (!alts.isEmpty()) notifyStaff("&8[&bAlts&8] &f" + p.getName() + " &7comparte IP con: &e" + alts);
        }
        web.push(Json.o().s("type", "join").s("name", p.getName()).toString());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        prompts.remove(e.getPlayer().getUniqueId());
        cheat.forget(e.getPlayer().getUniqueId());
        if (getConfig().getBoolean("join-quit.enabled", true)) {
            e.setQuitMessage(null);
            if (!staffMode.isVanished(e.getPlayer().getUniqueId())) joinQuit("quit", e.getPlayer());
        }
        web.push(Json.o().s("type", "quit").s("name", e.getPlayer().getName()).toString());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPromptChat(AsyncPlayerChatEvent e) {
        final Consumer<String> c = prompts.remove(e.getPlayer().getUniqueId());
        if (c == null) return;
        e.setCancelled(true);
        final String msg = e.getMessage();
        final Player p = e.getPlayer();
        Bukkit.getScheduler().runTask(this, new Runnable() {
            public void run() {
                if (msg.equalsIgnoreCase("cancel")) { p.sendMessage(Util.color("&cCancelado.")); return; }
                try { c.accept(msg); } catch (Throwable t) { p.sendMessage(Util.color("&cError: " + t)); }
            }
        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onCmd(PlayerCommandPreprocessEvent e) {
        if (!e.isCancelled() && e.getPlayer().hasPermission("syx.staff")) {
            staffActs.incrementAndGet();
            String m = e.getMessage().substring(1).trim();
            String root = m.split("\\s+")[0].toLowerCase();
            if (AUDITED.contains(root) && !m.toLowerCase().startsWith("syx confirm")) {
                String ip = e.getPlayer().getAddress() == null ? "?" : e.getPlayer().getAddress().getAddress().getHostAddress();
                audit.add(e.getPlayer().getName(), "cmd", "/" + Util.cut(m, 120) + " (" + ip + ")");
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onConsoleCmd(org.bukkit.event.server.ServerCommandEvent e) {
        String m = e.getCommand().trim();
        if (m.isEmpty()) return;
        String root = m.split("\\s+")[0].toLowerCase();
        if (AUDITED.contains(root) && !m.toLowerCase().startsWith("syx confirm")) audit.add("console", "cmd", Util.cut(m, 120));
    }
}
