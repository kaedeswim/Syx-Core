package com.syxcore;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.io.*;
import java.util.*;

/**
 * Keeps a rolling buffer (default 30s) of movement + actions per player.
 * A moderator can save it and play it back in slow motion (spectator mode + a ghost armor stand).
 */
public class ReplayManager implements Listener {

    static class Frame { long t; String w; double x, y, z; float yaw, pitch; byte flags; }
    static class Ev { long t; String text; }

    static class Replay {
        String id, player, by, reason;
        long saved;
        List<Frame> frames = new ArrayList<Frame>();
        List<Ev> evs = new ArrayList<Ev>();
    }

    static class Session {
        Player mod; Replay r; ArmorStand stand; BukkitTask task;
        double speed = 0.25, pos = 0;
        boolean paused;
        int idx, evIdx;
        Location oldLoc; GameMode oldGm; boolean oldFly, oldAllowFly;
    }

    private final SyxCore pl;
    private final File dir;
    private final Map<UUID, LinkedList<Frame>> frames = new HashMap<UUID, LinkedList<Frame>>();
    private final Map<UUID, LinkedList<Ev>> evs = new HashMap<UUID, LinkedList<Ev>>();
    private final Map<UUID, Session> sessions = new HashMap<UUID, Session>();
    private long window = 30000;

    public ReplayManager(SyxCore pl) {
        this.pl = pl;
        this.dir = new File(pl.data, "replays");
        dir.mkdirs();
    }

    public void start() {
        window = pl.getConfig().getInt("replay.seconds", 30) * 1000L;
        int period = Math.max(1, pl.getConfig().getInt("replay.sample-ticks", 2));
        Bukkit.getScheduler().runTaskTimer(pl, new Runnable() {
            public void run() { sample(); }
        }, 20L, period);
    }

