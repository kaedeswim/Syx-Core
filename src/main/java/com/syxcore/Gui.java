package com.syxcore;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class Gui implements Listener {

    public static class H implements InventoryHolder {
        public final String type;
        public List<String> list = new ArrayList<String>();
        public String a, b;
        public int page;
        public Inventory inv;

        H(String type) { this.type = type; }

        public Inventory getInventory() { return inv; }
    }

    private final SyxCore pl;

    public Gui(SyxCore pl) { this.pl = pl; }

    public static ItemStack item(String mat, String name, String... lore) {
        Material m = Util.mat(mat);
        if (m == null) m = Material.PAPER;
        ItemStack it = new ItemStack(m);
        ItemMeta im = it.getItemMeta();
        im.setDisplayName(Util.color(name));
        List<String> l = new ArrayList<String>();
        for (String s : lore) l.add(Util.color(s));
        im.setLore(l);
        it.setItemMeta(im);
        return it;
    }

    public static ItemStack skull(String owner, String name, String... lore) {
        Material m = Util.mat("PLAYER_HEAD");
        ItemStack it = m != null ? new ItemStack(m) : new ItemStack(Util.mat("SKULL_ITEM"), 1, (short) 3);
        ItemMeta im = it.getItemMeta();
        if (im instanceof SkullMeta) ((SkullMeta) im).setOwner(owner);
        im.setDisplayName(Util.color(name));
        List<String> l = new ArrayList<String>();
        for (String s : lore) l.add(Util.color(s));
        im.setLore(l);
        it.setItemMeta(im);
        return it;
    }

    private Inventory make(H h, int size, String title) {
        Inventory inv = Bukkit.createInventory(h, size, Util.color(Util.cut(title, 32)));
        h.inv = inv;
        return inv;
    }

    // ------------------------------------------------------------ players list (/syx menu)
    public void openPlayers(Player v, int page) {
        H h = new H("players");
        h.page = page;
        List<Player> all = new ArrayList<Player>(Bukkit.getOnlinePlayers());
        int from = page * 45;
        Inventory inv = make(h, 54, "&8Syx » Jugadores");
        for (int i = from; i < Math.min(all.size(), from + 45); i++) {
            Player t = all.get(i);
            RankManager.Rank r = pl.ranks.rankOf(t.getUniqueId());
            h.list.add(t.getName());
            inv.addItem(skull(t.getName(), "&f" + t.getName(), "&7Rango: " + r.prefix + r.name, "&eClick para dar un rango"));
        }
        if (page > 0) inv.setItem(45, item("ARROW", "&7« Anterior"));
        if (from + 45 < all.size()) inv.setItem(53, item("ARROW", "&7Siguiente »"));
        inv.setItem(49, item("BOOK", "&b/rank editor", "&7Abrir editor de rangos"));
        v.openInventory(inv);
    }

    // ------------------------------------------------------------ rank picker (/grant)
    public void openPick(Player v, UUID target, String name) {
        H h = new H("pick");
        h.a = target.toString();
        h.b = name;
        Inventory inv = make(h, 54, "&8Grant » " + name);
        int i = 0;
        for (RankManager.Rank r : pl.ranks.sorted()) {
            if (i >= 45) break;
            h.list.add(r.name);
            inv.addItem(item("BOOK", r.prefix + r.name, "&7Peso: &f" + r.weight, "&aClick izq: &7permanente", "&eClick der: &7temporal"));
            i++;
        }
        RankManager.Rank cur = pl.ranks.rankOf(target);
        inv.setItem(49, item("NAME_TAG", "&7Rango actual: &f" + cur.name));
        inv.setItem(45, item("ARROW", "&7« Volver"));
        inv.setItem(53, item("NAME_TAG", "&dIdentidad", "&7Nick y tag personal de " + name));
        v.openInventory(inv);
    }

    public void openIdentity(Player v, UUID target, String name) {
        H h = new H("identity");
        h.a = target.toString();
        h.b = name;
        Inventory inv = make(h, 27, "&8Identidad » " + name);
        String[] id = pl.ranks.identity(target);
        inv.setItem(11, item("NAME_TAG", "&eCambiar nick", "&7Actual: &f" + (id[0] == null ? "-" : id[0])));
        inv.setItem(13, item("BOOK", "&eCambiar tag/prefijo personal", "&7Actual: &r" + (id[1] == null ? "-" : id[1]), "&7Reemplaza el prefijo del rango"));
        inv.setItem(15, item("BARRIER", "&cRestablecer identidad"));
        inv.setItem(22, item("ARROW", "&7« Volver"));
        v.openInventory(inv);
    }

    private void grant(Player p, UUID id, String name, String rank, long d) {
        String res = pl.security.setRank(p.getName(), false, id, name, rank, d);
        if (res == null) p.sendMessage(Util.color("&aRango &f" + rank + " &adado a &f" + name + (d > 0 ? " &apor " + Util.fmtDur(d) : "")));
        else if (res.equals("NORANK")) p.sendMessage(Util.color("&cEse rango no existe."));
        else p.sendMessage(Util.color("&eRango protegido: pendiente de verificación. Mira la consola del servidor y usa &f/syx confirm <código>"));
    }

    // ------------------------------------------------------------ rank editor (/rank editor)
    public void openEditor(Player v) {
        H h = new H("editor");
        Inventory inv = make(h, 54, "&8Syx » Editor de rangos");
        int i = 0;
        for (RankManager.Rank r : pl.ranks.sorted()) {
            if (i >= 45) break;
            h.list.add(r.name);
            inv.addItem(item("BOOK", r.prefix + r.name, "&7Peso: &f" + r.weight, "&7Permisos: &f" + r.perms.size(),
                    r.def ? "&aRango por defecto" : "&8", "&eClick para editar"));
            i++;
        }
        inv.setItem(53, item("EMERALD", "&aCrear rango"));
        v.openInventory(inv);
    }

    public void openDetail(Player v, String rankName) {
        RankManager.Rank r = pl.ranks.getRank(rankName);
        if (r == null) { openEditor(v); return; }
        H h = new H("detail");
        h.a = r.name;
        Inventory inv = make(h, 27, "&8Rango » " + r.name);
        List<String> lore = new ArrayList<String>();
        lore.add("&7Prefijo: &r" + r.prefix);
        lore.add("&7Sufijo: &r" + r.suffix);
        lore.add("&7Peso: &f" + r.weight + (r.def ? " &8(default)" : ""));
        lore.add("&7Hereda: &f" + (r.inherits.isEmpty() ? "-" : r.inherits.toString()));
        lore.add("&7Permisos:");
        for (int i = 0; i < Math.min(8, r.perms.size()); i++) lore.add("&8 - &f" + r.perms.get(i));
        if (r.perms.size() > 8) lore.add("&8 ... +" + (r.perms.size() - 8));
        inv.setItem(4, item("BOOK", r.prefix + r.name, lore.toArray(new String[0])));
        inv.setItem(10, item("ARROW", "&cPeso -1", "&7Shift: -10"));
        inv.setItem(11, item("ARROW", "&aPeso +1", "&7Shift: +10"));
        inv.setItem(12, item("NAME_TAG", "&eEditar prefijo", "&7Acepta &c& &7y MiniMessage:", "&7<gradient:#ff0000:#0000ff>Texto</gradient>"));
        inv.setItem(13, item("NAME_TAG", "&eEditar sufijo"));
        inv.setItem(14, item("REDSTONE", "&aAñadir permiso", "&7Usa &f-nodo &7para negar"));
        inv.setItem(15, item("FEATHER", "&cQuitar permiso"));
        inv.setItem(16, item("COMPASS", "&bHerencia", "&7Añade/quita un rango padre"));
        inv.setItem(18, item("ARROW", "&7« Volver"));
        inv.setItem(22, item("DIAMOND", "&bMarcar como rango por defecto"));
        inv.setItem(26, item("BARRIER", "&4Eliminar rango", "&7Shift + click para confirmar"));
        v.openInventory(inv);
    }

    // ------------------------------------------------------------ events
    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof H) e.setCancelled(true);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        final Inventory top = e.getView().getTopInventory();
        if (!(top.getHolder() instanceof H)) return;
        e.setCancelled(true);
        int s = e.getRawSlot();
        if (s < 0 || s >= top.getSize() || !(e.getWhoClicked() instanceof Player)) return;
        final Player p = (Player) e.getWhoClicked();
        if (!p.hasPermission("syx.admin")) { p.closeInventory(); return; }
        final H h = (H) top.getHolder();
        ClickType ct = e.getClick();

        if (h.type.equals("players")) {
            if (s == 45 && h.page > 0) openPlayers(p, h.page - 1);
            else if (s == 53 && top.getItem(53) != null) openPlayers(p, h.page + 1);
            else if (s == 49) openEditor(p);
            else if (s < 45 && s < h.list.size()) {
                Player t = Bukkit.getPlayerExact(h.list.get(s));
                if (t != null) openPick(p, t.getUniqueId(), t.getName());
            }
        } else if (h.type.equals("pick")) {
            if (s == 45) { openPlayers(p, 0); return; }
            if (s == 53) { openIdentity(p, UUID.fromString(h.a), h.b); return; }
            if (s >= h.list.size() || s >= 45) return;
            final String rank = h.list.get(s);
            final UUID id = UUID.fromString(h.a);
            final String name = h.b;
            if (ct.isRightClick()) {
                p.closeInventory();
                pl.prompt(p, "&eEscribe la duración (ej: &f7d&e, &f12h&e, &f30m&e) o &ccancel", new java.util.function.Consumer<String>() {
                    public void accept(String t) {
                        long d = Util.parseDur(t);
                        if (d <= 0) { p.sendMessage(Util.color("&cDuración inválida / cancelado.")); return; }
                        grant(p, id, name, rank, d);
                    }
                });
            } else {
                grant(p, id, name, rank, 0);
                p.closeInventory();
            }
        } else if (h.type.equals("editor")) {
            if (s == 53) {
                p.closeInventory();
                pl.prompt(p, "&eNombre del nuevo rango (letras/números):", new java.util.function.Consumer<String>() {
                    public void accept(String t) {
                        if (!t.matches("[A-Za-z0-9_]{1,16}") || pl.ranks.getRank(t) != null) {
                            p.sendMessage(Util.color("&cNombre inválido o ya existe."));
                            return;
                        }
                        RankManager.Rank r = new RankManager.Rank();
                        r.name = t; r.prefix = "&7[" + t + "] "; r.weight = 1;
                        pl.ranks.saveRank(r, true);
                        openDetail(p, t);
                    }
                });
            } else if (s < h.list.size()) openDetail(p, h.list.get(s));
        } else if (h.type.equals("detail")) {
            detailClick(p, h, s, ct);
        } else if (h.type.equals("identity")) {
            final UUID tid = UUID.fromString(h.a);
            final String tname = h.b;
            final String[] cur = pl.ranks.identity(tid);
            if (s == 22) { openPick(p, tid, tname); }
            else if (s == 11) {
                p.closeInventory();
                pl.prompt(p, "&eEscribe el nuevo nick de &f" + tname + " &7(o &ccancel&7)", new java.util.function.Consumer<String>() {
                    public void accept(String t) { pl.ranks.setIdentity(tid, tname, t, cur[1], p.getName()); openIdentity(p, tid, tname); }
                });
            } else if (s == 13) {
                p.closeInventory();
                pl.prompt(p, "&eEscribe el tag/prefijo personal (acepta & y MiniMessage) &7(o &ccancel&7)", new java.util.function.Consumer<String>() {
                    public void accept(String t) { pl.ranks.setIdentity(tid, tname, cur[0], t, p.getName()); openIdentity(p, tid, tname); }
                });
            } else if (s == 15) {
                pl.ranks.setIdentity(tid, tname, null, null, p.getName());
                openIdentity(p, tid, tname);
            }
        }
    }

    private void detailClick(final Player p, H h, int s, ClickType ct) {
        final RankManager.Rank r = pl.ranks.getRank(h.a);
        if (r == null) { openEditor(p); return; }
        int step = ct.isShiftClick() ? 10 : 1;
        switch (s) {
            case 10: r.weight -= step; pl.ranks.saveRank(r, true); openDetail(p, r.name); break;
            case 11: r.weight += step; pl.ranks.saveRank(r, true); openDetail(p, r.name); break;
            case 12: ask(p, r, "Escribe el nuevo prefijo (usa &, <#hex> o <gradient:#a:#b>..</gradient>)", 0); break;
            case 13: ask(p, r, "Escribe el nuevo sufijo", 1); break;
            case 14: ask(p, r, "Escribe el permiso a añadir (-nodo para negar)", 2); break;
            case 15: ask(p, r, "Escribe el permiso a quitar", 3); break;
            case 16: ask(p, r, "Escribe el rango padre a añadir/quitar", 4); break;
            case 18: openEditor(p); break;
            case 22: r.def = true; pl.ranks.saveRank(r, true); openDetail(p, r.name); break;
            case 26:
                if (ct.isShiftClick()) {
                    if (pl.ranks.deleteRank(r.name, true)) p.sendMessage(Util.color("&aRango eliminado."));
                    else p.sendMessage(Util.color("&cNo se puede eliminar el rango por defecto."));
                    openEditor(p);
                }
                break;
            default: break;
        }
    }

    private void ask(final Player p, final RankManager.Rank r, String msg, final int mode) {
        p.closeInventory();
        pl.prompt(p, "&e" + msg + " &7(o &ccancel&7)", new java.util.function.Consumer<String>() {
            public void accept(String t) {
                switch (mode) {
                    case 0: r.prefix = t; break;
                    case 1: r.suffix = t; break;
                    case 2: if (!r.perms.contains(t)) r.perms.add(t); break;
                    case 3: r.perms.remove(t); break;
                    default:
                        RankManager.Rank o = pl.ranks.getRank(t);
                        if (o == null || o == r) { p.sendMessage(Util.color("&cRango inválido.")); break; }
                        if (r.inherits.remove(o.name)) break;
                        r.inherits.add(o.name);
                        break;
                }
                pl.ranks.saveRank(r, true);
                openDetail(p, r.name);
            }
        });
    }
}
