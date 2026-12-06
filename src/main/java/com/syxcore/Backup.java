package com.syxcore;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;

/** Snapshots of ranks, players, bans, tickets, sanctions, whitelist and config. */
public class Backup {
    private static final String[] FILES = {"ranks.yml", "players.yml", "bans.yml", "tickets.yml", "sanctions.yml",
            "whitelist.yml", "langs.yml", "tokens.yml"};
    private final SyxCore pl;
    private final File dir;

    public Backup(SyxCore pl) {
        this.pl = pl;
        this.dir = new File(pl.data, "backups");
        dir.mkdirs();
    }

    private void copy(File from, File to) {
        try {
            if (from.exists()) Files.copy(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception ignored) { }
    }

    public synchronized String create() {
        pl.ranks.save();
        pl.bans.save();
        pl.tickets.save();
        pl.sanctions.save();
        pl.wl.save();
        String name = new SimpleDateFormat("yyyyMMdd-HHmmss").format(new Date());
        File d = new File(dir, name);
        d.mkdirs();
        for (String f : FILES) copy(new File(pl.data, f), new File(d, f));
        copy(new File(pl.getDataFolder(), "config.yml"), new File(d, "config.yml"));
        File[] all = dir.listFiles();
        int keep = Math.max(1, pl.getConfig().getInt("backup.keep", 14));
        if (all != null && all.length > keep) {
            Arrays.sort(all);
            for (int i = 0; i < all.length - keep; i++) {
                File[] in = all[i].listFiles();
                if (in != null) for (File f : in) f.delete();
                all[i].delete();
            }
        }
        pl.audit.add("system", "backup", name);
        return name;
    }

    public List<String> list() {
        File[] all = dir.listFiles();
        List<String> out = new ArrayList<String>();
        if (all == null) return out;
        Arrays.sort(all, Collections.reverseOrder());
        for (File f : all) if (f.isDirectory()) out.add(f.getName());
        return out;
    }

    /** Main thread. */
    public synchronized boolean restore(String name) {
        if (!name.matches("[0-9]{8}-[0-9]{6}")) return false;
        File d = new File(dir, name);
        if (!d.isDirectory()) return false;
        for (String f : FILES) copy(new File(d, f), new File(pl.data, f));
        copy(new File(d, "config.yml"), new File(pl.getDataFolder(), "config.yml"));
        pl.reloadAll();
        pl.audit.add("system", "restore", name);
        return true;
    }
}