    private void sample() {
        long now = System.currentTimeMillis();
        for (Player p : Bukkit.getOnlinePlayers()) {
            LinkedList<Frame> l = frames.get(p.getUniqueId());
            if (l == null) { l = new LinkedList<Frame>(); frames.put(p.getUniqueId(), l); }
            Location loc = p.getLocation();
            Frame f = new Frame();
            f.t = now;
            f.w = loc.getWorld().getName();
            f.x = loc.getX(); f.y = loc.getY(); f.z = loc.getZ();
            f.yaw = loc.getYaw(); f.pitch = loc.getPitch();
            f.flags = (byte) ((p.isSneaking() ? 1 : 0) | (p.isSprinting() ? 2 : 0) | (p.isFlying() ? 4 : 0));
            l.add(f);
            while (!l.isEmpty() && now - l.getFirst().t > window) l.removeFirst();
            if (pl.cheat != null) pl.cheat.check(p, loc, now);
        }
        // forget players that left more than a minute ago
        Iterator<Map.Entry<UUID, LinkedList<Frame>>> it = frames.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, LinkedList<Frame>> e = it.next();
            if (Bukkit.getPlayer(e.getKey()) == null && (e.getValue().isEmpty() || now - e.getValue().getLast().t > 60000)) {
                it.remove();
                evs.remove(e.getKey());
            }
        }
    }

    private void ev(Player p, String text) {
        LinkedList<Ev> l = evs.get(p.getUniqueId());
        if (l == null) { l = new LinkedList<Ev>(); evs.put(p.getUniqueId(), l); }
        Ev e = new Ev();
        e.t = System.currentTimeMillis();
        e.text = text;
        l.add(e);
        while (!l.isEmpty() && e.t - l.getFirst().t > window) l.removeFirst();
    }

    // ------------------------------------------------------------ save / list / load
    /** Main thread. Returns replay id or null if nothing recorded. */
    public String save(Player target, String by, String reason) {
        LinkedList<Frame> f = frames.get(target.getUniqueId());
        if (f == null || f.isEmpty()) return null;
        String id = Long.toString(System.currentTimeMillis(), 36);
        File out = new File(dir, id + "_" + target.getName() + ".rpl");
        LinkedList<Ev> e = evs.get(target.getUniqueId());
        try (DataOutputStream o = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(out)))) {
            o.writeUTF(target.getName());
            o.writeUTF(by);
            o.writeUTF(reason == null ? "" : reason);
            o.writeLong(System.currentTimeMillis());
            o.writeInt(f.size());
            for (Frame fr : f) {
                o.writeLong(fr.t); o.writeUTF(fr.w);
                o.writeDouble(fr.x); o.writeDouble(fr.y); o.writeDouble(fr.z);
                o.writeFloat(fr.yaw); o.writeFloat(fr.pitch); o.writeByte(fr.flags);
            }
            int n = e == null ? 0 : e.size();
            o.writeInt(n);
            if (e != null) for (Ev ev : e) { o.writeLong(ev.t); o.writeUTF(ev.text); }
        } catch (IOException ex) {
            pl.getLogger().warning("replay: " + ex.getMessage());
            return null;
        }
        pl.notifyStaff("&8(Silent) &7" + by + " saved replay &f" + id + " &7of &f" + target.getName());
        return id;
    }

    private File find(String id) {
        File[] fs = dir.listFiles();
        if (fs == null) return null;
        for (File f : fs) if (f.getName().startsWith(id + "_") || f.getName().equals(id + ".rpl")) return f;
        return null;
    }

    private Replay load(File file, boolean headerOnly) throws IOException {
        Replay r = new Replay();
        String n = file.getName();
        r.id = n.substring(0, n.indexOf('_'));
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(file)))) {
            r.player = in.readUTF(); r.by = in.readUTF(); r.reason = in.readUTF(); r.saved = in.readLong();
            int fc = in.readInt();
            if (headerOnly) { r.frames = null; return r; }
            for (int i = 0; i < fc; i++) {
                Frame f = new Frame();
                f.t = in.readLong(); f.w = in.readUTF();
                f.x = in.readDouble(); f.y = in.readDouble(); f.z = in.readDouble();
                f.yaw = in.readFloat(); f.pitch = in.readFloat(); f.flags = in.readByte();
                r.frames.add(f);
            }
            int ec = in.readInt();
            for (int i = 0; i < ec; i++) { Ev e = new Ev(); e.t = in.readLong(); e.text = in.readUTF(); r.evs.add(e); }
        }
        return r;
    }

    public String listJson() {
        File[] fs = dir.listFiles();
        List<String> out = new ArrayList<String>();
        if (fs != null) {
            Arrays.sort(fs, Collections.reverseOrder());
            for (File f : fs) {
                try {
                    Replay r = load(f, true);
                    out.add(Json.o().s("id", r.id).s("player", r.player).s("by", r.by).s("reason", r.reason).n("saved", r.saved).toString());
                } catch (Exception ignored) { }
            }
        }
        return Json.arr(out);
    }

    // ------------------------------------------------------------ playback
    public String play(final Player mod, String id, double speed) {
        stop(mod);
        File f = find(id);
        if (f == null) return "No existe ese replay.";
        final Replay r;
        try { r = load(f, false); } catch (IOException e) { return "Archivo corrupto."; }
        if (r.frames.isEmpty()) return "Replay vacío.";
        Frame first = r.frames.get(0);
        World w = Bukkit.getWorld(first.w);
        if (w == null) return "El mundo '" + first.w + "' no existe en este servidor.";

        final Session s = new Session();
        s.mod = mod; s.r = r; s.speed = speed;
        s.oldLoc = mod.getLocation(); s.oldGm = mod.getGameMode(); s.oldFly = mod.isFlying(); s.oldAllowFly = mod.getAllowFlight();
        Location l = loc(first);
        ArmorStand st = w.spawn(l, ArmorStand.class);
        try { st.setGravity(false); } catch (Throwable ignored) { }
        try { st.setBasePlate(false); } catch (Throwable ignored) { }
        try { st.setArms(true); } catch (Throwable ignored) { }
        st.setCustomName(Util.color("&c" + r.player + " &7(replay)"));
        st.setCustomNameVisible(true);
        try { st.setHelmet(head(r.player)); } catch (Throwable ignored) { }
        s.stand = st;

        mod.setGameMode(GameMode.SPECTATOR);
        mod.teleport(l.clone().add(0, 3, 0));
        sessions.put(mod.getUniqueId(), s);
        mod.sendMessage(Util.color("&8[&bReplay&8] &7Reproduciendo &f" + r.player + " &7(" + (r.frames.size() / 10) + "s aprox) a &f" + speed
                + "x&7. Comandos: &f/replay pause|speed <x>|seek <seg>|stop"));
        if (!r.reason.isEmpty()) mod.sendMessage(Util.color("&8[&bReplay&8] &7Motivo: &f" + r.reason));

        s.task = new BukkitRunnable() {
            public void run() { tick(s); }
        }.runTaskTimer(pl, 1L, 1L);
        return null;
    }

    private ItemStack head(String owner) {
        Material m = Util.mat("PLAYER_HEAD");
        ItemStack it = m != null ? new ItemStack(m) : new ItemStack(Util.mat("SKULL_ITEM"), 1, (short) 3);
        if (it.getItemMeta() instanceof SkullMeta) {
            SkullMeta sm = (SkullMeta) it.getItemMeta();
            sm.setOwner(owner);
            it.setItemMeta(sm);
        }
        return it;
    }

    private Location loc(Frame f) {
        World w = Bukkit.getWorld(f.w);
        return new Location(w, f.x, f.y, f.z, f.yaw, f.pitch);
    }

    private void tick(Session s) {
        if (!s.mod.isOnline()) { stop(s.mod); return; }
        List<Frame> fr = s.r.frames;
        long t0 = fr.get(0).t;
        double dur = fr.get(fr.size() - 1).t - t0;
        if (!s.paused) s.pos += 50.0 * s.speed;
        if (s.pos >= dur) {
            s.mod.sendMessage(Util.color("&8[&bReplay&8] &7Fin del replay."));
            stop(s.mod);
            return;
        }
        if (s.idx >= fr.size() || fr.get(s.idx).t - t0 > s.pos) s.idx = 0;
        while (s.idx < fr.size() - 2 && fr.get(s.idx + 1).t - t0 <= s.pos) s.idx++;
        Frame a = fr.get(s.idx), b = fr.get(Math.min(s.idx + 1, fr.size() - 1));
        double span = Math.max(1, b.t - a.t);
        double k = Math.max(0, Math.min(1, (s.pos - (a.t - t0)) / span));
        Location l = loc(a);
        if (l.getWorld() != null) {
            if (a.w.equals(b.w)) {
                l.setX(a.x + (b.x - a.x) * k);
                l.setY(a.y + (b.y - a.y) * k);
                l.setZ(a.z + (b.z - a.z) * k);
                l.setYaw(b.yaw);
                l.setPitch(b.pitch);
            }
            try { s.stand.teleport(l); } catch (Throwable ignored) { }
        }
        // events
        if (s.evIdx > 0 && s.evIdx <= s.r.evs.size() && s.r.evs.get(s.evIdx - 1).t - t0 > s.pos) s.evIdx = 0;
        while (s.evIdx < s.r.evs.size() && s.r.evs.get(s.evIdx).t - t0 <= s.pos) {
            s.mod.sendMessage(Util.color("&8[&bReplay&8] &e" + s.r.evs.get(s.evIdx).text));
            s.evIdx++;
        }
    }

    public boolean stop(Player mod) {
        Session s = sessions.remove(mod.getUniqueId());
        if (s == null) return false;
        if (s.task != null) s.task.cancel();
        if (s.stand != null) s.stand.remove();
        try {
            mod.setGameMode(s.oldGm);
            mod.teleport(s.oldLoc);
            mod.setAllowFlight(s.oldAllowFly);
            mod.setFlying(s.oldFly && s.oldAllowFly);
        } catch (Throwable ignored) { }
        mod.sendMessage(Util.color("&8[&bReplay&8] &7Replay detenido."));
        return true;
    }

    public void stopAll() {
        for (Session s : new ArrayList<Session>(sessions.values())) stop(s.mod);
    }

    public Session session(Player p) { return sessions.get(p.getUniqueId()); }

    public void seek(Player p, double seconds) {
        Session s = sessions.get(p.getUniqueId());
        if (s == null) return;
        s.pos = Math.max(0, seconds * 1000.0);
        s.idx = 0;
        s.evIdx = 0;
    }

    // ------------------------------------------------------------ recording listeners
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        ev(e.getPlayer(), "rompió " + e.getBlock().getType().name());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        ev(e.getPlayer(), "colocó " + e.getBlock().getType().name());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof Player) {
            Entity v = e.getEntity();
            ev((Player) e.getDamager(), "golpeó a " + v.getType().name()
                    + (v instanceof Player ? ":" + ((Player) v).getName() : "") + " (" + Math.round(e.getFinalDamage() * 10) / 10.0 + ")");
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        stop(e.getPlayer());
    }

    /** {savedMs, id, reason} for a player (timeline). */
    public List<String[]> listFor(String name) {
        List<String[]> out = new ArrayList<String[]>();
        File[] fs = dir.listFiles();
        if (fs == null) return out;
        for (File f : fs) {
            try {
                Replay r = load(f, true);
                if (r.player.equalsIgnoreCase(name)) out.add(new String[]{String.valueOf(r.saved), r.id, r.reason});
            } catch (Exception ignored) { }
        }
        return out;
    }
}
