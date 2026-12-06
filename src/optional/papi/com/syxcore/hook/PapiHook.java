package com.syxcore.hook;

import com.syxcore.RankManager;
import com.syxcore.SyxCore;
import com.syxcore.Util;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.entity.Player;

/** %syx_rank% %syx_prefix% %syx_suffix% %syx_weight% %syx_prefix_plain% %syx_rank_expires% */
public class PapiHook extends PlaceholderExpansion {
    private final SyxCore pl;

    public PapiHook(SyxCore pl) { this.pl = pl; }

    public String getIdentifier() { return "syx"; }

    public String getAuthor() { return "Syx"; }

    public String getVersion() { return pl.getDescription().getVersion(); }

    public boolean persist() { return true; }

    public boolean canRegister() { return true; }

    public String onPlaceholderRequest(Player p, String id) {
        if (p == null) return "";
        RankManager.Rank r = pl.ranks.rankOf(p.getUniqueId());
        switch (id.toLowerCase()) {
            case "rank": return r.name;
            case "prefix": return Util.color(pl.ranks.prefixOf(p.getUniqueId()));
            case "suffix": return Util.color(r.suffix);
            case "prefix_plain": return Util.strip(Util.color(pl.ranks.prefixOf(p.getUniqueId()))).trim();
            case "weight": return String.valueOf(r.weight);
            case "rank_expires": {
                RankManager.PData d = pl.ranks.pdata(p.getUniqueId());
                return d == null || d.expires <= 0 ? "never" : Util.date(d.expires);
            }
            default: return null;
        }
    }
}
