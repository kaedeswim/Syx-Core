package com.syxcore.hook;

import com.syxcore.RankManager;
import com.syxcore.SyxCore;
import com.syxcore.Util;
import net.milkbowl.vault.chat.Chat;
import net.milkbowl.vault.permission.Permission;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.ServicePriority;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Makes SyxCore the Vault permission + chat provider so other plugins can read ranks, prefixes and suffixes. */
public class VaultHook {

    public static void register(SyxCore pl) {
        VPerm perm = new VPerm(pl);
        Bukkit.getServicesManager().register(Permission.class, perm, pl, ServicePriority.Highest);
        Bukkit.getServicesManager().register(Chat.class, new VChat(pl, perm), pl, ServicePriority.Highest);
    }

    static RankManager.Rank rankOfName(SyxCore pl, String player) {
        Player p = Bukkit.getPlayerExact(player);
        UUID id = p != null ? p.getUniqueId() : pl.ranks.findByName(player);
        return id == null ? pl.ranks.defaultRank() : pl.ranks.rankOf(id);
    }

    static class VPerm extends Permission {
        private final SyxCore pl;

        VPerm(SyxCore pl) { this.pl = pl; }

        public String getName() { return "SyxCore"; }
        public boolean isEnabled() { return pl.isEnabled(); }
        public boolean hasSuperPermsCompat() { return true; }
        public boolean hasGroupSupport() { return true; }

        public boolean playerHas(String world, String player, String permission) {
            Player p = Bukkit.getPlayerExact(player);
            return p != null && p.hasPermission(permission);
        }
        public boolean playerAdd(String world, String player, String permission) { return false; }
        public boolean playerRemove(String world, String player, String permission) { return false; }
        public boolean groupHas(String world, String group, String permission) {
            RankManager.Rank r = pl.ranks.getRank(group);
            return r != null && r.perms.contains(permission);
        }
        public boolean groupAdd(String world, String group, String permission) { return false; }
        public boolean groupRemove(String world, String group, String permission) { return false; }
        public boolean playerInGroup(String world, String player, String group) {
            return rankOfName(pl, player).name.equalsIgnoreCase(group);
        }
        public boolean playerAddGroup(String world, String player, String group) {
            UUID id = pl.uuidOf(player);
            return pl.ranks.setRank(id, player, group, 0, "vault", true);
        }
        public boolean playerRemoveGroup(String world, String player, String group) {
            pl.ranks.removeRank(pl.uuidOf(player), player, "vault", true);
            return true;
        }
        public String[] getPlayerGroups(String world, String player) { return new String[]{rankOfName(pl, player).name}; }
        public String getPrimaryGroup(String world, String player) { return rankOfName(pl, player).name; }
        public String[] getGroups() {
            List<String> l = new ArrayList<String>();
            for (RankManager.Rank r : pl.ranks.sorted()) l.add(r.name);
            return l.toArray(new String[0]);
        }
    }

    static class VChat extends Chat {
        private final SyxCore pl;

        VChat(SyxCore pl, Permission perms) { super(perms); this.pl = pl; }

        public String getName() { return "SyxCore"; }
        public boolean isEnabled() { return pl.isEnabled(); }

        public String getPlayerPrefix(String world, String player) {
            Player p = Bukkit.getPlayerExact(player);
            UUID id = p != null ? p.getUniqueId() : pl.ranks.findByName(player);
            return id == null ? Util.color(pl.ranks.defaultRank().prefix) : Util.color(pl.ranks.prefixOf(id));
        }
        public String getPlayerSuffix(String world, String player) { return Util.color(rankOfName(pl, player).suffix); }
        public String getGroupPrefix(String world, String group) {
            RankManager.Rank r = pl.ranks.getRank(group);
            return r == null ? "" : Util.color(r.prefix);
        }
        public String getGroupSuffix(String world, String group) {
            RankManager.Rank r = pl.ranks.getRank(group);
            return r == null ? "" : Util.color(r.suffix);
        }
        public void setPlayerPrefix(String world, String player, String prefix) { }
        public void setPlayerSuffix(String world, String player, String suffix) { }
        public void setGroupPrefix(String world, String group, String prefix) { }
        public void setGroupSuffix(String world, String group, String suffix) { }

        public int getPlayerInfoInteger(String world, String player, String node, int def) { return def; }
        public void setPlayerInfoInteger(String world, String player, String node, int value) { }
        public int getGroupInfoInteger(String world, String group, String node, int def) { return def; }
        public void setGroupInfoInteger(String world, String group, String node, int value) { }
        public double getPlayerInfoDouble(String world, String player, String node, double def) { return def; }
        public void setPlayerInfoDouble(String world, String player, String node, double value) { }
        public double getGroupInfoDouble(String world, String group, String node, double def) { return def; }
        public void setGroupInfoDouble(String world, String group, String node, double value) { }
        public boolean getPlayerInfoBoolean(String world, String player, String node, boolean def) { return def; }
        public void setPlayerInfoBoolean(String world, String player, String node, boolean value) { }
        public boolean getGroupInfoBoolean(String world, String group, String node, boolean def) { return def; }
        public void setGroupInfoBoolean(String world, String group, String node, boolean value) { }
        public String getPlayerInfoString(String world, String player, String node, String def) { return def; }
        public void setPlayerInfoString(String world, String player, String node, String value) { }
        public String getGroupInfoString(String world, String group, String node, String def) { return def; }
        public void setGroupInfoString(String world, String group, String node, String value) { }
    }
}
