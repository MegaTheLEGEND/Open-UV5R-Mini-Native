package io.github.megathelegend.uv5r;

import android.content.Context;
import android.content.res.AssetManager;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Iterator;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The web pages inside the app, as desktop/site.js does them: a copy that ships with the app, newer copies taken from
 * the published site, and a server for this phone only. No page is written here.
 */
final class Site {
    static final int PORT = 47825;   // always the same: the page's settings belong to the address
    static final String ORIGIN = "http://127.0.0.1:" + PORT + "/";
    private static final String PUBLISHED = "https://megathelegend.github.io/Open-UV5R-Mini/";
    private static final String LIST = "files.json";

    private static Site one;

    /** Where the files being served are: a folder of downloads, or (null) the app's own assets. */
    private final File folder;
    private final AssetManager assets;
    private final File data;
    private final ExecutorService pool = Executors.newFixedThreadPool(8);

    static synchronized Site start(Context context) throws IOException {
        if (one == null) {
            Site site = new Site(context.getApplicationContext());
            site.serve();
            new Thread(site::update).start();
            one = site;
        }
        return one;
    }

    private Site(Context context) {
        assets = context.getAssets();
        data = new File(context.getFilesDir(), "web");
        data.mkdirs();
        folder = newest();
        // copies of the site that are not the one being served: older ones, and downloads that broke off. Each is as big
        // as the site. After an app update the one inside the app is the newest, and every download goes.
        File[] all = data.listFiles();
        if (all != null)
            for (File old : all)
                if (old.getName().startsWith("site-") && !old.equals(folder)) delete(old);
    }

    private File newest() {
        try {
            File got = new File(data, text(new FileInputStream(new File(data, "current"))).trim());
            JSONObject a = list(got), b = list(null);
            if (a != null && (b == null || a.getString("built").compareTo(b.getString("built")) > 0)) return got;
        } catch (IOException | JSONException ignored) { }   // nothing downloaded yet
        return null;
    }

    // ".gz" assets are unpacked and renamed by the Android build, so they are stored as ".gz.keep"
    private InputStream open(File dir, String name) throws IOException {
        if (dir != null) return new FileInputStream(new File(dir, name));
        return assets.open("site/" + (name.endsWith(".gz") ? name + ".keep" : name));
    }

    private JSONObject list(File dir) {
        try {
            return new JSONObject(text(open(dir, LIST)));
        } catch (IOException | JSONException e) {
            return null;
        }
    }

    private static boolean safe(String name) {
        if (name.isEmpty() || name.indexOf('\\') >= 0 || name.indexOf(':') >= 0 || name.indexOf('\0') >= 0) return false;
        for (String part : name.split("/", -1))
            if (part.isEmpty() || part.equals(".") || part.equals("..")) return false;
        return true;
    }

    // ---- the server ----

    private void serve() throws IOException {
        ServerSocket server = new ServerSocket(PORT, 50, InetAddress.getByName("127.0.0.1"));
        Thread accept = new Thread(() -> {
            while (!server.isClosed()) {
                try {
                    Socket socket = server.accept();
                    pool.execute(() -> answer(socket));
                } catch (IOException e) {
                    Log.w("uv5r", "server", e);
                }
            }
        });
        accept.setDaemon(true);
        accept.start();
    }

