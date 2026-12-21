package freenet.launcher;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.file.FileVisitResult;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Starts, stops and watches the Hyphanet node without the Tanuki wrapper. The same program on every
 * system: make start calls it, and so do the installers (their menu entry "Hyphanet" runs "app").
 *
 * <pre>
 * java -jar lib/hyphanet.jar start | stop | restart | status | dump | logs [lines] | setup
 * java -jar lib/hyphanet.jar bridge-start | bridge-stop | bridge-status
 * java -jar lib/hyphanet.jar run          the supervisor in the foreground (start runs this in the background)
 * java -jar lib/hyphanet.jar app          start if needed, then open the web interface (default without arguments)
 * </pre>
 *
 * start and app also start the WebSocket bridge once the node answers; stop stops the bridge first.
 * Settings: conf/hyphanet.conf. Folders: see {@link Home}.
 */
public final class Launcher {
    private static final String NODE_MAIN = "freenet.node.NodeStarter";
    private static final String BRIDGE_MAIN = "freenet.clients.wsbridge.WsBridgeMain";

    private final Home home;
    private final Settings settings;

    private Launcher(Home home, Settings settings) {
        this.home = home;
        this.settings = settings;
    }

    public static void main(String[] args) {
        List<String> argv = new ArrayList<String>(Arrays.asList(args));
        int code;
        try {
            String node = takeNode(argv);
            String command = argv.isEmpty() ? "app" : argv.get(0).toLowerCase(Locale.ROOT);
            List<String> rest = argv.subList(Math.min(1, argv.size()), argv.size());
            if (command.equals("help") || command.equals("--help") || command.equals("-h")) {
                usage();
                code = 0;
            } else if (command.equals("list")) {
                code = list();
            } else if (command.equals("info")) {
                code = info(node);
            } else if (command.equals("create")) {
                code = create(node, rest);
            } else if (command.equals("destroy")) {
                code = destroy(node);
            } else {
                Home home = Home.find(node);
                if (node != null && !home.home.isDirectory())
                    throw new IllegalArgumentException("No node named '" + node + "'. Create it with: hyphanet create --node " + node);
                home.prepare();
                Launcher launcher = new Launcher(home, Settings.load(home.settingsFile()));
                code = launcher.command(command, rest);
            }
        } catch (IllegalArgumentException e) {
            System.err.println(e.getMessage());
            code = 1;
        } catch (Exception e) {
            System.err.println("Error: " + e);
            code = 1;
        }
        System.exit(code);
    }

    private static void usage() {
        System.out.println("Usage: java -jar hyphanet.jar <command>");
        System.out.println("  start | stop | restart | status   control the node in the background");
        System.out.println("                                    (start also starts the WebSocket bridge, stop stops it first)");
        System.out.println("  dump                              write a thread dump to the node log");
        System.out.println("  logs [lines]                      show the end of the node log (default 50 lines)");
        System.out.println("  bridge-start | bridge-stop | bridge-status   the WebSocket bridge alone");
        System.out.println("  run                               run the node in the foreground (Ctrl+C stops it)");
        System.out.println("  app                               start if needed and open the web interface");
        System.out.println("  setup                             create the folders and the settings file");
        System.out.println("  --node name                       use the node 'name' of " + Home.workspace());
        System.out.println("  create --node name [fproxy fcp bridge]   make a new node (ports are chosen when not given)");
        System.out.println("  list                              the nodes of the workspace and their state");
        System.out.println("  info [--node name]                host and ports of one node (or of all nodes)");
        System.out.println("  destroy --node name               stop it, ask yes/no, delete that node permanently");
        System.out.println("Folder: " + Home.find().home);
    }

