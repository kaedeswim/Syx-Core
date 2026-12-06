package com.syxcore;

import java.io.*;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;

/** Persistent audit trail of staff / admin actions (panel, commands, security events). */
public class AuditLog {
    public static class E { public long t; public String who, action, detail; }

    private final File file;
    private final LinkedList<E> mem = new LinkedList<E>();

    public AuditLog(SyxCore pl) { this.file = new File(pl.data, "audit.tsv"); }

    public void load() {
        synchronized (mem) {
            mem.clear();
            if (!file.exists()) return;
            try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(file), "UTF-8"))) {
                String ln;
                while ((ln = r.readLine()) != null) {
                    String[] a = ln.split("\t", 4);
                    if (a.length < 4) continue;
                    E e = new E();
                    try { e.t = Long.parseLong(a[0]); } catch (Exception ex) { continue; }
                    e.who = a[1]; e.action = a[2]; e.detail = a[3];
                    mem.addFirst(e);
                    while (mem.size() > 2000) mem.removeLast();
                }
            } catch (IOException ignored) { }
        }
    }

    public void add(String who, String action, String detail) {
        E e = new E();
        e.t = System.currentTimeMillis();
        e.who = who;
        e.action = action;
        e.detail = detail == null ? "" : detail.replace('\t', ' ').replace('\n', ' ');
        synchronized (mem) {
            mem.addFirst(e);
            while (mem.size() > 2000) mem.removeLast();
            try (Writer w = new OutputStreamWriter(new FileOutputStream(file, true), "UTF-8")) {
                w.write(e.t + "\t" + e.who + "\t" + e.action + "\t" + e.detail + "\n");
            } catch (IOException ignored) { }
        }
    }

    public String json(int limit) {
        List<String> l = new ArrayList<String>();
        synchronized (mem) {
            for (E e : mem) {
                l.add(Json.o().n("t", e.t).s("who", e.who).s("action", e.action).s("detail", e.detail).toString());
                if (l.size() >= limit) break;
            }
        }
        return Json.arr(l);
    }
}