    private void answer(Socket socket) {
        try (Socket s = socket) {
            s.setSoTimeout(10000);
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1));
            String request = in.readLine();
            if (request == null) return;
            String host = null;
            for (String line; (line = in.readLine()) != null && !line.isEmpty(); )
                if (line.regionMatches(true, 0, "host:", 0, 5)) host = line.substring(5).trim();
            OutputStream out = s.getOutputStream();
            String[] word = request.split(" ");
            // only our own address: another site's name pointed at 127.0.0.1 gets nothing
            if (!("127.0.0.1:" + PORT).equals(host)) { head(out, "403 Forbidden", null, 0); return; }
            if (word.length < 2 || !(word[0].equals("GET") || word[0].equals("HEAD"))) {
                head(out, "405 Method Not Allowed", null, 0);
                return;
            }
            String path = word[1].split("[?#]", 2)[0];
            String name = URLDecoder.decode(path.replace("+", "%2B"), "UTF-8").replaceFirst("^/", "");
            if (name.isEmpty() || name.endsWith("/")) name += "index.html";
            byte[] body;
            try {
                if (!safe(name)) throw new FileNotFoundException(name);
                body = bytes(open(folder, name));
            } catch (IOException e) {
                head(out, "404 Not Found", null, 0);
                return;
            }
            head(out, "200 OK", type(name), body.length);
            if (word[0].equals("GET")) out.write(body);
        } catch (IOException | IllegalArgumentException ignored) { }
    }

    private static void head(OutputStream out, String status, String type, int length) throws IOException {
        String h = "HTTP/1.1 " + status + "\r\nContent-Length: " + length + "\r\nCache-Control: no-cache\r\n"
                + (type == null ? "" : "Content-Type: " + type + "\r\n") + "Connection: close\r\n\r\n";
        out.write(h.getBytes(StandardCharsets.ISO_8859_1));
    }

    private static String type(String name) {
        switch (name.substring(name.lastIndexOf('.') + 1)) {
            case "html": return "text/html; charset=utf-8";
            case "js": case "mjs": return "text/javascript; charset=utf-8";
            case "css": return "text/css; charset=utf-8";
            case "json": return "application/json; charset=utf-8";
            case "wasm": return "application/wasm";
            case "png": return "image/png";
            case "jpg": return "image/jpeg";
            case "svg": return "image/svg+xml";
            case "webmanifest": return "application/manifest+json";
            case "txt": case "md": return "text/plain; charset=utf-8";
            default: return "application/octet-stream";
        }
    }

    // ---- a newer copy of the published site, used from the next start ----

    private void update() {
        try {
            byte[] raw = get(LIST);
            JSONObject list = new JSONObject(new String(raw, StandardCharsets.UTF_8));
            JSONObject have = list(folder);
            if (have != null && list.getString("built").compareTo(have.getString("built")) <= 0) return;
            JSONObject files = list.getJSONObject("files");
            String id = "site-" + sha(raw).substring(0, 12);
            File dir = new File(data, id);
            delete(dir);
            for (Iterator<String> names = files.keys(); names.hasNext(); ) {
                String name = names.next(), want = files.getString(name);
                if (!safe(name)) throw new IOException("bad name " + name);
                byte[] body = null;
                try {
                    body = bytes(open(folder, name));
                } catch (IOException ignored) { }
                if (body == null || !sha(body).equals(want)) body = get(name);
                if (!sha(body).equals(want)) throw new IOException(name + " is not what the list says");
                File file = new File(dir, name);
                file.getParentFile().mkdirs();
                Files.write(file.toPath(), body);
            }
            Files.write(new File(dir, LIST).toPath(), raw);
            Files.write(new File(data, "current.new").toPath(), id.getBytes(StandardCharsets.UTF_8));
            if (!new File(data, "current.new").renameTo(new File(data, "current"))) throw new IOException("rename");
            File[] all = data.listFiles();
            if (all != null)
                for (File old : all)   // the one being served stays until the next start
                    if (old.getName().startsWith("site-") && !old.getName().equals(id) && !old.equals(folder)) delete(old);
        } catch (IOException | JSONException e) {
            Log.i("uv5r", "no site update: " + e.getMessage());
        }
    }

    private static byte[] get(String name) throws IOException {
        StringBuilder url = new StringBuilder(PUBLISHED);
        String[] parts = name.split("/");
        for (int i = 0; i < parts.length; i++)
            url.append(i > 0 ? "/" : "").append(java.net.URLEncoder.encode(parts[i], "UTF-8").replace("+", "%20"));
        URLConnection c = new URL(url.toString()).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setUseCaches(false);
        return bytes(c.getInputStream());
    }

    static byte[] bytes(InputStream stream) throws IOException {
        try (InputStream in = stream) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[65536];
            for (int n; (n = in.read(buffer)) != -1; ) out.write(buffer, 0, n);
            return out.toByteArray();
        }
    }

    private static String text(InputStream in) throws IOException {
        return new String(bytes(in), StandardCharsets.UTF_8);
    }

    private static String sha(byte[] data) {
        try {
            StringBuilder s = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(data)) s.append(String.format("%02x", b & 0xff));
            return s.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void delete(File file) {
        File[] inside = file.listFiles();
        if (inside != null) for (File f : inside) delete(f);
        file.delete();
    }
}