    private int command(String command, List<String> rest) throws Exception {
        Service node = node();
        Service bridge = bridge();
        if (command.equals("run"))
            return node.run();
        if (command.equals("bridge-run"))
            return bridge.run();
        if (command.equals("start"))
            return startAll(node, bridge);
        if (command.equals("stop"))
            return stopAll(node, bridge);
        if (command.equals("restart"))
            return node.isRunning() ? restart(node) : startAll(node, bridge);
        if (command.equals("status"))
            return status(node);
        if (command.equals("dump"))
            return dump(node);
        if (command.equals("logs"))
            return logs(node, rest.isEmpty() ? 50 : Integer.parseInt(rest.get(0)));
        if (command.equals("bridge-start"))
            return start(bridge, true);
        if (command.equals("bridge-stop"))
            return stop(bridge);
        if (command.equals("bridge-status"))
            return status(bridge);
        if (command.equals("bridge-logs"))
            return logs(bridge, rest.isEmpty() ? 50 : Integer.parseInt(rest.get(0)));
        if (command.equals("setup"))
            return setup();
        if (command.equals("app"))
            return app(node, bridge);
        throw new IllegalArgumentException("Unknown command \"" + command + "\". Run: java -jar hyphanet.jar help");
    }

    private Service node() {
        return new Service(home, settings, "node", NODE_MAIN, Arrays.asList("freenet.ini"), settings.jvmOptions, true);
    }

    private Service bridge() {
        return new Service(home, settings, "wsbridge", BRIDGE_MAIN,
            Arrays.asList(new File(home.conf, "wsbridge.conf").getPath()), settings.bridgeJvmOptions, false);
    }

    private int setup() {
        System.out.println("Hyphanet folder: " + home.home);
        System.out.println("  settings  " + home.settingsFile());
        System.out.println("  node data " + home.data);
        System.out.println("  logs      " + home.logs);
        return 0;
    }

    /** Remove "--node name", "-n name" or "--node=name" from the arguments and return the name. */
    private static String takeNode(List<String> argv) {
        String name = null;
        for (int i = 0; i < argv.size(); i++) {
            String a = argv.get(i);
            if (a.equals("--node") || a.equals("-n")) {
                if (i + 1 >= argv.size())
                    throw new IllegalArgumentException(a + " needs a node name");
                name = argv.get(i + 1);
                argv.remove(i + 1);
                argv.remove(i--);
            } else if (a.startsWith("--node=")) {
                name = a.substring("--node=".length());
                argv.remove(i--);
            }
        }
        if (name != null)
            Home.nodeDir(name); // checks the name
        return name;
    }

    private static List<String> nodeNames() {
        List<String> names = new ArrayList<String>();
        File[] dirs = Home.workspace().listFiles();
        if (dirs != null)
            for (File d : dirs)
                if (d.isDirectory() && Home.validName(d.getName()))
                    names.add(d.getName());
        Collections.sort(names);
        return names;
    }

    /** The launcher of a node in the workspace, or null when the node was never set up. */
    private static Launcher forNode(String name) {
        Home h = Home.of(Home.nodeDir(name));
        File conf = h.settingsFile();
        if (!conf.isFile())
            return null;
        try {
            return new Launcher(h, Settings.load(conf));
        } catch (Exception e) {
            return null;
        }
    }

    private static String state(Service s) {
        return s.isRunning() ? "running (java pid " + s.childPid() + ")" : "stopped";
    }

    private static int list() {
        List<String> names = nodeNames();
        if (names.isEmpty()) {
            System.out.println("No nodes in " + Home.workspace() + ". Create one with: hyphanet create --node name");
            return 0;
        }
        for (String name : names) {
            Launcher l = forNode(name);
            System.out.printf("%-16s %s%n", name,
                l == null ? "not set up" : "node " + state(l.node()) + ", bridge " + state(l.bridge()));
        }
        return 0;
    }

    private static int info(String node) {
        List<String> names = node != null ? Collections.singletonList(node) : nodeNames();
        if (names.isEmpty()) {
            System.out.println("No nodes in " + Home.workspace() + ". Create one with: hyphanet create --node name");
            return 0;
        }
        for (String name : names) {
            if (!Home.nodeDir(name).isDirectory())
                throw new IllegalArgumentException("No node named '" + name + "' in " + Home.workspace() + " (see: hyphanet list)");
            System.out.println(name + "  (" + Home.nodeDir(name) + ")");
            Launcher l = forNode(name);
            if (l == null)
                System.out.println("  not set up");
            else
                l.printInfo();
        }
        return 0;
    }

