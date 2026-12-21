package freenet.clients.wsbridge;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.Properties;

/** Default ports and origins for a new wsbridge.conf, taken from the same install. */
public final class WsBridgeDefaults {
    public final int fproxyPort;
    public final int fcpPort;
    public final int bridgePort;
    public final String allowedOrigins;

    private WsBridgeDefaults(int fproxy, int fcp, int bridge) {
        this.fproxyPort = fproxy;
        this.fcpPort = fcp;
        this.bridgePort = bridge;
        this.allowedOrigins = "http://127.0.0.1:" + fproxy + ",http://localhost:" + fproxy;
    }

    /** home = install folder (the one that holds conf/ and data/). */
    public static WsBridgeDefaults read(File home) {
        Properties ini = load(new File(home, "data/freenet.ini"));
        Properties conf = load(new File(home, "conf/hyphanet.conf"));
        return new WsBridgeDefaults(
            port(ini.getProperty("fproxy.port"), 8888),
            port(ini.getProperty("fcp.port"), 9481),
            port(conf.getProperty("bridgePort"), 9482));
    }

    private static Properties load(File f) {
        Properties p = new Properties();
        if (!f.isFile()) return p;
        try (InputStream in = Files.newInputStream(f.toPath())) {
            p.load(in);
        } catch (Exception ignored) {
        }
        return p;
    }

    private static int port(String s, int def) {
        try {
            int v = Integer.parseInt(s.trim());
            return v >= 1 && v <= 65535 ? v : def;
        } catch (Exception e) {
            return def;
        }
    }
}
