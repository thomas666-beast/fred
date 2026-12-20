package freenet.clients.wsbridge;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.Properties;

/** Read-only view of wsbridge.conf for page generation. Returns null when the bridge is not set up. */
public final class WsBridgePageInfo {
    public final String url;
    public final String token;
    public final String origin;

    private WsBridgePageInfo(String url, String token, String origin) {
        this.url = url; this.token = token; this.origin = origin;
    }

    private static volatile File override;
    private static File cachedFile;
    private static long cachedStamp = -1;
    private static WsBridgePageInfo cached;

    public static void setConfigFile(File f) { override = f; }

    /** ws://host:port (or wss://) for use in a Content-Security-Policy, or null. */
    public static String origin() {
        WsBridgePageInfo i = get();
        return i == null ? null : i.origin;
    }

    private static File locate() {
        if (override != null) return override;
        String[] homes = {
            System.getProperty("hyphanet.home"),
            System.getenv("HYPHANET_HOME"),
            System.getProperty("user.home") + "/.local/share/hyphanet"
        };
        for (String h : homes) {
            if (h == null || h.isEmpty()) continue;
            File f = new File(h, "conf/wsbridge.conf");
            if (f.isFile()) return f;
        }
        File rel = new File("../conf/wsbridge.conf");
        if (rel.isFile()) return rel;
        File here = new File("wsbridge.conf");
        return here.isFile() ? here : null;
    }

    public static synchronized WsBridgePageInfo get() {
        File f = locate();
        if (f == null) { cachedFile = null; cached = null; return null; }
        long stamp = f.lastModified();
        if (f.equals(cachedFile) && stamp == cachedStamp) return cached;
        cachedFile = f; cachedStamp = stamp; cached = null;
        try (InputStream in = Files.newInputStream(f.toPath())) {
            Properties p = new Properties();
            p.load(in);
            String token = p.getProperty("token", "").trim();
            String bind = p.getProperty("bind", "127.0.0.1").trim();
            String path = p.getProperty("path", "/fcp").trim();
            String port = p.getProperty("port", "9482").trim();
            boolean tls = !p.getProperty("tlsKeystore", "").trim().isEmpty();
            if (token.length() < 32 || bind.equals("0.0.0.0") || bind.equals("::")) return null;
            String host = bind.contains(":") ? "[" + bind + "]" : bind;
            String origin = (tls ? "wss://" : "ws://") + host + ":" + port;
            cached = new WsBridgePageInfo(origin + path, token, origin);
        } catch (Exception e) {
            cached = null;
        }
        return cached;
    }
}
