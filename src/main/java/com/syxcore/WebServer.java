package com.syxcore;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.*;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;

/**
 * Zero-dependency panel server (JDK built-in HttpServer).
 * Live data (chat, console, stats, events) is pushed with Server-Sent Events, which works on every
 * browser/phone without extra libraries. Mutating endpoints are POST-only, cookie auth is SameSite=Strict.
 */
public class WebServer {

    static class ApiError extends RuntimeException {
        final int code;
        ApiError(int code, String msg) { super(msg); this.code = code; }
    }

    private final SyxCore pl;
    private HttpServer server;
    private ScheduledExecutorService beat;
    private final CopyOnWriteArrayList<OutputStream> clients = new CopyOnWriteArrayList<OutputStream>();
    private final Map<String, String[]> tokens = new ConcurrentHashMap<String, String[]>(); // token -> {name, role}
    private final LinkedList<String> consoleBuf = new LinkedList<String>();
    private final LinkedList<String> chatBuf = new LinkedList<String>();
    private final Map<String, long[]> appealRate = new ConcurrentHashMap<String, long[]>();
    private final Map<String, byte[]> pages = new ConcurrentHashMap<String, byte[]>();
    private File tokenFile;
    private final SecureRandom rnd = new SecureRandom();

    public WebServer(SyxCore pl) { this.pl = pl; }