    private void printInfo() {
        File ini = new File(home.data, "freenet.ini");
        int fproxy = iniPort("fproxy.port", 8888);
        int fcp = iniPort("fcp.port", 9481);
        String bridgePort = confValue(new File(home.conf, "wsbridge.conf"), "port");
        System.out.println("  node:    " + state(node()));
        System.out.println("  web:     http://" + firstHost(confValue(ini, "fproxy.bindTo")) + ":" + fproxy + "/  " + portState(fproxy));
        System.out.println("  fcp:     " + firstHost(confValue(ini, "fcp.bindTo")) + ":" + fcp + "  " + portState(fcp));
        System.out.println("  bridge:  " + state(bridge()) + (bridgePort == null ? "" : ", 127.0.0.1:" + bridgePort));
    }

    private static String portState(int port) {
        return listening(port) ? "(open)" : "(closed)";
    }

    private static String firstHost(String bindTo) {
        return bindTo == null || bindTo.trim().isEmpty() ? "127.0.0.1" : bindTo.split(",")[0].trim();
    }

    /** The value of "key=value" or "key = value" in a settings file, or null. */
    private static String confValue(File file, String key) {
        try {
            for (String line : Files.readAllLines(file.toPath(), StandardCharsets.UTF_8)) {
                String t = line.trim();
                int eq = t.indexOf('=');
                if (eq > 0 && t.substring(0, eq).trim().equals(key))
                    return t.substring(eq + 1).trim();
            }
        } catch (IOException e) {
            // no file, no value
        }
        return null;
    }

    private static int parsePort(String s) {
        try {
            int n = Integer.parseInt(s.trim());
            if (n >= 1 && n <= 65535)
                return n;
        } catch (NumberFormatException e) {
            // reported below
        }
        throw new IllegalArgumentException("A port must be from 1 to 65535, not \"" + s + "\"");
    }

    private static void addPort(Set<Integer> used, String value) {
        if (value == null)
            return;
        try {
            used.add(Integer.parseInt(value.trim()));
        } catch (NumberFormatException e) {
            // ignore
        }
    }

    /** Ports that the nodes of the workspace are set up with, running or not. */
    private static Set<Integer> usedPorts() {
        Set<Integer> used = new HashSet<Integer>();
        for (String name : nodeNames()) {
            Home h = Home.of(Home.nodeDir(name));
            addPort(used, confValue(new File(h.data, "freenet.ini"), "fproxy.port"));
            addPort(used, confValue(new File(h.data, "freenet.ini"), "fcp.port"));
            addPort(used, confValue(new File(h.conf, "wsbridge.conf"), "port"));
            addPort(used, confValue(h.settingsFile(), "bridgePort"));
        }
        return used;
    }

    /** hyphanet create --node name [fproxy-port fcp-port bridge-port]; the ports are chosen when not given. */
    private static int create(String node, List<String> rest) throws IOException {
        if (node == null)
            throw new IllegalArgumentException("Usage: hyphanet create --node name [fproxy-port fcp-port bridge-port]");
        File dir = Home.nodeDir(node);
        if (dir.exists())
            throw new IllegalArgumentException("Node '" + node + "' already exists in " + dir);
        int[] ports;
        if (rest.size() >= 3) {
            ports = new int[] { parsePort(rest.get(0)), parsePort(rest.get(1)), parsePort(rest.get(2)) };
        } else {
            Set<Integer> used = usedPorts();
            ports = null;
            for (int i = 0; i < 100 && ports == null; i++) {
                int f = 8888 + i, c = 9481 + 10 * i, b = 9482 + 10 * i;
                if (!used.contains(f) && !used.contains(c) && !used.contains(b)
                    && portFree(f) && portFree(c) && portFree(b))
                    ports = new int[] { f, c, b };
            }
            if (ports == null)
                throw new IllegalArgumentException("No free set of ports found. Give them: hyphanet create --node " + node + " fproxy fcp bridge");
        }
        System.setProperty("hyphanet.fproxyPort", Integer.toString(ports[0]));
        System.setProperty("hyphanet.fcpPort", Integer.toString(ports[1]));
        System.setProperty("hyphanet.bridgePort", Integer.toString(ports[2]));
        Home.of(dir).prepare();
        System.out.println("Created node '" + node + "' in " + dir);
        System.out.println("  web http://127.0.0.1:" + ports[0] + "/   fcp " + ports[1] + "   bridge " + ports[2]);
        System.out.println("Start it with: hyphanet start --node " + node);
        return 0;
    }

