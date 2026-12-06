package com.syxcore;

import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Light heuristic watcher fed by the replay sampler: flags sustained impossible horizontal speed and
 * hovering in mid-air. It never punishes: it alerts staff and saves the replay automatically as evidence.
 * It is NOT a replacement for a real anticheat and can have false positives.
 */
public class CheatWatch {
    static class St {
        Location last;
        long lastT, alertT;
        int speed, hover;
    }

    private final SyxCore pl;
    private final Map<UUID, St> st = new HashMap<UUID, St>();
    private boolean on;
    private double maxSpeed;

    public CheatWatch(SyxCore pl) { this.pl = pl; reload(); }

    public void reload() {
        on = pl.getConfig().getBoolean("cheatwatch.enabled", true);
        maxSpeed = pl.getConfig().getDouble("cheatwatch.max-speed", 14.0);
    }

    public void forget(UUID id) { st.remove(id); }

    public void check(Player p, Location loc, long now) {
        if (!on) return;
        St s = st.get(p.getUniqueId());
        if (s == null) { s = new St(); st.put(p.getUniqueId(), s); }
        Location last = s.last;
        long lt = s.lastT;
        s.last = loc.clone();
        s.lastT = now;
        if (last == null || last.getWorld() != loc.getWorld()) return;

        String gm = p.getGameMode().name();
        boolean exempt = gm.equals("CREATIVE") || gm.equals("SPECTATOR") || p.getAllowFlight() || p.isInsideVehicle()
                || p.hasPermission("syx.cheat.bypass");
        if (!exempt) {
            ItemStack ch = p.getInventory().getChestplate();
            if (ch != null && ch.getType().name().equals("ELYTRA")) exempt = true;
        }
        if (!exempt) {
            for (PotionEffect e : p.getActivePotionEffects()) {
                String n = e.getType().getName();
                if (n.equals("LEVITATION") || n.equals("SLOW_FALLING") || (n.equals("SPEED") && e.getAmplifier() >= 3)) { exempt = true; break; }
            }
        }
        if (exempt) { s.speed = 0; s.hover = 0; return; }

        double dt = (now - lt) / 1000.0;
        if (dt < 0.05) return;
        double dx = loc.getX() - last.getX(), dz = loc.getZ() - last.getZ(), dy = loc.getY() - last.getY();
        double h = Math.sqrt(dx * dx + dz * dz);
        if (h > 30 || Math.abs(dy) > 30) { s.speed = 0; s.hover = 0; return; } // teleport

        double v = h / dt;
        if (v > maxSpeed) s.speed++; else s.speed = Math.max(0, s.speed - 1);
        if (s.speed >= 8) {
            alert(p, s, "speed", String.format("%.1f bloques/s", v));
            s.speed = 0;
        }

        boolean floating = Math.abs(dy) < 0.001 && !p.isOnGround() && nothingBelow(loc);
        if (floating) s.hover++; else s.hover = 0;
        if (s.hover >= 25) {
            alert(p, s, "fly", "flotando en el aire");
            s.hover = 0;
        }
    }

    private boolean nothingBelow(Location loc) {
        Block b = loc.getBlock();
        for (int i = 0; i <= 3; i++) {
            Block r = b.getRelative(0, -i, 0);
            String n = r.getType().name();
            if (r.getType().isSolid() || n.contains("WATER") || n.contains("LAVA") || n.contains("LADDER") || n.contains("VINE")
                    || n.contains("WEB") || n.contains("SCAFFOLD") || n.contains("SNOW") || n.contains("SLIME") || n.contains("HONEY")
                    || n.contains("BUBBLE") || n.contains("KELP") || n.contains("SEAGRASS") || n.contains("CARPET")) return false;
        }
        return true;
    }

    private void alert(Player p, St s, String type, String detail) {
        long now = System.currentTimeMillis();
        if (now - s.alertT < 60000) return;
        s.alertT = now;
        String rid = pl.replays.save(p, "cheatwatch", "auto:" + type);
        pl.tickets.create("ALERT", p.getName(),
                "CheatWatch: sospechoso de " + type + " (" + detail + ")" + (rid != null ? " [replay " + rid + "]" : ""), "cheatwatch");
    }
}
