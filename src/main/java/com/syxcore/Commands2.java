package com.syxcore;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.*;

/** Moderation commands: /mute /unmute /warn /punishments /swl /vanish /sc /security /lang */
public class Commands2 implements CommandExecutor, TabCompleter {
    private static final String P = "&8[&bSyx&8] &7";
    private final SyxCore pl;

    public Commands2(SyxCore pl) { this.pl = pl; }

    private void m(CommandSender s, String t) { s.sendMessage(Util.color(P + t)); }

    private boolean need(CommandSender s, String perm) {
        if (s.hasPermission(perm)) return true;
        m(s, "&cNo tienes permiso.");
        return false;
    }

    private static String join(String[] a, int from) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < a.length; i++) { if (i > from) sb.append(' '); sb.append(a[i]); }
        return sb.toString();
    }

    @Override
    public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        try {
            switch (c.getName().toLowerCase()) {
                case "mute": return mute(s, a);
                case "unmute": return unmute(s, a);
                case "warn": return warn(s, a);
                case "punishments": return punishments(s, a);
                case "swl": return swl(s, a);
                case "vanish": return vanish(s);
                case "sc": return sc(s, a);
                case "security": return security(s, a);
                case "lang": return lang(s, a);
                default: return false;
            }
        } catch (Throwable t) {
            m(s, "&cError: " + t);
            t.printStackTrace();
            return true;
        }
    }

    private boolean mute(CommandSender s, String[] a) {
        if (!need(s, "syx.staff")) return true;
        if (a.length < 1) { m(s, "Uso: /mute <jugador> [duración|perm] [razón]"); return true; }
        long d = a.length > 1 ? Util.parseDur(a[1]) : 0;
        int from = 2;
        if (d < 0) { d = 0; from = 1; }
        pl.sanctions.mute(pl.uuidOf(a[0]), a[0], join(a, from), s.getName(), d, true);
        m(s, "&aSilenciado &f" + a[0] + " &7(" + Util.fmtDur(d) + ")");
        return true;
    }

    private boolean unmute(CommandSender s, String[] a) {
        if (!need(s, "syx.staff")) return true;
        if (a.length < 1) { m(s, "Uso: /unmute <jugador>"); return true; }
        pl.sanctions.unmute(pl.uuidOf(a[0]), a[0], s.getName(), true);
        m(s, "&aYa puede hablar: &f" + a[0]);
        return true;
    }

    private boolean warn(CommandSender s, String[] a) {
        if (!need(s, "syx.staff")) return true;
        if (a.length < 2) { m(s, "Uso: /warn <jugador> [puntos] <razón>"); return true; }
        int pts = 1, from = 1;
        try { pts = Integer.parseInt(a[1]); from = 2; } catch (NumberFormatException ignored) { }
        int total = pl.sanctions.warn(pl.uuidOf(a[0]), a[0], join(a, from), s.getName(), pts);
        m(s, "&aWarn aplicado a &f" + a[0] + " &7(puntos activos: &f" + total + "&7)");
        return true;
    }

    private boolean punishments(CommandSender s, String[] a) {
        if (!need(s, "syx.staff")) return true;
        if (a.length < 1) { m(s, "Uso: /punishments <jugador>"); return true; }
        UUID id = pl.uuidOf(a[0]);
        m(s, "&f" + a[0] + " &7- puntos de warn activos: &f" + pl.sanctions.activePoints(id)
                + (pl.sanctions.getMute(id) != null ? " &c(silenciado)" : "") + (pl.bans.get(id) != null ? " &c(baneado)" : ""));
        List<String[]> h = pl.sanctions.history(a[0], 10);
        if (h.isEmpty()) m(s, "Sin historial.");
        for (String[] x : h) {
            long t = 0;
            try { t = Long.parseLong(x[0]); } catch (Exception ignored) { }
            s.sendMessage(Util.color("&8" + Util.date(t) + " &e" + x[1] + " &7por &f" + x[2] + "&7: " + Util.cut(x[3], 60)));
        }
        return true;
    }

    private boolean swl(CommandSender s, String[] a) {
        if (!need(s, "syx.admin")) return true;
        if (a.length < 1) { m(s, "Uso: /swl on|off|add <jugador>|remove <jugador>|list|status"); return true; }
        switch (a[0].toLowerCase()) {
            case "on": pl.wl.setEnabled(true, true); m(s, "&aWhitelist de red &aACTIVADA&7."); break;
            case "off": pl.wl.setEnabled(false, true); m(s, "&cWhitelist de red desactivada."); break;
            case "add":
                if (a.length < 2) return true;
                pl.wl.add(a[1], true);
                m(s, "&a" + a[1] + " añadido a la whitelist de la network.");
                break;
            case "remove":
                if (a.length < 2) return true;
                m(s, pl.wl.remove(a[1], true) ? "&aEliminado." : "&cNo estaba en la lista.");
                break;
            case "list": m(s, "&7Whitelist (" + pl.wl.list().size() + "): &f" + pl.wl.list()); break;
            default: m(s, "&7Estado: " + (pl.wl.isEnabled() ? "&aACTIVADA" : "&cdesactivada") + " &7- " + pl.wl.list().size() + " jugadores");
        }
        pl.audit.add(s.getName(), "whitelist", join(a, 0));
        return true;
    }

    private boolean vanish(CommandSender s) {
        if (!need(s, "syx.staff")) return true;
        if (!(s instanceof Player)) return true;
        boolean on = pl.staffMode.toggle((Player) s);
        m(s, "Vanish: " + (on ? "&aACTIVADO" : "&cdesactivado"));
        return true;
    }

    private boolean sc(CommandSender s, String[] a) {
        if (!need(s, "syx.staff")) return true;
        if (a.length < 1) { m(s, "Uso: /sc <mensaje>"); return true; }
        pl.chatGuard.staffChat(s.getName(), join(a, 0));
        return true;
    }

    private boolean security(CommandSender s, String[] a) {
        if (!need(s, "syx.admin")) return true;
        String sub = a.length == 0 ? "status" : a[0].toLowerCase();
        switch (sub) {
            case "pending":
                List<String> l = pl.security.pendingList();
                m(s, l.isEmpty() ? "No hay verificaciones pendientes." : "&7Pendientes: &f" + l);
                break;
            case "blacklist":
                if (a.length < 2) { m(s, "Uso: /security blacklist <jugador>"); break; }
                pl.bans.ban(pl.uuidOf(a[1]), a[1], "Blacklist de seguridad", s.getName(), 0, true);
                pl.audit.add(s.getName(), "blacklist", a[1]);
                m(s, "&aBlacklist aplicada a &f" + a[1]);
                break;
            case "attempts":
                if (a.length < 2) { m(s, "Uso: /security attempts <jugador>"); break; }
                m(s, "&7Intentos no autorizados de &f" + a[1] + "&7: &f" + pl.security.attemptsOf(pl.uuidOf(a[1])));
                break;
            default:
                m(s, "&7Rangos protegidos desde peso &f" + pl.getConfig().getInt("security.protected-weight", 90)
                        + "&7 | Verificación: " + (pl.getConfig().getBoolean("security.verify-protected", true) ? "&aON" : "&cOFF")
                        + "&7 | Auto-blacklist: &f" + pl.getConfig().getInt("security.auto-blacklist-attempts", 3) + " intentos");
                m(s, "&7Usa &f/security pending|blacklist <j>|attempts <j>");
        }
        return true;
    }

    private boolean lang(CommandSender s, String[] a) {
        if (!(s instanceof Player)) return true;
        Player p = (Player) s;
        if (a.length < 1 || !(a[0].equalsIgnoreCase("es") || a[0].equalsIgnoreCase("en"))) {
            p.sendMessage(pl.lang.t(p, "lang_usage"));
            return true;
        }
        pl.lang.set(p.getUniqueId(), a[0].toLowerCase());
        p.sendMessage(pl.lang.t(p, "lang_set"));
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String alias, String[] a) {
        List<String> out = new ArrayList<String>();
        String cur = a.length == 0 ? "" : a[a.length - 1].toLowerCase();
        List<String> opts = new ArrayList<String>();
        String n = c.getName().toLowerCase();
        if (a.length == 1) {
            if (n.equals("swl")) opts.addAll(Arrays.asList("on", "off", "add", "remove", "list", "status"));
            else if (n.equals("security")) opts.addAll(Arrays.asList("status", "pending", "blacklist", "attempts"));
            else if (n.equals("lang")) opts.addAll(Arrays.asList("es", "en"));
            else if (!n.equals("vanish") && !n.equals("sc")) for (Player p : Bukkit.getOnlinePlayers()) opts.add(p.getName());
        } else if (a.length == 2 && (n.equals("swl") || n.equals("security"))) {
            for (Player p : Bukkit.getOnlinePlayers()) opts.add(p.getName());
        }
        for (String o : opts) if (o.toLowerCase().startsWith(cur)) out.add(o);
        return out;
    }
}
