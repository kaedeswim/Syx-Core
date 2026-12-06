package com.syxcore;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.DoubleChest;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.io.*;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;

public class BlockLog implements Listener {

    public static class Entry {
        public long t;
        public String player, action, world, detail;
        public int x, y, z;

        public String line() {
            return "&7" + Util.ago(System.currentTimeMillis() - t) + " &f" + player + " &e" + action + " &b" + detail
                    + " &8(" + world + " " + x + "," + y + "," + z + ")";
        }

        String tsv() {
            return t + "\t" + player + "\t" + action + "\t" + world + "\t" + x + "\t" + y + "\t" + z + "\t"
                    + detail.replace('\t', ' ').replace('\n', ' ');
        }

        String json() {
            return Json.o().n("t", t).s("player", player).s("action", action).s("world", world)
                    .n("x", x).n("y", y).n("z", z).s("detail", detail).toString();
        }
    }

    public static final String INSPECTOR_NAME = "&b&lSyx Inspector";

    private final SyxCore pl;
    private final File file;
    private final LinkedList<Entry> mem = new LinkedList<Entry>();
    private final ConcurrentLinkedQueue<String> queue = new ConcurrentLinkedQueue<String>();
    private final Set<String> valuable = new HashSet<String>();
    private final Map<String, Long> lastOpen = new HashMap<String, Long>();
    private final Map<UUID, Long> debounce = new HashMap<UUID, Long>();
    private int cap = 50000;

    public BlockLog(SyxCore pl) {
        this.pl = pl;
        this.file = new File(pl.data, "blocklog.tsv");
    }