    // ================================================================= lifecycle
    public void start() {
        tokenFile = new File(pl.data, "tokens.yml");
        loadTokens();
        if (!pl.getConfig().getBoolean("web.enabled", true)) return;
        try {
            int port = pl.getConfig().getInt("web.port", 8123);
            String bind = pl.getConfig().getString("web.bind", "0.0.0.0");
            server = HttpServer.create(new InetSocketAddress(bind, port), 0);
            server.createContext("/", new com.sun.net.httpserver.HttpHandler() {
                public void handle(HttpExchange ex) throws IOException { dispatch(ex); }
            });
            server.setExecutor(Executors.newCachedThreadPool(new ThreadFactory() {
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "SyxWeb");
                    t.setDaemon(true);
                    return t;
                }
            }));
            server.start();
            beat = Executors.newSingleThreadScheduledExecutor(new ThreadFactory() {
                public Thread newThread(Runnable r) { Thread t = new Thread(r, "SyxWebBeat"); t.setDaemon(true); return t; }
            });
            beat.scheduleAtFixedRate(new Runnable() { public void run() { raw(": hb\n\n"); } }, 15, 15, TimeUnit.SECONDS);
            pl.getLogger().info("Panel web escuchando en " + bind + ":" + port);
        } catch (Exception e) {
            pl.getLogger().severe("No se pudo iniciar el panel web: " + e.getMessage());
        }
        if (tokens.isEmpty()) {
            String t = tokenFor("owner", "owner");
            pl.getLogger().info("Link del dueño (guárdalo): " + publicUrl() + "/?t=" + t);
        }
    }

    public void stop() {
        if (beat != null) beat.shutdownNow();
        if (server != null) server.stop(0);
        for (OutputStream o : clients) { try { o.close(); } catch (IOException ignored) { } }
        clients.clear();
    }

    public String publicUrl() {
        String u = pl.getConfig().getString("web.public-url", "");
        if (u != null && !u.trim().isEmpty()) return u.trim().replaceAll("/+$", "");
        return "http://localhost:" + pl.getConfig().getInt("web.port", 8123);
    }

    // ================================================================= tokens
    public synchronized void loadTokens() {
        tokens.clear();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(tokenFile);
        ConfigurationSection s = y.getConfigurationSection("tokens");
        if (s == null) return;
        for (String k : s.getKeys(false)) {
            tokens.put(k, new String[]{s.getString(k + ".name", "?"), s.getString(k + ".role", "staff")});
        }
    }

    private synchronized void saveTokens() {
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<String, String[]> e : tokens.entrySet()) {
            y.set("tokens." + e.getKey() + ".name", e.getValue()[0]);
            y.set("tokens." + e.getKey() + ".role", e.getValue()[1]);
        }
        try { y.save(tokenFile); } catch (IOException ignored) { }
    }

    public synchronized String tokenFor(String name, String role) {
        for (Map.Entry<String, String[]> e : tokens.entrySet()) {
            if (e.getValue()[0].equalsIgnoreCase(name) && e.getValue()[1].equals(role)) return e.getKey();
        }
        byte[] b = new byte[24];
        rnd.nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        tokens.put(sb.toString(), new String[]{name, role});
        saveTokens();
        return sb.toString();
    }

    public synchronized boolean revoke(String name) {
        boolean any = false;
        Iterator<Map.Entry<String, String[]>> it = tokens.entrySet().iterator();
        while (it.hasNext()) if (it.next().getValue()[0].equalsIgnoreCase(name)) { it.remove(); any = true; }
        if (any) saveTokens();
        return any;
    }

    // ================================================================= push (SSE)
    private void raw(String s) {
        if (clients.isEmpty()) return;
        byte[] b;
        try { b = s.getBytes("UTF-8"); } catch (UnsupportedEncodingException e) { return; }
        for (OutputStream o : clients) {
            try { o.write(b); o.flush(); } catch (Throwable t) { clients.remove(o); try { o.close(); } catch (Throwable ignored) { } }
        }
    }

    public void push(String json) { raw("data: " + json + "\n\n"); }

    public void pushChat(String name, String msg) {
        String j = Json.o().s("type", "chat").s("name", name).s("msg", msg).n("t", System.currentTimeMillis()).toString();
        synchronized (chatBuf) { chatBuf.add(j); while (chatBuf.size() > 100) chatBuf.removeFirst(); }
        push(j);
    }

    public void console(List<String> lines) {
        synchronized (consoleBuf) { consoleBuf.addAll(lines); while (consoleBuf.size() > 800) consoleBuf.removeFirst(); }
        push(Json.o().s("type", "console").r("lines", Json.strArr(lines)).toString());
    }

    // ================================================================= HTTP plumbing
    private void dispatch(HttpExchange ex) throws IOException {
        try {
            route(ex);
        } catch (ApiError e) {
            sendJson(ex, e.code, Json.o().s("error", e.getMessage()).toString());
        } catch (Throwable t) {
            pl.getLogger().warning("Web error: " + t);
            try { sendJson(ex, 500, Json.o().s("error", String.valueOf(t.getMessage())).toString()); } catch (Throwable ignored) { }
        }
    }

    private static void parseInto(Map<String, String> m, String s) {
        if (s == null || s.isEmpty()) return;
        for (String p : s.split("&")) {
            int i = p.indexOf('=');
            try {
                String k = URLDecoder.decode(i < 0 ? p : p.substring(0, i), "UTF-8");
                String v = i < 0 ? "" : URLDecoder.decode(p.substring(i + 1), "UTF-8");
                m.put(k, v);
            } catch (Exception ignored) { }
        }
    }

    private String readBody(HttpExchange ex) throws IOException {
        InputStream in = ex.getRequestBody();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n, total = 0;
        while ((n = in.read(buf)) > 0) {
            total += n;
            if (total > 256 * 1024) throw new ApiError(413, "too large");
            bo.write(buf, 0, n);
        }
        return new String(bo.toByteArray(), "UTF-8");
    }

    private void send(HttpExchange ex, int code, String type, byte[] body) throws IOException {
        ex.getResponseHeaders().set("Content-Type", type);
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        ex.getResponseHeaders().set("X-Frame-Options", "DENY");
        ex.sendResponseHeaders(code, body.length == 0 ? -1 : body.length);
        if (body.length > 0) { OutputStream o = ex.getResponseBody(); o.write(body); o.close(); }
        ex.close();
    }

    private void sendJson(HttpExchange ex, int code, String json) throws IOException {
        send(ex, code, "application/json; charset=utf-8", json.getBytes("UTF-8"));
    }

    private void sendPage(HttpExchange ex, String name) throws IOException {
        byte[] b = null;
        File f = new File(new File(pl.getDataFolder(), "web"), name);
        if (f.exists()) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            try (InputStream in = new FileInputStream(f)) { byte[] buf = new byte[4096]; int n; while ((n = in.read(buf)) > 0) bo.write(buf, 0, n); }
            b = bo.toByteArray();
        } else {
            b = pages.get(name);
            if (b == null) {
                try (InputStream in = pl.getResource("web/" + name)) {
                    if (in == null) throw new ApiError(404, "not found");
                    ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    byte[] buf = new byte[4096];
                    int n;
                    while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                    b = bo.toByteArray();
                    pages.put(name, b);
                }
            }
        }
        send(ex, 200, "text/html; charset=utf-8", b);
    }

    private String[] auth(HttpExchange ex, Map<String, String> q) {
        String t = q.get("t");
        if (t == null) {
            String ck = ex.getRequestHeaders().getFirst("Cookie");
            if (ck != null) for (String part : ck.split(";")) {
                part = part.trim();
                if (part.startsWith("syx_t=")) t = part.substring(6);
            }
        }
        if (t == null) t = ex.getRequestHeaders().getFirst("X-Token");
        return t == null ? null : tokens.get(t);
    }

    private static String g(Map<String, String> q, String k) {
        String v = q.get(k);
        return v == null ? "" : v.trim();
    }

    private boolean secretOk(HttpExchange ex, Map<String, String> q) {
        if (!pl.net.syncEnabled()) return false;
        String s = ex.getRequestHeaders().getFirst("X-Syx-Secret");
        if (s == null) s = q.get("secret");
        return s != null && MessageDigestEq(s, pl.net.secret());
    }

    private static boolean MessageDigestEq(String a, String b) {
        return java.security.MessageDigest.isEqual(a.getBytes(), b.getBytes());
    }

    // ================================================================= routing
    private void route(HttpExchange ex) throws Exception {
        String path = ex.getRequestURI().getPath();
        String method = ex.getRequestMethod();
        Map<String, String> q = new HashMap<String, String>();
        parseInto(q, ex.getRequestURI().getRawQuery());
        boolean post = method.equals("POST");
        if (post) {
            String origin = ex.getRequestHeaders().getFirst("Origin");
            String host = ex.getRequestHeaders().getFirst("Host");
            if (origin != null && host != null && !origin.endsWith("//" + host)) throw new ApiError(403, "bad origin");
            parseInto(q, readBody(ex));
        }

        // ---- public
        if (path.equals("/appeal")) { sendPage(ex, "appeal.html"); return; }
        if (path.equals("/api/appeal") && post) { appeal(ex, q); return; }
        if (path.startsWith("/sync/") && post) { sync(ex, path, q); return; }
        if (path.startsWith("/api/ext/") && post) { ext(ex, path, q); return; }

        // ---- authenticated
        String[] u = auth(ex, q);
        if (u == null) {
            if (path.equals("/")) {
                send(ex, 401, "text/html; charset=utf-8",
                        "<body style='background:#0b0d12;color:#e6e9f0;font-family:sans-serif;padding:40px'><h2>SyxCore</h2><p>Necesitas un link de acceso. Ejecuta <code>/syx web</code> en el juego o la consola.</p></body>".getBytes("UTF-8"));
                return;
            }
            throw new ApiError(401, "unauthorized");
        }
        if (path.equals("/")) {
            if (q.containsKey("t")) {
                ex.getResponseHeaders().add("Set-Cookie", "syx_t=" + q.get("t") + "; Path=/; HttpOnly; SameSite=Strict; Max-Age=2592000");
                ex.getResponseHeaders().add("Location", "/");
                ex.sendResponseHeaders(302, -1);
                ex.close();
                return;
            }
            sendPage(ex, "panel.html");
            return;
        }
        if (path.equals("/api/stream")) { stream(ex); return; }
        boolean owner = u[1].equals("owner");
        if (!path.startsWith("/api/")) throw new ApiError(404, "not found");
        if (!path.equals("/api/state") && !path.equals("/api/stats") && !path.equals("/api/console") && !path.equals("/api/chatlog")
                && !method.equals("POST") && !path.matches("/api/(player|ranks|deaths|tickets|blocks|bans|replays|history|sanctions|chatsearch|timeline|audit|wl|peers|backups)"))
            throw new ApiError(405, "method");
        sendJson(ex, 200, api(path, q, u[0], owner, post));
    }

    private void stream(HttpExchange ex) throws IOException {
        ex.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
        ex.getResponseHeaders().set("Cache-Control", "no-cache");
        ex.getResponseHeaders().set("X-Accel-Buffering", "no");
        ex.sendResponseHeaders(200, 0);
        OutputStream o = ex.getResponseBody();
        o.write(": connected\n\n".getBytes("UTF-8"));
        o.flush();
        clients.add(o);
    }

    // ================================================================= API
    private static final Set<String> POST_OWNER_ONLY = new HashSet<String>(Arrays.asList(
            "/api/rank/set", "/api/rank/remove", "/api/rank/save", "/api/rank/delete", "/api/perm/temp",
            "/api/wl", "/api/backup/create", "/api/backup/restore", "/api/identity"));

    private String ok() { return "{\"ok\":true}"; }

    private String api(String path, final Map<String, String> q, final String user, boolean owner, boolean post) throws Exception {
        if (post && POST_OWNER_ONLY.contains(path) && !owner) throw new ApiError(403, "Solo el dueño puede hacer esto");
        final String name = g(q, "name");
        switch (path) {
            case "/api/state": return state(user, owner);
            case "/api/stats": return pl.statsJson();
            case "/api/console": { synchronized (consoleBuf) { return Json.strArr(consoleBuf); } }
            case "/api/chatlog": { synchronized (chatBuf) { return Json.arr(chatBuf); } }
            case "/api/history": return Json.strArr(pl.ranks.history());
            case "/api/ranks": return pl.sync(new Callable<String>() { public String call() { return ranksJson(); } });
            case "/api/bans": return pl.bans.listJson();
            case "/api/replays": return pl.replays.listJson();
            case "/api/tickets": return pl.tickets.listJson(g(q, "status"));
            case "/api/blocks": {
                long h = 0; int lim = 100;
                try { h = Long.parseLong(g(q, "hours")); } catch (Exception ignored) { }
                try { lim = Math.min(500, Integer.parseInt(g(q, "limit"))); } catch (Exception ignored) { }
                return pl.blocks.queryJson(name, g(q, "action"), h, lim);
            }
            case "/api/player": {
                final boolean own = owner;
                return pl.sync(new Callable<String>() { public String call() { return playerInfo(name, own); } });
            }
            case "/api/deaths": {
                return pl.sync(new Callable<String>() { public String call() { return pl.vault.listJson(pl.uuidOf(name)); } });
            }

            // ------------------------------------------------ actions
            case "/api/ban": {
                final long d = Util.parseDur(g(q, "duration"));
                if (d < 0) throw new ApiError(400, "Duración inválida (ej: 7d, 12h, perm)");
                final String reason = g(q, "reason");
                pl.sync(new Callable<Object>() { public Object call() { pl.bans.ban(pl.uuidOf(name), name, reason, user, d, true); return null; } });
                pl.staffAction(user, "ban " + name);
                return ok();
            }
            case "/api/unban": {
                pl.sync(new Callable<Object>() { public Object call() { pl.bans.unban(pl.uuidOf(name), name, user, true); return null; } });
                pl.staffAction(user, "unban " + name);
                return ok();
            }
            case "/api/kick": {
                final String reason = g(q, "reason");
                pl.sync(new Callable<Object>() {
                    public Object call() {
                        Player p = Bukkit.getPlayerExact(name);
                        if (p == null) throw new ApiError(404, "No está conectado");
                        pl.bans.kick(p, reason, user);
                        return null;
                    }
                });
                pl.staffAction(user, "kick " + name);
                return ok();
            }
            case "/api/rank/set": {
                final long d = Util.parseDur(g(q, "duration"));
                if (d < 0) throw new ApiError(400, "Duración inválida");
                final String rank = g(q, "rank");
                String res = pl.sync(new Callable<String>() {
                    public String call() { return pl.security.setRank(user, false, pl.uuidOf(name), name, rank, d); }
                });
                if ("NORANK".equals(res)) throw new ApiError(404, "Ese rango no existe");
                pl.staffAction(user, "rank " + name + " -> " + rank + (res != null ? " (pendiente de verificación)" : ""));
                if (res != null) return Json.o().b("ok", true).b("pending", true)
                        .s("message", "Rango protegido: confirma con /syx confirm <código> (el código aparece solo en la consola del servidor)").toString();
                return ok();
            }
            case "/api/rank/remove": {
                pl.sync(new Callable<Object>() { public Object call() { pl.ranks.removeRank(pl.uuidOf(name), name, user, true); return null; } });
                pl.staffAction(user, "rank remove " + name);
                return ok();
            }
            case "/api/perm/temp": {
                final long d = Util.parseDur(g(q, "duration"));
                if (d <= 0) throw new ApiError(400, "Duración inválida");
                final String node = g(q, "node");
                if (node.isEmpty()) throw new ApiError(400, "Falta el permiso");
                pl.sync(new Callable<Object>() { public Object call() { pl.ranks.addTemp(pl.uuidOf(name), name, node, d, user); return null; } });
                return ok();
            }
            case "/api/rank/save": {
                if (!name.matches("[A-Za-z0-9_]{1,16}")) throw new ApiError(400, "Nombre inválido (letras, números, _ ; máx 16)");
                pl.sync(new Callable<Object>() {
                    public Object call() {
                        RankManager.Rank r = pl.ranks.getRank(name);
                        if (r == null) { r = new RankManager.Rank(); r.name = name; }
                        r.prefix = q.get("prefix") == null ? "" : q.get("prefix");
                        r.suffix = q.get("suffix") == null ? "" : q.get("suffix");
                        try { r.weight = Integer.parseInt(g(q, "weight")); } catch (Exception ignored) { }
                        r.def = g(q, "default").equals("true");
                        r.perms = Util.splitList(q.get("perms"));
                        r.inherits = Util.splitList(q.get("inherits"));
                        r.servers = Util.splitList(q.get("servers"));
                        pl.ranks.saveRank(r, true);
                        return null;
                    }
                });
                pl.staffAction(user, "rank save " + name);
                return ok();
            }
            case "/api/rank/delete": {
                boolean done = pl.sync(new Callable<Boolean>() { public Boolean call() { return pl.ranks.deleteRank(name, true); } });
                if (!done) throw new ApiError(400, "No existe o es el rango por defecto");
                return ok();
            }
            case "/api/rollback": {
                final String id = g(q, "id");
                String r = pl.sync(new Callable<String>() { public String call() { return pl.vault.restore(pl.uuidOf(name), name, id, user); } });
                if (r == null) throw new ApiError(404, "Registro no encontrado");
                pl.staffAction(user, "rollback " + name);
                return Json.o().b("ok", true).s("mode", r).toString();
            }
            case "/api/replay/save": {
                final String reason = g(q, "reason");
                String id = pl.sync(new Callable<String>() {
                    public String call() {
                        Player p = Bukkit.getPlayerExact(name);
                        if (p == null) throw new ApiError(404, "El jugador no está conectado");
                        return pl.replays.save(p, user, reason.isEmpty() ? "web" : reason);
                    }
                });
                if (id == null) throw new ApiError(404, "Sin datos grabados todavía");
                pl.staffAction(user, "replay save " + name);
                return Json.o().b("ok", true).s("id", id).toString();
            }
            case "/api/command": {
                String cmd = g(q, "cmd");
                if (cmd.startsWith("/")) cmd = cmd.substring(1);
                if (cmd.isEmpty()) throw new ApiError(400, "Comando vacío");
                String first = cmd.split("\\s+")[0].toLowerCase();
                if (!owner && !pl.getConfig().getStringList("web.staff-commands").contains(first))
                    throw new ApiError(403, "Tu rango no puede usar /" + first);
                final String fc = cmd;
                pl.sync(new Callable<Object>() { public Object call() { Bukkit.dispatchCommand(Bukkit.getConsoleSender(), fc); return null; } });
                pl.staffAction(user, "cmd /" + cmd);
                return ok();
            }
            case "/api/chat": {
                final String msg = g(q, "msg");
                if (msg.isEmpty()) throw new ApiError(400, "Mensaje vacío");
                pl.sync(new Callable<Object>() {
                    public Object call() {
                        Bukkit.broadcastMessage(Util.color("&8[&bWeb&8] &f" + user + "&7: &f" + msg));
                        return null;
                    }
                });
                pushChat("[Web] " + user, msg);
                return ok();
            }
            case "/api/ticket/reply": {
                if (!pl.tickets.reply(parseId(q), user, g(q, "text"), true)) throw new ApiError(404, "No existe");
                pl.staffAction(user, "ticket reply");
                return ok();
            }
            case "/api/ticket/accept": return resolve(q, "ACCEPTED", user);
            case "/api/ticket/deny": return resolve(q, "DENIED", user);
            case "/api/ticket/close": return resolve(q, "CLOSED", user);
            case "/api/sanctions": {
                return pl.sync(new Callable<String>() {
                    public String call() { return pl.sanctions.toJson(pl.uuidOf(name), name); }
                });
            }
            case "/api/mute": {
                final long d = Util.parseDur(g(q, "duration"));
                if (d < 0) throw new ApiError(400, "Duración inválida");
                final String reason = g(q, "reason");
                pl.sync(new Callable<Object>() { public Object call() { pl.sanctions.mute(pl.uuidOf(name), name, reason, user, d, true); return null; } });
                pl.staffAction(user, "mute " + name);
                return ok();
            }
            case "/api/unmute": {
                pl.sync(new Callable<Object>() { public Object call() { pl.sanctions.unmute(pl.uuidOf(name), name, user, true); return null; } });
                pl.staffAction(user, "unmute " + name);
                return ok();
            }
            case "/api/warn": {
                int pts = 1;
                try { pts = Integer.parseInt(g(q, "points")); } catch (Exception ignored) { }
                final int fp = pts;
                final String reason = g(q, "reason");
                int total = pl.sync(new Callable<Integer>() { public Integer call() { return pl.sanctions.warn(pl.uuidOf(name), name, reason, user, fp); } });
                pl.staffAction(user, "warn " + name + " +" + pts);
                return Json.o().b("ok", true).n("points", total).toString();
            }
            case "/api/chatsearch": {
                int lim = 100;
                try { lim = Math.min(300, Integer.parseInt(g(q, "limit"))); } catch (Exception ignored) { }
                return pl.chatGuard.searchJson(g(q, "q"), name, lim);
            }
            case "/api/timeline": {
                return pl.sync(new Callable<String>() { public String call() { return timeline(name); } });
            }
            case "/api/audit": {
                if (!owner) throw new ApiError(403, "Solo el dueño");
                return pl.audit.json(300);
            }
            case "/api/wl": {
                if (!owner) throw new ApiError(403, "Solo el dueño");
                if (post) {
                    final String act = g(q, "action");
                    pl.sync(new Callable<Object>() {
                        public Object call() {
                            if (act.equals("on")) pl.wl.setEnabled(true, true);
                            else if (act.equals("off")) pl.wl.setEnabled(false, true);
                            else if (act.equals("add") && !name.isEmpty()) pl.wl.add(name, true);
                            else if (act.equals("remove") && !name.isEmpty()) pl.wl.remove(name, true);
                            return null;
                        }
                    });
                    pl.staffAction(user, "whitelist " + act + " " + name);
                    return ok();
                }
                return Json.o().b("enabled", pl.wl.isEnabled()).r("names", Json.strArr(pl.wl.list())).toString();
            }
            case "/api/peers": {
                if (!owner) throw new ApiError(403, "Solo el dueño");
                return pl.net.fetchPeers();
            }
            case "/api/backups": {
                if (!owner) throw new ApiError(403, "Solo el dueño");
                return Json.strArr(pl.backup.list());
            }
            case "/api/backup/create": {
                String b = pl.backup.create();
                pl.staffAction(user, "backup " + b);
                return Json.o().b("ok", true).s("name", b).toString();
            }
            case "/api/backup/restore": {
                final String bn = g(q, "name");
                boolean done = pl.sync(new Callable<Boolean>() { public Boolean call() { return pl.backup.restore(bn); } });
                if (!done) throw new ApiError(404, "Backup no encontrado");
                pl.staffAction(user, "restore " + bn);
                return ok();
            }
            case "/api/identity": {
                final String nick = q.get("nick") == null ? "" : q.get("nick").trim();
                final String tag = q.get("tag") == null ? "" : q.get("tag").trim();
                pl.sync(new Callable<Object>() { public Object call() { pl.ranks.setIdentity(pl.uuidOf(name), name, nick, tag, user); return null; } });
                pl.staffAction(user, "identity " + name);
                return ok();
            }
            default: throw new ApiError(404, "unknown endpoint");
        }
    }

    private int parseId(Map<String, String> q) {
        try { return Integer.parseInt(g(q, "id")); } catch (Exception e) { throw new ApiError(400, "ID inválido"); }
    }

    private String resolve(Map<String, String> q, final String status, final String user) throws Exception {
        final int id = parseId(q);
        boolean r = pl.sync(new Callable<Boolean>() { public Boolean call() { return pl.tickets.resolve(id, status, user); } });
        if (!r) throw new ApiError(404, "No existe");
        pl.staffAction(user, "ticket " + status + " #" + id);
        return ok();
    }

    // ================================================================= builders
    private String state(String user, boolean owner) throws Exception {
        final boolean own = owner;
        final String u = user;
        return pl.sync(new Callable<String>() {
            public String call() {
                List<String> pls = new ArrayList<String>();
                for (Player p : Bukkit.getOnlinePlayers()) {
                    RankManager.Rank r = pl.ranks.rankOf(p.getUniqueId());
                    pls.add(Json.o().s("name", p.getName()).s("uuid", p.getUniqueId().toString()).s("rank", r.name)
                            .s("world", p.getWorld().getName()).n("health", (int) p.getHealth()).toString());
                }
                long used = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) >> 20;
                return Json.o().s("server", pl.serverName()).s("version", Bukkit.getVersion()).s("user", u).s("role", own ? "owner" : "staff")
                        .n("online", pls.size()).n("max", Bukkit.getMaxPlayers()).n("tps", Math.round(pl.tps() * 10) / 10.0)
                        .n("memUsed", used).n("memMax", Runtime.getRuntime().maxMemory() >> 20)
                        .b("sync", pl.net.syncEnabled()).r("players", Json.arr(pls)).toString();
            }
        });
    }

    private String ranksJson() {
        List<String> l = new ArrayList<String>();
        for (RankManager.Rank r : pl.ranks.sorted()) {
            l.add(Json.o().s("name", r.name).s("prefix", r.prefix).s("suffix", r.suffix).n("weight", r.weight).b("default", r.def)
                    .r("perms", Json.strArr(r.perms)).r("inherits", Json.strArr(r.inherits)).r("servers", Json.strArr(r.servers)).toString());
        }
        return Json.arr(l);
    }

    private String playerInfo(String name, boolean owner) {
        UUID id = pl.uuidOf(name);
        Player p = Bukkit.getPlayer(id);
        OfflinePlayer op = Bukkit.getOfflinePlayer(id);
        RankManager.Rank r = pl.ranks.rankOf(id);
        RankManager.PData d = pl.ranks.pdata(id);
        BanManager.Ban b = pl.bans.get(id);
        Json.O o = Json.o().s("name", p != null ? p.getName() : name).s("uuid", id.toString()).b("online", p != null)
                .s("rank", r.name).n("rankExpires", d == null ? 0 : d.expires)
                .n("firstPlayed", op.getFirstPlayed()).n("lastPlayed", op.getLastPlayed());
        List<String> temps = new ArrayList<String>();
        if (d != null) for (Map.Entry<String, Long> e : d.temp.entrySet()) temps.add(e.getKey() + (e.getValue() > 0 ? " (hasta " + Util.date(e.getValue()) + ")" : ""));
        o.r("temp", Json.strArr(temps));
        if (owner) o.s("ip", pl.lastIp(name));
        if (p != null) {
            o.s("world", p.getWorld().getName()).n("x", p.getLocation().getBlockX()).n("y", p.getLocation().getBlockY()).n("z", p.getLocation().getBlockZ())
                    .n("health", (int) p.getHealth()).n("level", p.getLevel()).s("gamemode", p.getGameMode().name());
        }
        if (b != null) o.r("ban", Json.o().s("reason", b.reason).s("by", b.by).n("time", b.time).n("expires", b.expires).toString());
        o.r("alts", Json.strArr(pl.altsOf(name)));
        o.r("deaths", pl.vault.listJson(id));
        o.r("blocks", pl.blocks.queryJson(name, "", 0, 15));
        return o.toString();
    }

    private static final class TL implements Comparable<TL> {
        long t; String k, x;
        TL(long t, String k, String x) { this.t = t; this.k = k; this.x = x; }
        public int compareTo(TL o) { return o.t < t ? -1 : (o.t > t ? 1 : 0); }
    }

    /** Everything that happened to a player, newest first (main thread). */
    private String timeline(String name) {
        UUID id = pl.uuidOf(name);
        List<TL> l = new ArrayList<TL>();
        java.text.SimpleDateFormat df = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm");
        for (String h : pl.ranks.history()) {
            if (!h.toLowerCase().contains(name.toLowerCase()) || h.length() < 17) continue;
            try { l.add(new TL(df.parse(h.substring(0, 16)).getTime(), "rango", h.substring(17))); } catch (Exception ignored) { }
        }
        for (String[] a : pl.sanctions.history(name, 100)) {
            try { l.add(new TL(Long.parseLong(a[0]), "sanción", a[1] + " por " + a[2] + (a[3].isEmpty() ? "" : ": " + a[3]))); } catch (Exception ignored) { }
        }
        for (String[] d : pl.vault.deathsBrief(id)) {
            try { l.add(new TL(Long.parseLong(d[0]), "muerte", d[1].isEmpty() ? "murió" : d[1])); } catch (Exception ignored) { }
        }
        for (BlockLog.Entry e : pl.blocks.query(name, "", 0, null, 0, 0, 0, 0, 60)) {
            l.add(new TL(e.t, "bloques", e.action + " " + e.detail + " (" + e.world + " " + e.x + "," + e.y + "," + e.z + ")"));
        }
        for (TicketManager.Ticket t : pl.tickets.list(null, name)) l.add(new TL(t.created, "ticket", t.type + " #" + t.id + " [" + t.status + "] " + Util.cut(t.message, 80)));
        for (String[] r : pl.replays.listFor(name)) {
            try { l.add(new TL(Long.parseLong(r[0]), "replay", r[1] + (r[2].isEmpty() ? "" : " - " + r[2]))); } catch (Exception ignored) { }
        }
        Collections.sort(l);
        List<String> out = new ArrayList<String>();
        for (int i = 0; i < Math.min(150, l.size()); i++) out.add(Json.o().n("t", l.get(i).t).s("k", l.get(i).k).s("x", l.get(i).x).toString());
        return Json.arr(out);
    }

    // ================================================================= public / external endpoints
    private void appeal(HttpExchange ex, final Map<String, String> q) throws Exception {
        final String name = g(q, "name");
        final String msg = g(q, "message");
        if (!name.matches("[A-Za-z0-9_]{3,16}")) throw new ApiError(400, "Nombre inválido");
        if (msg.length() < 10 || msg.length() > 1000) throw new ApiError(400, "El mensaje debe tener entre 10 y 1000 caracteres");
        String ip = ex.getRemoteAddress().getAddress().getHostAddress();
        long now = System.currentTimeMillis();
        long[] rl = appealRate.get(ip);
        if (rl == null || now - rl[0] > 3600000L) { rl = new long[]{now, 0}; appealRate.put(ip, rl); }
        if (++rl[1] > 3) throw new ApiError(429, "Demasiados intentos, vuelve más tarde");
        boolean banned = pl.sync(new Callable<Boolean>() { public Boolean call() { return pl.bans.get(pl.uuidOf(name)) != null; } });
        if (!banned) throw new ApiError(400, "Ese jugador no está baneado");
        String contact = g(q, "contact");
        final String text = msg + (contact.isEmpty() ? "" : "\nContacto: " + Util.cut(contact, 100));
        int id = pl.sync(new Callable<Integer>() { public Integer call() { return pl.tickets.create("APPEAL", name, text, "web"); } });
        sendJson(ex, 200, Json.o().b("ok", true).n("id", id).toString());
    }

    /** Discord bot / external integrations (shared secret). */
    private void ext(HttpExchange ex, String path, final Map<String, String> q) throws Exception {
        if (!secretOk(ex, q)) throw new ApiError(403, "forbidden");
        final String name = g(q, "name");
        if (path.equals("/api/ext/ticket")) {
            final String player = g(q, "player"), message = g(q, "message");
            if (player.isEmpty() || message.isEmpty()) throw new ApiError(400, "missing");
            final String src = g(q, "source").isEmpty() ? "discord" : g(q, "source");
            int id = pl.sync(new Callable<Integer>() { public Integer call() { return pl.tickets.create("TICKET", player, message, src); } });
            sendJson(ex, 200, Json.o().b("ok", true).n("id", id).toString());
        } else if (path.equals("/api/ext/rank")) {
            final long d = Util.parseDur(g(q, "duration"));
            final String rank = g(q, "rank");
            String res = pl.sync(new Callable<String>() {
                public String call() {
                    UUID id = pl.uuidOf(name);
                    if (rank.isEmpty()) { pl.ranks.removeRank(id, name, "discord", true); return null; }
                    return pl.security.setRank("discord", false, id, name, rank, Math.max(0, d));
                }
            });
            if ("NORANK".equals(res)) throw new ApiError(404, "rank not found");
            sendJson(ex, 200, res != null ? Json.o().b("ok", true).b("pending", true).toString() : ok());
        } else if (path.equals("/api/ext/unban")) {
            pl.sync(new Callable<Object>() { public Object call() { pl.bans.unban(pl.uuidOf(name), name, "discord", true); return null; } });
            sendJson(ex, 200, ok());
        } else throw new ApiError(404, "unknown");
    }

    /** Peer-to-peer sync between servers of the same network. Never re-broadcasts. */
    private void sync(HttpExchange ex, String path, final Map<String, String> q) throws Exception {
        if (!secretOk(ex, q)) throw new ApiError(403, "forbidden");
        if (path.equals("/sync/info")) {
            String j = pl.sync(new Callable<String>() {
                public String call() {
                    return Json.o().s("server", pl.serverName()).s("version", Bukkit.getVersion()).n("online", Bukkit.getOnlinePlayers().size())
                            .n("max", Bukkit.getMaxPlayers()).n("tps", Math.round(pl.tps() * 10) / 10.0).toString();
                }
            });
            sendJson(ex, 200, j);
            return;
        }
        switch (path) {
            case "/sync/broadcast":
                final String raw = q.get("text");
                if (raw != null) pl.sync(new Callable<Object>() { public Object call() { Bukkit.broadcastMessage(Util.color(raw)); return null; } });
                break;
            case "/sync/mute":
                pl.sync(new Callable<Object>() {
                    public Object call() {
                        long exp = Long.parseLong(g(q, "expires"));
                        long dur = exp > 0 ? Math.max(1000, exp - System.currentTimeMillis()) : 0;
                        pl.sanctions.mute(UUID.fromString(g(q, "uuid")), g(q, "name"), g(q, "reason"), g(q, "by"), dur, false);
                        return null;
                    }
                });
                break;
            case "/sync/unmute":
                pl.sync(new Callable<Object>() { public Object call() { pl.sanctions.unmute(UUID.fromString(g(q, "uuid")), g(q, "name"), "network", false); return null; } });
                break;
            case "/sync/wl":
                pl.sync(new Callable<Object>() {
                    public Object call() {
                        String act = g(q, "action"), n = g(q, "name");
                        if (act.equals("on")) pl.wl.setEnabled(true, false);
                        else if (act.equals("off")) pl.wl.setEnabled(false, false);
                        else if (act.equals("add")) pl.wl.add(n, false);
                        else if (act.equals("remove")) pl.wl.remove(n, false);
                        return null;
                    }
                });
                break;
            case "/sync/rank":
                pl.sync(new Callable<Object>() {
                    public Object call() {
                        pl.ranks.applyRemote(UUID.fromString(g(q, "uuid")), g(q, "name"), g(q, "rank"), Long.parseLong(g(q, "expires")));
                        return null;
                    }
                });
                break;
            case "/sync/ranks":
                final String yaml = q.get("yaml");
                pl.sync(new Callable<Object>() { public Object call() throws Exception { pl.ranks.importRanks(yaml); return null; } });
                break;
            case "/sync/ban":
                pl.sync(new Callable<Object>() {
                    public Object call() {
                        BanManager.Ban b = new BanManager.Ban();
                        b.id = UUID.fromString(g(q, "uuid")); b.name = g(q, "name"); b.reason = g(q, "reason"); b.by = g(q, "by");
                        b.time = Long.parseLong(g(q, "time")); b.expires = Long.parseLong(g(q, "expires"));
                        long dur = b.expires > 0 ? Math.max(1000, b.expires - System.currentTimeMillis()) : 0;
                        pl.bans.ban(b.id, b.name, b.reason, b.by, dur, false);
                        return null;
                    }
                });
                break;
            case "/sync/unban":
                pl.sync(new Callable<Object>() {
                    public Object call() { pl.bans.unban(UUID.fromString(g(q, "uuid")), g(q, "name"), "network", false); return null; }
                });
                break;
            default: throw new ApiError(404, "unknown");
        }
        sendJson(ex, 200, ok());
    }
}
