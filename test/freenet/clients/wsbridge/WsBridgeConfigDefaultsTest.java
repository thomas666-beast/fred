package freenet.clients.wsbridge;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class WsBridgeConfigDefaultsTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private void write(File f, String text) throws Exception {
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), text.getBytes("UTF-8"));
    }

    @Test
    public void newConfigUsesPortsOfThisInstall() throws Exception {
        File home = tmp.newFolder("hy2");
        write(new File(home, "data/freenet.ini"), "fproxy.port=8889\nfcp.port=9491\nEnd\n");
        write(new File(home, "conf/hyphanet.conf"), "bridgePort = 9492\n");

        File file = new File(home, "conf/wsbridge.conf");
        WsBridgeConfig c = WsBridgeConfig.loadOrCreate(file);

        assertEquals(9492, c.port);
        assertEquals(9491, c.fcpPort);
        assertEquals(Arrays.asList("http://127.0.0.1:8889", "http://localhost:8889"), c.allowedOrigins);
    }

    @Test
    public void existingConfigIsNotChanged() throws Exception {
        File home = tmp.newFolder("hy3");
        write(new File(home, "data/freenet.ini"), "fproxy.port=8889\nfcp.port=9491\n");
        File file = new File(home, "conf/wsbridge.conf");

        WsBridgeConfig first = WsBridgeConfig.loadOrCreate(file);
        write(new File(home, "data/freenet.ini"), "fproxy.port=7000\nfcp.port=7001\n");
        WsBridgeConfig second = WsBridgeConfig.loadOrCreate(file);

        assertEquals(first.token, second.token);
        assertEquals(first.allowedOrigins, second.allowedOrigins);
        assertEquals(9491, second.fcpPort);
    }

    @Test
    public void defaultsWhenNothingExists() throws Exception {
        File home = tmp.newFolder("hy4");
        WsBridgeConfig c = WsBridgeConfig.loadOrCreate(new File(home, "conf/wsbridge.conf"));

        assertEquals(9482, c.port);
        assertEquals(9481, c.fcpPort);
        assertTrue(c.allowedOrigins.contains("http://127.0.0.1:8888"));
        assertTrue(c.allowedOrigins.contains("http://localhost:8888"));
    }
}
