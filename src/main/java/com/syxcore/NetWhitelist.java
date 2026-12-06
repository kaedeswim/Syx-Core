package com.syxcore;

import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** Whitelist shared by the whole network (synced through the peers). Staff ranks and ops always bypass it. */
public class NetWhitelist implements Listener {
    private final SyxCore pl;
    private final File file;
    private final Set<String> names = new TreeSet<String>();
    private boolean enabled;

    public NetWhitelist(SyxCore pl) {
        this.pl = pl;
        this.file = new File(pl.data, "whitelist.yml");
    }

    public synchronized void load() {
        names.clear();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        enabled = y.getBoolean("enabled", false);
        for (String s : y.getStringList("names")) names.add(s.toLowerCase());
    }

    public synchronized void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("enabled", enabled);
        y.set("names", new ArrayList<String>(names));
        try { y.save(file); } catch (IOException e) { pl.getLogger().warning("whitelist.yml: " + e.getMessage()); }
    }

    public synchronized boolean isEnabled() { return enabled; }

    public synchronized List<String> list() { return new ArrayList<String>(names); }

    public synchronized void setEnabled(boolean on, boolean propagate) {
        enabled = on;
        save();
        if (propagate) pl.net.syncWl(on ? "on" : "off", "");
    }

    public synchronized void add(String name, boolean propagate) {
        names.add(name.toLowerCase());
        save();
        if (propagate) pl.net.syncWl("add", name);
    }

    public synchronized boolean remove(String name, boolean propagate) {
        boolean r = names.remove(name.toLowerCase());
        save();
        if (propagate) pl.net.syncWl("remove", name);
        return r;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPre(AsyncPlayerPreLoginEvent e) {
        boolean on;
        boolean listed;
        synchronized (this) {
            on = enabled;
            listed = names.contains(e.getName().toLowerCase());
        }
        if (!on || listed) return;
        if (pl.ranks.hasRankPerm(e.getUniqueId(), "syx.staff")) return;
        try { if (Bukkit.getOfflinePlayer(e.getUniqueId()).isOp()) return; } catch (Throwable ignored) { }
        e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_WHITELIST, pl.lang.t(e.getUniqueId(), "wl"));
    }
}
