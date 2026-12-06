package com.syxcore;

import java.io.File;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads logs/latest.log in a background thread and feeds the web console.
 * Works on every version (1.8 - 1.21) because it does not depend on log4j.
 */
public class ConsoleTail implements Runnable {
    private final SyxCore pl;
    private Thread thread;
    private volatile boolean running;

    public ConsoleTail(SyxCore pl) { this.pl = pl; }

    public void start() {
        running = true;
        thread = new Thread(this, "SyxConsoleTail");
        thread.setDaemon(true);
        thread.start();
    }

    public void stop() {
        running = false;
        if (thread != null) thread.interrupt();
    }

    @Override
    public void run() {
        File f = new File("logs", "latest.log");
        long pos = f.exists() ? f.length() : 0;
        String carry = "";
        while (running) {
            try {
                Thread.sleep(500);
                if (!f.exists()) continue;
                long len = f.length();
                if (len < pos) pos = 0;
                if (len == pos) continue;
                int n = (int) Math.min(len - pos, 1 << 20);
                byte[] b = new byte[n];
                RandomAccessFile r = new RandomAccessFile(f, "r");
                try {
                    r.seek(pos);
                    r.readFully(b);
                } finally {
                    r.close();
                }
                pos += n;
                String s = carry + new String(b, "UTF-8");
                int last = s.lastIndexOf('\n');
                if (last < 0) { carry = s; continue; }
                carry = s.substring(last + 1);
                List<String> lines = new ArrayList<String>();
                for (String ln : s.substring(0, last).split("\n")) {
                    ln = ln.replace("\r", "").replaceAll("\u001B\\[[;\\d]*[A-Za-z]", "");
                    if (!ln.isEmpty()) lines.add(ln);
                }
                if (!lines.isEmpty()) pl.web.console(lines);
            } catch (InterruptedException e) {
                return;
            } catch (Throwable t) {
                try { Thread.sleep(2000); } catch (InterruptedException e) { return; }
            }
        }
    }
}
