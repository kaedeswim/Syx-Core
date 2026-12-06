package com.syxcore;

import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.util.*;

/** Saves the inventory of every death so staff can restore it from the web or in-game. */
public class DeathVault implements Listener {

    private final SyxCore pl;
    private final File base, pending;

    public DeathVault(SyxCore pl) {
        this.pl = pl;
        this.base = new File(pl.data, "deaths");
        this.pending = new File(pl.data, "pending");
        base.mkdirs();
        pending.mkdirs();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent e) {
        Player p = e.getEntity();
        try {
            File dir = new File(base, p.getUniqueId().toString());
            dir.mkdirs();
            long now = System.currentTimeMillis();
            YamlConfiguration y = new YamlConfiguration();
            y.set("time", now);
            String msg = e.getDeathMessage();
            y.set("cause", msg == null ? "" : Util.strip(msg));
            y.set("world", p.getWorld().getName());
            y.set("x", p.getLocation().getBlockX());
            y.set("y", p.getLocation().getBlockY());
            y.set("z", p.getLocation().getBlockZ());
            y.set("level", p.getLevel());
            y.set("exp", (double) p.getExp());
            y.set("contents", Arrays.asList(p.getInventory().getContents()));
            y.set("armor", Arrays.asList(p.getInventory().getArmorContents()));
            y.save(new File(dir, now + ".yml"));
            File[] all = dir.listFiles();
            int keep = pl.getConfig().getInt("rollback.keep-per-player", 10);
            if (all != null && all.length > keep) {
                Arrays.sort(all);
                for (int i = 0; i < all.length - keep; i++) all[i].delete();
            }
        } catch (Throwable t) {
            pl.getLogger().warning("DeathVault: " + t.getMessage());
        }
    }

    private File[] files(UUID id) {
        File[] f = new File(base, id.toString()).listFiles();
        if (f == null) return new File[0];
        Arrays.sort(f, Collections.reverseOrder());
        return f;
    }

    private ItemStack[] readItems(YamlConfiguration y, String key) {
        List<?> l = y.getList(key);
        if (l == null) return new ItemStack[0];
        ItemStack[] out = new ItemStack[l.size()];
        for (int i = 0; i < out.length; i++) out[i] = (l.get(i) instanceof ItemStack) ? (ItemStack) l.get(i) : null;
        return out;
    }

    public String listJson(UUID id) {
        List<String> out = new ArrayList<String>();
        for (File f : files(id)) {
            YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
            List<String> items = new ArrayList<String>();
            int count = 0;
            for (ItemStack it : readItems(y, "contents")) {
                if (it == null) continue;
                count++;
                if (items.size() < 40) items.add(it.getType().name() + " x" + it.getAmount());
            }
            for (ItemStack it : readItems(y, "armor")) {
                if (it == null) continue;
                count++;
                items.add(it.getType().name());
            }
            out.add(Json.o().s("id", f.getName().replace(".yml", "")).n("time", y.getLong("time"))
                    .s("cause", y.getString("cause", "")).s("world", y.getString("world", "?"))
                    .n("x", y.getInt("x")).n("y", y.getInt("y")).n("z", y.getInt("z"))
                    .n("level", y.getInt("level")).n("count", count).r("items", Json.strArr(items)).toString());
        }
        return Json.arr(out);
    }

    public String lastId(UUID id) {
        File[] f = files(id);
        return f.length == 0 ? null : f[0].getName().replace(".yml", "");
    }

    /** Main thread. Returns "online", "pending" or null if not found. */
    public String restore(UUID id, String name, String deathId, String by) {
        File f = new File(new File(base, id.toString()), deathId.replaceAll("[^0-9]", "") + ".yml");
        if (!f.exists()) return null;
        Player p = Bukkit.getPlayer(id);
        String res;
        if (p != null) {
            apply(p, f);
            p.sendMessage(Util.color("&8[&bSyx&8] &aTu inventario ha sido restaurado por &f" + by));
            res = "online";
        } else {
            try {
                java.nio.file.Files.copy(f.toPath(), new File(pending, id + ".yml").toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) { return null; }
            res = "pending";
        }
        pl.notifyStaff("&8(Silent) &7" + by + " rollback &f" + name + " &7(" + deathId + ")");
        pl.web.push(Json.o().s("type", "action").s("text", by + " restauró el inventario de " + name).toString());
        return res;
    }

    private void apply(Player p, File f) {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        ItemStack[] c = readItems(y, "contents");
        ItemStack[] a = readItems(y, "armor");
        try {
            p.getInventory().clear();
            p.getInventory().setContents(c);
        } catch (Throwable t) {
            for (ItemStack it : c) {
                if (it == null) continue;
                Map<Integer, ItemStack> left = p.getInventory().addItem(it);
                for (ItemStack l : left.values()) p.getWorld().dropItemNaturally(p.getLocation(), l);
            }
        }
        try { if (a.length == 4) p.getInventory().setArmorContents(a); } catch (Throwable ignored) { }
        p.setLevel(y.getInt("level"));
        p.setExp((float) y.getDouble("exp"));
        p.updateInventory();
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        final Player p = e.getPlayer();
        final File f = new File(pending, p.getUniqueId() + ".yml");
        if (!f.exists()) return;
        Bukkit.getScheduler().runTaskLater(pl, new Runnable() {
            public void run() {
                if (!p.isOnline()) return;
                apply(p, f);
                f.delete();
                p.sendMessage(Util.color("&8[&bSyx&8] &aTu inventario fue restaurado por el staff."));
            }
        }, 30L);
    }

    /** {timeMs, cause} newest first (for the player timeline). */
    public List<String[]> deathsBrief(UUID id) {
        List<String[]> out = new ArrayList<String[]>();
        for (File f : files(id)) {
            YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
            out.add(new String[]{String.valueOf(y.getLong("time")), y.getString("cause", "")});
        }
        return out;
    }
}
