package com.syxcore;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;

import java.security.SecureRandom;
import java.util.*;

/**
 * Protects high ranks: granting a protected rank (weight >= security.protected-weight) from the game,
 * the panel or Discord needs a second factor: a code printed ONLY in the server console, confirmed with /syx confirm.
 * Also detects non-admins trying rank/grant commands and can auto-blacklist them.
 */
public class Security implements Listener {

    static class Pending {
        String by, desc;
        long exp;
        Runnable action;
    }

    private final SyxCore pl;
    private final Map<String, Pending> pending = new LinkedHashMap<String, Pending>();
    private final Map<UUID, Integer> attempts = new HashMap<UUID, Integer>();
    private final SecureRandom rnd = new SecureRandom();

    public Security(SyxCore pl) { this.pl = pl; }

    public boolean isProtected(RankManager.Rank r) {
        return r.weight >= pl.getConfig().getInt("security.protected-weight", 90);
    }

    private String newCode() {
        String c = "";
        String chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        for (int i = 0; i < 6; i++) c += chars.charAt(rnd.nextInt(chars.length()));
        return c;
    }

    /** null = applied now, "NORANK" = rank does not exist, otherwise a pending verification code. */
    public synchronized String setRank(final String by, boolean trusted, final UUID id, final String name, String rank, final long durMs) {
        final RankManager.Rank r = pl.ranks.getRank(rank);
        if (r == null) return "NORANK";
        if (trusted || !isProtected(r) || !pl.getConfig().getBoolean("security.verify-protected", true)) {
            pl.ranks.setRank(id, name, r.name, durMs, by, true);
            return null;
        }
        String code = newCode();
        Pending p = new Pending();
        p.by = by;
        p.desc = "grant " + r.name + " to " + name;
        p.exp = System.currentTimeMillis() + 120000L;
        p.action = new Runnable() {
            public void run() { pl.ranks.setRank(id, name, r.name, durMs, by, true); }
        };
        pending.put(code, p);
        pl.getLogger().warning("[SECURITY] Verificación requerida: " + by + " quiere dar '" + r.name + "' a " + name
                + ". Para aprobar escribe: syx confirm " + code + "  (expira en 2 min)");
        pl.notifyStaff("&c[S] [" + pl.serverName() + "] &f" + by + " &7tried to grant &c" + r.name + " &7to &f" + name + " &7without verification");
        pl.net.discord("🛡️ [" + pl.serverName() + "] **" + by + "** intentó dar **" + r.name + "** a **" + name + "** sin verificación (pendiente).");
        pl.audit.add(by, "grant-pending", r.name + " -> " + name);
        return code;
    }

    public synchronized String confirm(CommandSender s, String code) {
        if (!s.hasPermission("syx.admin")) return "&cNo tienes permiso.";
        Iterator<Map.Entry<String, Pending>> it = pending.entrySet().iterator();
        long now = System.currentTimeMillis();
        while (it.hasNext()) if (it.next().getValue().exp < now) it.remove();
        Pending p = pending.remove(code.toUpperCase());
        if (p == null) return "&cCódigo inválido o expirado.";
        p.action.run();
        pl.audit.add(s.getName(), "grant-confirmed", p.desc + " (pedido por " + p.by + ")");
        return "&aVerificado: &f" + p.desc;
    }

    public synchronized List<String> pendingList() {
        List<String> l = new ArrayList<String>();
        long now = System.currentTimeMillis();
        for (Pending p : pending.values()) if (p.exp > now) l.add(p.by + ": " + p.desc + " (" + ((p.exp - now) / 1000) + "s)");
        return l;
    }

    public synchronized int attemptsOf(UUID id) {
        Integer n = attempts.get(id);
        return n == null ? 0 : n;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onCmd(PlayerCommandPreprocessEvent e) {
        String m = e.getMessage().substring(1).trim().toLowerCase();
        if (m.isEmpty()) return;
        String root = m.split("\\s+")[0];
        if (root.contains(":")) root = root.substring(root.indexOf(':') + 1);
        boolean sensitive = root.equals("rank") || root.equals("grant")
                || ((root.equals("syx") || root.equals("syxcore")) && m.matches("\\S+\\s+(rank|confirm|webtoken|webrevoke|reload|backup|restore|identity|nick)\\b.*"));
        if (!sensitive) return;
        Player p = e.getPlayer();
        if (p.hasPermission("syx.admin")) return;
        e.setCancelled(true);
        int n;
        synchronized (this) {
            n = attemptsOf(p.getUniqueId()) + 1;
            attempts.put(p.getUniqueId(), n);
        }
        pl.audit.add(p.getName(), "unauthorized", "/" + m);
        pl.notifyStaff("&c[S] [" + pl.serverName() + "] &f" + p.getName() + " &7tried to use &c/" + Util.cut(m, 40) + " &7without permission (" + n + ")");
        pl.net.discord("⚠️ [" + pl.serverName() + "] **" + p.getName() + "** intentó usar `/" + Util.cut(m, 60) + "` sin permiso (" + n + ").");
        p.sendMessage(Util.color("&cNo tienes permiso."));
        int limit = pl.getConfig().getInt("security.auto-blacklist-attempts", 3);
        if (limit > 0 && n >= limit) {
            pl.bans.ban(p.getUniqueId(), p.getName(), "Auto-blacklist: intentos de escalada de privilegios", "SyxCore", 0, true);
            pl.audit.add("SyxCore", "auto-blacklist", p.getName());
        }
    }
}