    /** Stop the node, ask yes/no, then delete the folder of that node and nothing else. */
    private static int destroy(String node) throws Exception {
        if (node == null)
            throw new IllegalArgumentException("Say which node: hyphanet destroy --node name (see: hyphanet list)");
        File dir = Home.nodeDir(node);
        if (!dir.isDirectory())
            throw new IllegalArgumentException("No node named '" + node + "' in " + Home.workspace() + " (see: hyphanet list)");
        if (Files.isSymbolicLink(dir.toPath()))
            throw new IllegalArgumentException("Refusing: " + dir + " is a symbolic link");
        File parent = dir.getCanonicalFile().getParentFile();
        if (parent == null || !parent.equals(Home.workspace().getCanonicalFile()))
            throw new IllegalArgumentException("Refusing: " + dir + " is not inside " + Home.workspace());
        Launcher l = forNode(node);
        if (l != null) {
            System.out.println("Stopping the node '" + node + "' and its bridge");
            l.stopAll(l.node(), l.bridge());
        }
        System.out.println("This deletes " + dir + " permanently: node data, keys, settings and logs.");
        System.out.print("Delete node '" + node + "'? (yes/no): ");
        System.out.flush();
        String answer = new BufferedReader(new InputStreamReader(System.in)).readLine();
        if (answer == null || !(answer.trim().equalsIgnoreCase("yes") || answer.trim().equalsIgnoreCase("y"))) {
            System.out.println("Nothing deleted. " + dir + " is kept (the node is stopped)");
            return 0;
        }
        Files.walkFileTree(dir.toPath(), new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path d, IOException e) throws IOException {
                if (e != null)
                    throw e;
                Files.delete(d);
                return FileVisitResult.CONTINUE;
            }
        });
        System.out.println("Deleted " + dir);
        return 0;
    }

    /** Start the node, wait until FCP answers, then start the bridge. */
    private int startAll(Service node, Service bridge) throws IOException, InterruptedException {
        if (!node.isRunning()) {
            int fproxy = iniPort("fproxy.port", 8888);
            int fcp = iniPort("fcp.port", 9481);
            if (!portFree(fproxy)) {
                System.out.println("Port " + fproxy + " (web interface, fproxy.port in data/freenet.ini) is already in use. "
                    + "Stop the other program or change the port.");
                return 1;
            }
            if (!portFree(fcp)) {
                System.out.println("Port " + fcp + " (FCP, fcp.port in data/freenet.ini) is already in use. "
                    + "Stop the other program or change the port.");
                return 1;
            }
        }
        int code = start(node, true);
        if (code != 0)
            return code;
        startBridgeAfter(node, bridge);
        return 0;
    }

    /** The bridge is optional: if it fails, the node keeps running. */
    private void startBridgeAfter(Service node, Service bridge) throws IOException, InterruptedException {
        if (bridge.isRunning())
            return;
        int fcp = iniPort("fcp.port", 9481);
        int i = 0;
        while (i++ < 120 && node.isRunning() && !listening(fcp))
            Thread.sleep(500);
        if (!listening(fcp))
            System.out.println("FCP (port " + fcp + ") does not answer yet; starting the bridge anyway.");
        if (start(bridge, true) != 0)
            System.out.println("The node runs without the bridge. See: make bridge-status");
    }

    private int stopAll(Service node, Service bridge) throws IOException, InterruptedException {
        int b = bridge.isRunning() ? stop(bridge) : 0;
        int n = stop(node);
        return n != 0 ? n : b;
    }

    /** Value of a port in data/freenet.ini, or the default. */
    private int iniPort(String key, int fallback) {
        File ini = new File(home.data, "freenet.ini");
        try {
            for (String line : Files.readAllLines(ini.toPath(), StandardCharsets.UTF_8)) {
                String t = line.trim();
                if (t.startsWith(key + "=")) {
                    int n = Integer.parseInt(t.substring(key.length() + 1).trim());
                    if (n >= 1 && n <= 65535)
                        return n;
                }
            }
        } catch (IOException | NumberFormatException e) {
            // use the default
        }
        return fallback;
    }

    /** True when nothing holds this port on 127.0.0.1. */
    private static boolean portFree(int port) {
        try (ServerSocket s = new ServerSocket()) {
            s.setReuseAddress(true);
            s.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), port));
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** True when something accepts connections on 127.0.0.1:port. */
    private static boolean listening(int port) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 300);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** Start the launcher of this service in the background and check that it runs. */
    private int start(Service s, boolean verbose) throws IOException, InterruptedException {
        if (s.isRunning()) {
            if (verbose)
                System.out.println(s.title() + " already running (launcher pid " + s.launcherPid() + ", java pid " + s.childPid() + ")");
            return 0;
        }
        long old = s.childPid();
        if (Processes.isAlive(old)) {
            System.out.println("An earlier " + s.title().toLowerCase() + " still runs without its launcher (java pid " + old + "). Stop that process first.");
            return 1;
        }
        s.pidFile().delete();
        List<String> command = new ArrayList<String>();
        // nohup keeps the node running when the terminal is closed (Linux, BSD, macOS).
        if (!Home.isWindows() && new File("/usr/bin/nohup").canExecute())
            command.add("/usr/bin/nohup");
        command.add(Home.javaCommand());
        command.add("-Xmx64m");
        command.add("-Dhyphanet.home=" + home.home.getPath());
        command.add("-cp");
        command.add(absoluteClassPath());
        command.add(Launcher.class.getName());
        command.add(s.name.equals("node") ? "run" : "bridge-run");
        File out = new File(home.run, s.name + "-launcher.out");
        ProcessBuilder pb = new ProcessBuilder(command).directory(home.data).redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.appendTo(out));
        pb.redirectInput(ProcessBuilder.Redirect.from(nullFile()));
        Process p = pb.start();
        // Wait until the launcher runs the program, then a few seconds to catch a crash at startup.
        for (int i = 0; i < 40 && s.childPid() <= 0 && p.isAlive(); i++)
            Thread.sleep(250);
        Thread.sleep(3000);
        if (p.isAlive() && s.isRunning() && Processes.isAlive(s.childPid())) {
            if (verbose) {
                if (s.name.equals("node"))
                    System.out.println("Node started (launcher pid " + Processes.pid(p) + ", java pid " + s.childPid() + "). Open " + settings.fproxyUrl);
                else
                    System.out.println("Bridge started (java pid " + s.childPid() + "). Settings and token: " + new File(home.conf, "wsbridge.conf"));
            }
            return 0;
        }
        File log = DailyLog.latest(home.logs, s.name);
        System.out.println(s.title() + " failed to start. See " + (log != null ? log : out));
        return 1;
    }

    /** The class path of this JVM with absolute paths, because the launcher runs in data/. */
    private static String absoluteClassPath() {
        StringBuilder sb = new StringBuilder();
        for (String entry : System.getProperty("java.class.path").split(java.util.regex.Pattern.quote(File.pathSeparator))) {
            if (entry.isEmpty())
                continue;
            if (sb.length() > 0)
                sb.append(File.pathSeparator);
            sb.append(new File(entry).getAbsolutePath());
        }
        return sb.toString();
    }

    private static File nullFile() {
        return new File(Home.isWindows() ? "NUL" : "/dev/null");
    }

    private int stop(Service s) throws IOException, InterruptedException {
        if (!s.isRunning()) {
            System.out.println(s.title() + " not running");
            return 0;
        }
        touch(s.request("stop"));
        int wait = settings.stopTimeout + 15;
        for (int i = 0; i < wait * 2 && s.isRunning(); i++)
            Thread.sleep(500);
        if (s.isRunning()) {
            System.out.println(s.title() + " did not stop within " + wait + "s (launcher pid " + s.launcherPid() + ")");
            return 1;
        }
        s.request("stop").delete();
        System.out.println(s.title() + " stopped");
        return 0;
    }

    private int restart(Service s) throws IOException, InterruptedException {
        if (!s.isRunning())
            return start(s, true);
        long old = s.childPid();
        touch(s.request("restart"));
        int wait = settings.stopTimeout + 30;
        for (int i = 0; i < wait * 2; i++) {
            long pid = s.childPid();
            if (pid > 0 && pid != old) {
                System.out.println(s.title() + " restarted (java pid " + pid + ")");
                return 0;
            }
            if (!s.isRunning())
                break;
            Thread.sleep(500);
        }
        System.out.println(s.title() + " did not restart. See " + DailyLog.latest(home.logs, s.name));
        return 1;
    }

    private int status(Service s) {
        if (!s.isRunning()) {
            System.out.println(s.title() + " not running");
            return 3;
        }
        String line = s.title() + " running (launcher pid " + s.launcherPid() + ", java pid " + s.childPid() + ")";
        if (s.name.equals("node"))
            line += Service.answers(settings.fproxyUrl, 3000) ? ", web interface " + settings.fproxyUrl : ", web interface not answering yet";
        System.out.println(line);
        return 0;
    }

    private int dump(Service s) throws IOException, InterruptedException {
        if (!s.isRunning()) {
            System.out.println(s.title() + " not running");
            return 1;
        }
        File request = s.request("dump");
        touch(request);
        for (int i = 0; i < 20 && request.exists(); i++)
            Thread.sleep(250);
        Thread.sleep(1000);
        System.out.println("Thread dump written to " + DailyLog.latest(home.logs, s.name));
        return 0;
    }

    private int logs(Service s, int lines) throws IOException {
        File log = DailyLog.latest(home.logs, s.name);
        if (log == null) {
            System.out.println("No log yet in " + home.logs);
            return 0;
        }
        // Read only the end of the file, so a big log is not loaded at once.
        try (RandomAccessFile raf = new RandomAccessFile(log, "r")) {
            long length = raf.length();
            long from = Math.max(0, length - Math.max(1, lines) * 400L);
            byte[] bytes = new byte[(int) (length - from)];
            raf.seek(from);
            raf.readFully(bytes);
            String[] all = new String(bytes, StandardCharsets.UTF_8).split("\r?\n", -1);
            int end = all.length > 0 && all[all.length - 1].isEmpty() ? all.length - 1 : all.length;
            int first = Math.max(from > 0 ? 1 : 0, end - lines);
            System.out.println("==> " + log + " <==");
            for (int i = first; i < end; i++)
                System.out.println(all[i]);
        }
        return 0;
    }

    /** The menu entry of the installers: start the node if needed, then open the web interface. */
    private int app(Service s, Service bridge) throws IOException, InterruptedException {
        Splash splash = Splash.show(home);
        try {
            if (!s.isRunning() && start(s, false) != 0) {
                Splash.error(splash, "Hyphanet could not start. The log is in\n" + home.logs);
                return 1;
            }
            for (int i = 0; i < 360 && s.isRunning(); i++) {
                if (Service.answers(settings.fproxyUrl, 2000))
                    break;
                Thread.sleep(500);
            }
            if (s.isRunning())
                start(bridge, false);
        } finally {
            Splash.close(splash);
        }
        if (!s.isRunning()) {
            Splash.error(null, "Hyphanet stopped while starting. The log is in\n" + home.logs);
            return 1;
        }
        browse(settings.fproxyUrl);
        return 0;
    }

    static void browse(String url) {
        try {
            if (java.awt.Desktop.isDesktopSupported() && java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.BROWSE)) {
                java.awt.Desktop.getDesktop().browse(new URI(url));
                return;
            }
        } catch (Exception | LinkageError e) {
            // try the system command below
        }
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String[] command = os.startsWith("windows") ? new String[] { "rundll32", "url.dll,FileProtocolHandler", url }
            : os.startsWith("mac") ? new String[] { "open", url } : new String[] { "xdg-open", url };
        try {
            new ProcessBuilder(command).start();
        } catch (IOException e) {
            System.out.println("Open " + url + " in your browser");
        }
    }

    private static void touch(File f) throws IOException {
        if (!f.exists() && !f.createNewFile() && !f.exists())
            throw new IOException("Cannot create " + f);
    }
}