    public void load() {
        valuable.clear();
        for (String s : pl.getConfig().getStringList("blocklog.blocks")) valuable.add(s.toUpperCase());
        cap = pl.getConfig().getInt("blocklog.memory-entries", 50000);
        synchronized (mem) {
            mem.clear();
            if (!file.exists()) return;
            try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(file), "UTF-8"))) {
                String ln;
                while ((ln = r.readLine()) != null) {
                    String[] a = ln.split("\t", 8);
                    if (a.length < 8) continue;
                    Entry e = new Entry();
                    try {
                        e.t = Long.parseLong(a[0]); e.player = a[1]; e.action = a[2]; e.world = a[3];
                        e.x = Integer.parseInt(a[4]); e.y = Integer.parseInt(a[5]); e.z = Integer.parseInt(a[6]); e.detail = a[7];
                    } catch (Exception ex) { continue; }
                    mem.addFirst(e);
                    while (mem.size() > cap) mem.removeLast();
                }
            } catch (IOException ignored) { }
        }
    }

    public void flush() {
        if (queue.isEmpty()) return;
        try {
            if (file.exists() && file.length() > 50L * 1024 * 1024) {
                File old = new File(file.getParentFile(), "blocklog.old.tsv");
                if (old.exists()) old.delete();
                file.renameTo(old);
            }
            try (Writer w = new OutputStreamWriter(new FileOutputStream(file, true), "UTF-8")) {
                String s;
                while ((s = queue.poll()) != null) w.write(s + "\n");
            }
        } catch (IOException e) {
            pl.getLogger().warning("blocklog: " + e.getMessage());
        }
    }

    public void add(String player, String action, Location l, String detail) {
        Entry e = new Entry();
        e.t = System.currentTimeMillis();
        e.player = player;
        e.action = action;
        e.world = l.getWorld() == null ? "?" : l.getWorld().getName();
        e.x = l.getBlockX(); e.y = l.getBlockY(); e.z = l.getBlockZ();
        e.detail = detail;
        synchronized (mem) {
            mem.addFirst(e);
            while (mem.size() > cap) mem.removeLast();
        }
        queue.add(e.tsv());
    }

    /** newest first. Any filter can be null/empty/-1 to ignore. */
    public List<Entry> query(String player, String action, long sinceMs, String world, int x, int y, int z, int radius, int limit) {
        List<Entry> out = new ArrayList<Entry>();
        long min = sinceMs > 0 ? System.currentTimeMillis() - sinceMs : 0;
        synchronized (mem) {
            for (Entry e : mem) {
                if (e.t < min) break;
                if (player != null && !player.isEmpty() && !e.player.equalsIgnoreCase(player)) continue;
                if (action != null && !action.isEmpty() && !e.action.equalsIgnoreCase(action)) continue;
                if (world != null) {
                    if (!e.world.equals(world)) continue;
                    if (Math.abs(e.x - x) > radius || Math.abs(e.y - y) > radius || Math.abs(e.z - z) > radius) continue;
                }
                out.add(e);
                if (out.size() >= limit) break;
            }
        }
        return out;
    }

    public String queryJson(String player, String action, long hours, int limit) {
        List<String> l = new ArrayList<String>();
        for (Entry e : query(player, action, hours * 3600000L, null, 0, 0, 0, 0, limit)) l.add(e.json());
        return Json.arr(l);
    }

    public ItemStack inspectorItem() {
        Material m = Util.mat("BLAZE_ROD");
        ItemStack it = new ItemStack(m);
        ItemMeta im = it.getItemMeta();
        im.setDisplayName(Util.color(INSPECTOR_NAME));
        im.setLore(Arrays.asList(Util.color("&7Click izq: historial del bloque"), Util.color("&7Click der: historial junto al bloque")));
        it.setItemMeta(im);
        return it;
    }

    private boolean isInspector(ItemStack it) {
        if (it == null || it.getType() != Material.BLAZE_ROD || !it.hasItemMeta()) return false;
        ItemMeta im = it.getItemMeta();
        return im.hasDisplayName() && im.getDisplayName().equals(Util.color(INSPECTOR_NAME));
    }

    public void show(Player p, Location l, int radius) {
        List<Entry> r = query(null, null, 0, l.getWorld().getName(), l.getBlockX(), l.getBlockY(), l.getBlockZ(), radius, 12);
        p.sendMessage(Util.color("&8&m      &r &b&lSyx Inspector &8(" + l.getBlockX() + "," + l.getBlockY() + "," + l.getBlockZ() + ") &8&m      "));
        if (r.isEmpty()) p.sendMessage(Util.color("&7Sin registros aquí."));
        for (Entry e : r) p.sendMessage(Util.color(e.line()));
    }

    // ---------------------------------------------------------------- listeners
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        String n = e.getBlock().getType().name();
        if (valuable.contains(n)) add(e.getPlayer().getName(), "BREAK", e.getBlock().getLocation(), n);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        String n = e.getBlock().getType().name();
        if (valuable.contains(n)) add(e.getPlayer().getName(), "PLACE", e.getBlock().getLocation(), n);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent e) {
        if (!(e.getPlayer() instanceof Player)) return;
        InventoryHolder h = e.getInventory().getHolder();
        Location l = null;
        if (h instanceof DoubleChest) l = ((DoubleChest) h).getLocation();
        else if (h instanceof BlockState) l = ((BlockState) h).getLocation();
        if (l == null || l.getWorld() == null) return;
        Player p = (Player) e.getPlayer();
        String key = p.getName() + l.getWorld().getName() + l.getBlockX() + "," + l.getBlockY() + "," + l.getBlockZ();
        long now = System.currentTimeMillis();
        Long last = lastOpen.get(key);
        if (last != null && now - last < 3000) return;
        lastOpen.put(key, now);
        if (lastOpen.size() > 5000) lastOpen.clear();
        add(p.getName(), "OPEN", l, l.getBlock().getType().name());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onKill(EntityDeathEvent e) {
        if (e.getEntity() == null) return;
        Player k = e.getEntity().getKiller();
        if (k == null) return;
        Entity v = e.getEntity();
        String d = v.getType().name() + (v instanceof Player ? ":" + ((Player) v).getName() : "");
        add(k.getName(), "KILL", v.getLocation(), d);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInspect(PlayerInteractEvent e) {
        if (e.getAction() != Action.LEFT_CLICK_BLOCK && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Player p = e.getPlayer();
        ItemStack it = e.getItem();
        if (!isInspector(it)) return;
        e.setCancelled(true);
        if (!p.hasPermission("syx.staff")) return;
        long now = System.currentTimeMillis();
        Long last = debounce.get(p.getUniqueId());
        if (last != null && now - last < 200) return;
        debounce.put(p.getUniqueId(), now);
        Block b = e.getClickedBlock();
        Location l = e.getAction() == Action.LEFT_CLICK_BLOCK ? b.getLocation() : b.getRelative(e.getBlockFace()).getLocation();
        show(p, l, 0);
    }
}
