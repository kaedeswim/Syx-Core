package com.syxcore;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.lang.reflect.Method;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** /vanish: hides staff from normal players (works with the old and new hidePlayer API). */
public class StaffMode implements Listener {
    private final SyxCore pl;
    private final Set<UUID> vanished = ConcurrentHashMap.newKeySet();

    public StaffMode(SyxCore pl) { this.pl = pl; }

    public boolean isVanished(UUID id) { return vanished.contains(id); }

    private void setHidden(Player viewer, Player target, boolean hide) {
        String n = hide ? "hidePlayer" : "showPlayer";
        try {
            Method m = Player.class.getMethod(n, org.bukkit.plugin.Plugin.class, Player.class);
            m.invoke(viewer, pl, target);
        } catch (NoSuchMethodException e) {
            try {
                Method m = Player.class.getMethod(n, Player.class);
                m.invoke(viewer, target);
            } catch (Throwable ignored) { }
        } catch (Throwable ignored) { }
    }

    public boolean toggle(Player p) {
        boolean on = !vanished.contains(p.getUniqueId());
        if (on) {
            vanished.add(p.getUniqueId());
            for (Player o : Bukkit.getOnlinePlayers()) {
                if (o.equals(p) || o.hasPermission("syx.staff")) continue;
                setHidden(o, p, true);
            }
            p.setAllowFlight(true);
        } else {
            vanished.remove(p.getUniqueId());
            for (Player o : Bukkit.getOnlinePlayers()) if (!o.equals(p)) setHidden(o, p, false);
            String gm = p.getGameMode().name();
            if (!gm.equals("CREATIVE") && !gm.equals("SPECTATOR")) { p.setFlying(false); p.setAllowFlight(false); }
        }
        pl.notifyStaff("&8(Silent) &7" + p.getName() + " vanish " + (on ? "&aON" : "&cOFF"));
        return on;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onJoin(PlayerJoinEvent e) {
        Player j = e.getPlayer();
        if (j.hasPermission("syx.staff")) return;
        for (UUID id : vanished) {
            Player v = Bukkit.getPlayer(id);
            if (v != null) setHidden(j, v, true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) { vanished.remove(e.getPlayer().getUniqueId()); }
}
