package com.syxcore;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.*;

public class Commands implements CommandExecutor, TabCompleter {
    private static final String P = "&8[&bSyx&8] &7";
    private final SyxCore pl;

    public Commands(SyxCore pl) { this.pl = pl; }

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
                case "syx": return syx(s, a);
                case "rank": return rank(s, a);
                case "grant": return grant(s, a);
                case "ticket": return ticket(s, a);
                case "report": return report(s, a);
                case "replay": return replay(s, a);
                case "alts": return alts(s, a);
                case "gm": return gm(s, a);
                default: return false;
            }
        } catch (Throwable t) {
            m(s, "&cError: " + t);
            t.printStackTrace();
            return true;
        }
    }

    // ================================================================== /syx
    private boolean syx(CommandSender s, String[] a) {
        if (a.length == 0 || a[0].equalsIgnoreCase("help")) {
            s.sendMessage(Util.color("&8&m        &r &b&lSyxCore &8&m        "));
            String[][] h = {
                    {"/syx menu", "GUI de jugadores y rangos"}, {"/rank editor", "Editor de rangos in-game"},
                    {"/grant <jugador>", "Dar rango (GUI)"}, {"/syx web", "Link al panel web"},
                    {"/syx ban|unban|kick", "Sanciones"}, {"/syx inspector", "Ítem inspector de bloques"},
                    {"/syx inspect <jugador|near> [accion] [horas]", "Consultar registros"},
                    {"/syx deaths|rollback <jugador> [id]", "Inventarios de muerte"},
                    {"/mute · /warn · /punishments", "Sanciones y historial"}, {"/swl · /vanish · /sc · /lang", "Whitelist red, vanish, staff chat, idioma"},
                    {"/syx confirm|backup|restore|identity|nick", "Seguridad, backups e identidad"},
                    {"/ticket · /report · /replay · /alts · /gm · /security", "Más utilidades"}, {"/syx reload", "Recargar"}};
            for (String[] x : h) s.sendMessage(Util.color("&b" + x[0] + " &8- &7" + x[1]));
            return true;
        }
        String sub = a[0].toLowerCase();
        switch (sub) {
            case "reload":
                if (!need(s, "syx.admin")) return true;
                pl.reloadAll();
                m(s, "&aRecargado.");
                return true;
            case "menu":
                if (!need(s, "syx.admin")) return true;
                if (!(s instanceof Player)) { m(s, "Solo jugadores."); return true; }
                pl.gui.openPlayers((Player) s, 0);
                return true;
            case "web": {
                if (!need(s, "syx.staff")) return true;
                String name = s.getName();
                String role = s.hasPermission("syx.admin") ? "owner" : "staff";
                String tok = pl.web.tokenFor(name, role);
                Util.sendLink(s, P + "&aPanel (" + role + "): ", "&b&n[Click para abrir]", pl.web.publicUrl() + "/?t=" + tok);
                m(s, "&7No compartas este link: da acceso a tu cuenta del panel.");
                return true;
            }
            case "webtoken":
                if (!need(s, "syx.admin")) return true;
                if (a.length < 3 || !(a[2].equals("staff") || a[2].equals("owner"))) { m(s, "Uso: /syx webtoken <nombre> <staff|owner>"); return true; }
                Util.sendLink(s, P + "&aLink de " + a[1] + ": ", "&b&n[Click para abrir]", pl.web.publicUrl() + "/?t=" + pl.web.tokenFor(a[1], a[2]));
                return true;
            case "webrevoke":
                if (!need(s, "syx.admin")) return true;
                if (a.length < 2) { m(s, "Uso: /syx webrevoke <nombre>"); return true; }
                m(s, pl.web.revoke(a[1]) ? "&aAcceso revocado." : "&cNo existe.");
                return true;
            case "inspector":
                if (!need(s, "syx.staff")) return true;
                if (!(s instanceof Player)) return true;
                ((Player) s).getInventory().addItem(pl.blocks.inspectorItem());
                m(s, "&aInspector entregado.");
                return true;
            case "inspect":
                if (!need(s, "syx.staff")) return true;
                return inspect(s, a);
            case "ban": {
                if (!need(s, "syx.staff")) return true;
                if (a.length < 3) { m(s, "Uso: /syx ban <jugador> <duración|perm> [razón]"); return true; }
                long d = Util.parseDur(a[2]);
                if (d < 0) { m(s, "&cDuración inválida (ej: 7d, 12h, perm)."); return true; }
                pl.bans.ban(pl.uuidOf(a[1]), a[1], join(a, 3), s.getName(), d, true);
                m(s, "&aBaneado &f" + a[1]);
                return true;
            }
            case "unban":
                if (!need(s, "syx.staff")) return true;
                if (a.length < 2) { m(s, "Uso: /syx unban <jugador>"); return true; }
                pl.bans.unban(pl.uuidOf(a[1]), a[1], s.getName(), true);
                m(s, "&aDesbaneado &f" + a[1]);
                return true;
            case "kick": {
                if (!need(s, "syx.staff")) return true;
                if (a.length < 2) { m(s, "Uso: /syx kick <jugador> [razón]"); return true; }
                Player t = Bukkit.getPlayerExact(a[1]);
                if (t == null) { m(s, "&cNo está conectado."); return true; }
                pl.bans.kick(t, join(a, 2), s.getName());
                return true;
            }
            case "deaths": {
                if (!need(s, "syx.staff")) return true;
                if (a.length < 2) { m(s, "Uso: /syx deaths <jugador>"); return true; }
                UUID id = pl.uuidOf(a[1]);
                java.io.File[] fs = new java.io.File(new java.io.File(pl.data, "deaths"), id.toString()).listFiles();
                if (fs == null || fs.length == 0) { m(s, "Sin registros."); return true; }
                Arrays.sort(fs, Collections.reverseOrder());
                for (int i = 0; i < Math.min(8, fs.length); i++) {
                    String did = fs[i].getName().replace(".yml", "");
                    m(s, "&f" + did + " &8- &7" + Util.ago(System.currentTimeMillis() - Long.parseLong(did)) + " atrás");
                }
                m(s, "&7Restaurar: &f/syx rollback " + a[1] + " <id>");
                return true;
            }
            case "rollback": {
                if (!need(s, "syx.staff")) return true;
                if (a.length < 2) { m(s, "Uso: /syx rollback <jugador> [id]"); return true; }
                UUID id = pl.uuidOf(a[1]);
                String did = a.length > 2 ? a[2] : pl.vault.lastId(id);
                if (did == null) { m(s, "&cSin registros."); return true; }
                String r = pl.vault.restore(id, a[1], did, s.getName());
                m(s, r == null ? "&cNo se encontró." : r.equals("online") ? "&aInventario restaurado." : "&aSe aplicará cuando el jugador entre.");
                return true;
            }
            case "stats":
                m(s, "TPS: &f" + String.format("%.1f", pl.tps()) + " &7RAM: &f" + ((Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) >> 20)
                        + "&7/&f" + (Runtime.getRuntime().maxMemory() >> 20) + " MB");
                return true;
            case "confirm":
                if (a.length < 2) { m(s, "Uso: /syx confirm <código>"); return true; }
                m(s, pl.security.confirm(s, a[1]));
                return true;
            case "backup":
                if (!need(s, "syx.admin")) return true;
                m(s, "&aBackup creado: &f" + pl.backup.create());
                return true;
            case "restore":
                if (!need(s, "syx.admin")) return true;
                if (a.length < 2) { m(s, "Backups: &f" + pl.backup.list()); return true; }
                m(s, pl.backup.restore(a[1]) ? "&aRestaurado." : "&cNo existe ese backup.");
                return true;
            case "identity":
                if (!need(s, "syx.admin")) return true;
                if (!(s instanceof Player) || a.length < 2) { m(s, "Uso: /syx identity <jugador> (solo jugadores)"); return true; }
                pl.gui.openIdentity((Player) s, pl.uuidOf(a[1]), a[1]);
                return true;
            case "nick": {
                if (!need(s, "syx.admin")) return true;
                if (a.length < 3) { m(s, "Uso: /syx nick <jugador> <nick|reset>"); return true; }
                UUID id = pl.uuidOf(a[1]);
                String[] cur = pl.ranks.identity(id);
                pl.ranks.setIdentity(id, a[1], a[2].equalsIgnoreCase("reset") ? null : join(a, 2), cur[1], s.getName());
                m(s, "&aNick actualizado.");
                return true;
            }
            default:
                m(s, "&cSubcomando desconocido. &f/syx help");
                return true;
        }
    }

    private boolean inspect(CommandSender s, String[] a) {
        if (a.length < 2) { m(s, "Uso: /syx inspect <jugador|near> [BREAK|PLACE|OPEN|KILL] [horas]"); return true; }
        List<BlockLog.Entry> res;
        if (a[1].equalsIgnoreCase("near")) {
            if (!(s instanceof Player)) return true;
            Player p = (Player) s;
            int r = a.length > 2 ? Math.min(50, Integer.parseInt(a[2])) : 5;
            res = pl.blocks.query(null, null, 0, p.getWorld().getName(), p.getLocation().getBlockX(), p.getLocation().getBlockY(), p.getLocation().getBlockZ(), r, 15);
        } else {
            String act = a.length > 2 ? a[2] : "";
            long h = a.length > 3 ? Long.parseLong(a[3]) : 0;
            res = pl.blocks.query(a[1], act, h * 3600000L, null, 0, 0, 0, 0, 15);
        }
        if (res.isEmpty()) m(s, "Sin resultados.");
        for (BlockLog.Entry e : res) s.sendMessage(Util.color(e.line()));
        return true;
    }

    // ================================================================== /rank
    private boolean rank(CommandSender s, String[] a) {
        if (!need(s, "syx.admin")) return true;
        if (a.length == 0) { m(s, "Uso: /rank editor | list | set <jugador> <rango> [duración] | remove <jugador> | create <rango> | delete <rango> | perm <rango> add|remove <nodo> | prefix <rango> <texto> | weight <rango> <n> | temp <jugador> <nodo> <duración>"); return true; }
        switch (a[0].toLowerCase()) {
            case "editor":
                if (!(s instanceof Player)) { m(s, "Solo jugadores."); return true; }
                pl.gui.openEditor((Player) s);
                return true;
            case "list":
                for (RankManager.Rank r : pl.ranks.sorted())
                    s.sendMessage(Util.color("&8- " + r.prefix + "&f" + r.name + " &8(peso " + r.weight + ", " + r.perms.size() + " perms)"));
                return true;
            case "set": {
                if (a.length < 3) { m(s, "Uso: /rank set <jugador> <rango> [duración]"); return true; }
                long d = a.length > 3 ? Util.parseDur(a[3]) : 0;
                if (d < 0) { m(s, "&cDuración inválida."); return true; }
                String res = pl.security.setRank(s.getName(), !(s instanceof Player), pl.uuidOf(a[1]), a[1], a[2], d);
                if (res == null) m(s, "&aListo.");
                else if (res.equals("NORANK")) m(s, "&cEse rango no existe.");
                else m(s, "&eRango protegido: pendiente de verificación. Mira la &fconsola del servidor &ey usa &f/syx confirm <código>");
                return true;
            }
            case "remove":
                if (a.length < 2) return true;
                pl.ranks.removeRank(pl.uuidOf(a[1]), a[1], s.getName(), true);
                m(s, "&aRango quitado.");
                return true;
            case "create": {
                if (a.length < 2 || !a[1].matches("[A-Za-z0-9_]{1,16}") || pl.ranks.getRank(a[1]) != null) { m(s, "&cNombre inválido o ya existe."); return true; }
                RankManager.Rank r = new RankManager.Rank();
                r.name = a[1]; r.prefix = "&7[" + a[1] + "] "; r.weight = 1;
                pl.ranks.saveRank(r, true);
                m(s, "&aCreado. Edítalo con &f/rank editor");
                return true;
            }
            case "delete":
                if (a.length < 2) return true;
                m(s, pl.ranks.deleteRank(a[1], true) ? "&aEliminado." : "&cNo existe o es el rango por defecto.");
                return true;
            case "perm": {
                if (a.length < 4) return true;
                RankManager.Rank r = pl.ranks.getRank(a[1]);
                if (r == null) { m(s, "&cNo existe."); return true; }
                if (a[2].equalsIgnoreCase("add")) { if (!r.perms.contains(a[3])) r.perms.add(a[3]); }
                else r.perms.remove(a[3]);
                pl.ranks.saveRank(r, true);
                m(s, "&aActualizado.");
                return true;
            }
            case "prefix": {
                if (a.length < 3) return true;
                RankManager.Rank r = pl.ranks.getRank(a[1]);
                if (r == null) { m(s, "&cNo existe."); return true; }
                r.prefix = join(a, 2) + " ";
                pl.ranks.saveRank(r, true);
                m(s, "&aPrefijo: &r" + r.prefix);
                return true;
            }
            case "weight": {
                if (a.length < 3) return true;
                RankManager.Rank r = pl.ranks.getRank(a[1]);
                if (r == null) { m(s, "&cNo existe."); return true; }
                r.weight = Integer.parseInt(a[2]);
                pl.ranks.saveRank(r, true);
                m(s, "&aPeso actualizado.");
                return true;
            }
            case "temp": {
                if (a.length < 4) return true;
                long d = Util.parseDur(a[3]);
                if (d <= 0) { m(s, "&cDuración inválida."); return true; }
                pl.ranks.addTemp(pl.uuidOf(a[1]), a[1], a[2], d, s.getName());
                m(s, "&aPermiso temporal añadido.");
                return true;
            }
            default:
                m(s, "&cSubcomando desconocido.");
                return true;
        }
    }

    private boolean grant(CommandSender s, String[] a) {
        if (!need(s, "syx.admin")) return true;
        if (!(s instanceof Player)) { m(s, "Usa /rank set desde consola."); return true; }
        if (a.length < 1) { m(s, "Uso: /grant <jugador>"); return true; }
        pl.gui.openPick((Player) s, pl.uuidOf(a[0]), a[0]);
        return true;
    }

    // ================================================================== tickets
    private boolean ticket(CommandSender s, String[] a) {
        boolean staff = s.hasPermission("syx.staff");
        if (a.length == 0) { m(s, staff ? "Uso: /ticket list | view <id> | reply <id> <msg> | accept|deny|close <id> | <mensaje>" : "Uso: /ticket <mensaje> | /ticket mine"); return true; }
        String sub = a[0].toLowerCase();
        if (sub.equals("mine")) {
            for (TicketManager.Ticket t : pl.tickets.list(null, s.getName()))
                s.sendMessage(Util.color("&8#" + t.id + " &7[" + t.status + "] &f" + Util.cut(t.message, 50)));
            return true;
        }
        if (staff && sub.equals("list")) {
            List<TicketManager.Ticket> l = pl.tickets.list("OPEN", null);
            if (l.isEmpty()) m(s, "No hay tickets abiertos.");
            for (TicketManager.Ticket t : l)
                s.sendMessage(Util.color("&8#" + t.id + " &b" + t.type + " &f" + t.player + "&7: " + Util.cut(t.message, 50)));
            return true;
        }
        if (staff && a.length >= 2 && Arrays.asList("view", "reply", "accept", "deny", "close").contains(sub)) {
            int id;
            try { id = Integer.parseInt(a[1]); } catch (NumberFormatException e) { m(s, "&cID inválido."); return true; }
            TicketManager.Ticket t = pl.tickets.get(id);
            if (t == null) { m(s, "&cNo existe."); return true; }
            switch (sub) {
                case "view":
                    m(s, "&b" + t.type + " #" + t.id + " &7de &f" + t.player + " &8[" + t.status + "] (" + t.source + ")");
                    s.sendMessage(Util.color("&f" + t.message));
                    for (String r : t.replies) { String[] x = r.split("\\|", 3); if (x.length == 3) s.sendMessage(Util.color("&8» &7" + x[1] + ": &f" + x[2])); }
                    break;
                case "reply":
                    if (a.length < 3) { m(s, "Uso: /ticket reply <id> <mensaje>"); break; }
                    pl.tickets.reply(id, s.getName(), join(a, 2), true);
                    m(s, "&aRespondido.");
                    break;
                case "accept": pl.tickets.resolve(id, "ACCEPTED", s.getName()); m(s, "&aAceptado" + (t.type.equals("APPEAL") ? " y jugador desbaneado." : ".")); break;
                case "deny": pl.tickets.resolve(id, "DENIED", s.getName()); m(s, "&cRechazado."); break;
                default: pl.tickets.resolve(id, "CLOSED", s.getName()); m(s, "&7Cerrado."); break;
            }
            return true;
        }
        if (!(s instanceof Player)) return true;
        int id = pl.tickets.create("TICKET", s.getName(), join(a, 0), "game");
        m(s, "&aTicket #" + id + " creado. Recibirás la respuesta aquí.");
        return true;
    }

    private boolean report(CommandSender s, String[] a) {
        if (!(s instanceof Player)) return true;
        if (a.length < 2) { m(s, "Uso: /report <jugador> <razón>"); return true; }
        Player t = Bukkit.getPlayerExact(a[0]);
        String rid = null;
        if (t != null) rid = pl.replays.save(t, "report:" + s.getName(), join(a, 1));
        int id = pl.tickets.create("REPORT", s.getName(), "Reporta a " + a[0] + ": " + join(a, 1) + (rid != null ? " [replay " + rid + "]" : ""), "game");
        m(s, "&aReporte #" + id + " enviado al staff. Gracias.");
        return true;
    }

    // ================================================================== replay
    private boolean replay(CommandSender s, String[] a) {
        if (!need(s, "syx.staff")) return true;
        if (a.length == 0) { m(s, "Uso: /replay list | save <jugador> | play <id> [velocidad] | pause | speed <x> | seek <seg> | stop"); return true; }
        switch (a[0].toLowerCase()) {
            case "list": {
                java.io.File[] fs = new java.io.File(pl.data, "replays").listFiles();
                if (fs == null || fs.length == 0) { m(s, "Sin replays."); return true; }
                Arrays.sort(fs, Collections.reverseOrder());
                for (int i = 0; i < Math.min(10, fs.length); i++) s.sendMessage(Util.color("&8- &f" + fs[i].getName().replace(".rpl", "")));
                return true;
            }
            case "save": {
                if (a.length < 2) return true;
                Player t = Bukkit.getPlayerExact(a[1]);
                if (t == null) { m(s, "&cNo está conectado."); return true; }
                String id = pl.replays.save(t, s.getName(), a.length > 2 ? join(a, 2) : "manual");
                m(s, id == null ? "&cNo hay datos." : "&aReplay guardado: &f" + id);
                return true;
            }
            case "play": {
                if (!(s instanceof Player) || a.length < 2) { m(s, "Uso: /replay play <id> [velocidad]"); return true; }
                double sp = 0.25;
                if (a.length > 2) { try { sp = Double.parseDouble(a[2]); } catch (NumberFormatException ignored) { } }
                String id = a[1].contains("_") ? a[1].substring(0, a[1].indexOf('_')) : a[1];
                String err = pl.replays.play((Player) s, id, Math.max(0.05, Math.min(4, sp)));
                if (err != null) m(s, "&c" + err);
                return true;
            }
            case "stop":
                if (s instanceof Player) pl.replays.stop((Player) s);
                return true;
            case "pause": {
                if (!(s instanceof Player)) return true;
                ReplayManager.Session ss = pl.replays.session((Player) s);
                if (ss == null) { m(s, "&cNo estás reproduciendo."); return true; }
                ss.paused = !ss.paused;
                m(s, ss.paused ? "&ePausado." : "&aReanudado.");
                return true;
            }
            case "speed": {
                if (!(s instanceof Player) || a.length < 2) return true;
                ReplayManager.Session ss = pl.replays.session((Player) s);
                if (ss == null) { m(s, "&cNo estás reproduciendo."); return true; }
                try { ss.speed = Math.max(0.05, Math.min(4, Double.parseDouble(a[1]))); m(s, "&aVelocidad: &f" + ss.speed + "x"); } catch (NumberFormatException e) { m(s, "&cNúmero inválido."); }
                return true;
            }
            case "seek": {
                if (!(s instanceof Player) || a.length < 2) return true;
                try { pl.replays.seek((Player) s, Double.parseDouble(a[1])); } catch (NumberFormatException e) { m(s, "&cNúmero inválido."); }
                return true;
            }
            default:
                m(s, "&cSubcomando desconocido.");
                return true;
        }
    }

    // ================================================================== alts / gm
    private boolean alts(CommandSender s, String[] a) {
        if (!need(s, "syx.staff")) return true;
        if (a.length < 1) { m(s, "Uso: /alts <jugador>"); return true; }
        List<String> l = pl.altsOf(a[0]);
        if (l.isEmpty()) m(s, "&7Sin alts conocidas para &f" + a[0]);
        else m(s, "&7Alts de &f" + a[0] + "&7: &e" + l);
        return true;
    }

    private boolean gm(CommandSender s, String[] a) {
        if (!need(s, "syx.gm")) return true;
        if (a.length < 1) { m(s, "Uso: /gm <0|1|2|3> [jugador]"); return true; }
        GameMode g;
        String x = a[0].toLowerCase();
        if (x.equals("0") || x.startsWith("s") && !x.startsWith("sp")) g = GameMode.SURVIVAL;
        else if (x.equals("1") || x.startsWith("c")) g = GameMode.CREATIVE;
        else if (x.equals("2") || x.startsWith("a")) g = GameMode.ADVENTURE;
        else if (x.equals("3") || x.startsWith("sp")) g = GameMode.SPECTATOR;
        else { m(s, "&cModo inválido."); return true; }
        Player t = a.length > 1 ? Bukkit.getPlayerExact(a[1]) : (s instanceof Player ? (Player) s : null);
        if (t == null) { m(s, "&cJugador no encontrado."); return true; }
        t.setGameMode(g);
        m(s, "&f" + t.getName() + " &7-> &a" + g.name().toLowerCase());
        return true;
    }

    // ================================================================== tab
    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String alias, String[] a) {
        List<String> out = new ArrayList<String>();
        String cur = a.length == 0 ? "" : a[a.length - 1].toLowerCase();
        List<String> opts = new ArrayList<String>();
        String n = c.getName().toLowerCase();
        if (a.length == 1) {
            if (n.equals("syx")) opts.addAll(Arrays.asList("help", "reload", "menu", "web", "webtoken", "webrevoke", "inspector", "inspect", "ban", "unban", "kick", "deaths", "rollback", "stats", "confirm", "backup", "restore", "identity", "nick"));
            else if (n.equals("rank")) opts.addAll(Arrays.asList("editor", "list", "set", "remove", "create", "delete", "perm", "prefix", "weight", "temp"));
            else if (n.equals("replay")) opts.addAll(Arrays.asList("list", "save", "play", "pause", "speed", "seek", "stop"));
            else if (n.equals("ticket")) opts.addAll(Arrays.asList("list", "view", "reply", "accept", "deny", "close", "mine"));
            else for (Player p : Bukkit.getOnlinePlayers()) opts.add(p.getName());
        } else if (a.length == 2 && (n.equals("syx") || n.equals("rank") || n.equals("replay"))) {
            for (Player p : Bukkit.getOnlinePlayers()) opts.add(p.getName());
        } else if (a.length == 3 && n.equals("rank") && a[0].equalsIgnoreCase("set")) {
            for (RankManager.Rank r : pl.ranks.sorted()) opts.add(r.name);
        }
        for (String o : opts) if (o.toLowerCase().startsWith(cur)) out.add(o);
        return out;
    }
}
