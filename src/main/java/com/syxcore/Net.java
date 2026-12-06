package com.syxcore;

import org.bukkit.Bukkit;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Cross-server sync without Redis: every server in the network exposes the same web port and the
 * peers push changes to each other over HTTP, authenticated with a shared secret (network.secret).
 */
public class Net {
    private final SyxCore pl;

    public Net(SyxCore pl) { this.pl = pl; }

    public String secret() { return pl.getConfig().getString("network.secret", ""); }

    public boolean syncEnabled() {
        String s = secret();
        return !s.isEmpty() && !s.equals("change-me");
    }

    private void async(Runnable r) {
        if (pl.isEnabled()) Bukkit.getScheduler().runTaskAsynchronously(pl, r);
        else r.run();
    }

    private static String enc(Map<String, String> form) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : form.entrySet()) {
            if (sb.length() > 0) sb.append('&');
            try {
                sb.append(URLEncoder.encode(e.getKey(), "UTF-8")).append('=')
                        .append(URLEncoder.encode(e.getValue() == null ? "" : e.getValue(), "UTF-8"));
            } catch (Exception ignored) { }
        }
        return sb.toString();
    }

    private void post(final String url, final byte[] body, final String contentType, final String secretHeader) {
        async(new Runnable() {
            public void run() {
                HttpURLConnection c = null;
                try {
                    c = (HttpURLConnection) new URL(url).openConnection();
                    c.setConnectTimeout(3000);
                    c.setReadTimeout(4000);
                    c.setRequestMethod("POST");
                    c.setDoOutput(true);
                    c.setRequestProperty("Content-Type", contentType);
                    c.setRequestProperty("User-Agent", "SyxCore");
                    if (secretHeader != null) c.setRequestProperty("X-Syx-Secret", secretHeader);
                    OutputStream o = c.getOutputStream();
                    o.write(body);
                    o.close();
                    c.getResponseCode();
                } catch (Exception e) {
                    if (pl.getConfig().getBoolean("debug", false)) pl.getLogger().warning("net " + url + ": " + e);
                } finally {
                    if (c != null) c.disconnect();
                }
            }
        });
    }

    public void peers(String path, Map<String, String> form) {
        if (!syncEnabled()) return;
        List<String> peers = pl.getConfig().getStringList("network.peers");
        byte[] body;
        try { body = enc(form).getBytes("UTF-8"); } catch (Exception e) { return; }
        for (String p : peers) {
            if (p == null || p.trim().isEmpty()) continue;
            String base = p.trim();
            if (base.endsWith("/")) base = base.substring(0, base.length() - 1);
            post(base + path, body, "application/x-www-form-urlencoded", secret());
        }
    }

    public void syncRank(UUID id, String name, String rank, long expires) {
        Map<String, String> f = new LinkedHashMap<String, String>();
        f.put("uuid", id.toString());
        f.put("name", name);
        f.put("rank", rank);
        f.put("expires", String.valueOf(expires));
        peers("/sync/rank", f);
    }

    public void syncRanks() {
        Map<String, String> f = new LinkedHashMap<String, String>();
        f.put("yaml", pl.ranks.exportRanks());
        peers("/sync/ranks", f);
    }

    public void syncBan(BanManager.Ban b) {
        Map<String, String> f = new LinkedHashMap<String, String>();
        f.put("uuid", b.id.toString());
        f.put("name", b.name);
        f.put("reason", b.reason);
        f.put("by", b.by);
        f.put("time", String.valueOf(b.time));
        f.put("expires", String.valueOf(b.expires));
        peers("/sync/ban", f);
    }

    public void syncUnban(UUID id, String name) {
        Map<String, String> f = new LinkedHashMap<String, String>();
        f.put("uuid", id.toString());
        f.put("name", name);
        peers("/sync/unban", f);
    }

    public void discord(String content) {
        String url = pl.getConfig().getString("discord.webhook", "");
        if (url == null || url.trim().isEmpty()) return;
        String text = Util.cut(Util.strip(content), 1900);
        try {
            post(url.trim(), Json.o().s("content", text).toString().getBytes("UTF-8"), "application/json", null);
        } catch (Exception ignored) { }
    }

    public void syncBroadcast(String raw) {
        Map<String, String> f = new LinkedHashMap<String, String>();
        f.put("text", raw);
        peers("/sync/broadcast", f);
    }

    public void syncMute(SanctionManager.Mute m) {
        Map<String, String> f = new LinkedHashMap<String, String>();
        f.put("uuid", m.id.toString());
        f.put("name", m.name);
        f.put("reason", m.reason);
        f.put("by", m.by);
        f.put("time", String.valueOf(m.time));
        f.put("expires", String.valueOf(m.expires));
        peers("/sync/mute", f);
    }

    public void syncUnmute(UUID id, String name) {
        Map<String, String> f = new LinkedHashMap<String, String>();
        f.put("uuid", id.toString());
        f.put("name", name);
        peers("/sync/unmute", f);
    }

    public void syncWl(String action, String name) {
        Map<String, String> f = new LinkedHashMap<String, String>();
        f.put("action", action);
        f.put("name", name);
        peers("/sync/wl", f);
    }

    /** Blocking (call from a web thread): asks every peer for its status. */
    public String fetchPeers() {
        List<String> out = new ArrayList<String>();
        for (String p : pl.getConfig().getStringList("network.peers")) {
            if (p == null || p.trim().isEmpty()) continue;
            String base = p.trim().replaceAll("/+$", "");
            String body = null;
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(base + "/sync/info").openConnection();
                c.setConnectTimeout(2000);
                c.setReadTimeout(3000);
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setRequestProperty("X-Syx-Secret", secret());
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                c.getOutputStream().close();
                if (c.getResponseCode() == 200) {
                    BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
                    StringBuilder sb = new StringBuilder();
                    String ln;
                    while ((ln = r.readLine()) != null && sb.length() < 65536) sb.append(ln);
                    r.close();
                    body = sb.toString();
                }
            } catch (Exception ignored) {
            } finally {
                if (c != null) c.disconnect();
            }
            out.add(Json.o().s("url", base).b("ok", body != null).r("info", body == null ? "null" : body).toString());
        }
        return Json.arr(out);
    }
}
