package freenet.launcher;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.nio.file.StandardOpenOption;

/**
 * The folders of one Hyphanet installation.
 *
 * <pre>
 * home/
 *     lib/     the program: freenet.jar, hyphanet.jar and the libraries (missing in an installer build)
 *     conf/    hyphanet.conf (launcher, watchdog, logs, Java options), wsbridge.conf
 *     data/    the node: freenet.ini, keys, datastore, downloads (written by the node)
 *     logs/    node-YYYY-MM-DD.log, wsbridge-YYYY-MM-DD.log, and the node's own logs
 *     run/     lock, pid and request files while the node runs
 * </pre>
 *
 * The home folder is, in this order: the system property hyphanet.home; the folder above lib/ when
 * hyphanet.jar lies in a lib/ folder next to conf/ (make install, portable archive); otherwise the
 * folder of the user: ~/.local/share/hyphanet (Linux, BSD), ~/Library/Application Support/Hyphanet
 * (macOS), %LOCALAPPDATA%\Hyphanet (Windows). An installer build always uses the folder of the user.
 */
final class Home {
	final File home;
	final File libDir;
	final File conf;
	final File data;
	final File logs;
	final File run;

	private Home(File home, File libDir) {
		this.home = home;
		this.libDir = libDir;
		this.conf = new File(home, "conf");
		this.data = new File(home, "data");
		this.logs = new File(home, "logs");
		this.run = new File(home, "run");
	}

	static Home find() {
		File lib = jarDir();
		String property = System.getProperty("hyphanet.home");
		if (property != null && !property.isEmpty())
			return new Home(absolute(new File(property)), lib);
		if (lib != null && lib.getName().equals("lib") && new File(lib.getParentFile(), "conf").isDirectory())
			return new Home(lib.getParentFile(), lib);
		return new Home(userHome(), lib);
	}

	/** The folder of hyphanet.jar (or of the classes when run from a build). */
	static File jarDir() {
		try {
			File f = new File(Home.class.getProtectionDomain().getCodeSource().getLocation().toURI());
			return absolute(f.isFile() ? f.getParentFile() : f);
		} catch (URISyntaxException | SecurityException | NullPointerException e) {
			return null;
		}
	}

	static File userHome() {
		String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
		String user = System.getProperty("user.home");
		if (os.startsWith("windows")) {
			String local = System.getenv("LOCALAPPDATA");
			return new File(local != null && !local.isEmpty() ? local : user + "\\AppData\\Local", "Hyphanet");
		}
		if (os.startsWith("mac"))
			return new File(user, "Library/Application Support/Hyphanet");
		String xdg = System.getenv("XDG_DATA_HOME");
		return new File(xdg != null && xdg.startsWith("/") ? xdg : user + "/.local/share", "hyphanet");
	}

	/** The workspace: every node of this user is a sub-folder of it. */
	static File workspace() {
		return new File(System.getProperty("user.home"), "hyphanet-workspace");
	}

	/** A node name is letters, digits, - and _ only, so it can never leave the workspace. */
	static boolean validName(String name) {
		return name != null && name.length() <= 64 && name.matches("[A-Za-z0-9_-]+");
	}

	static File nodeDir(String name) {
		if (!validName(name))
			throw new IllegalArgumentException("A node name may contain only letters, digits, - and _ (up to 64): " + name);
		return new File(workspace(), name);
	}

	static Home of(File dir) {
		return new Home(dir, jarDir());
	}

	/** The home of a named node in the workspace, or the usual home when no name is given. */
	static Home find(String node) {
		return node == null ? find() : of(nodeDir(node));
	}

	static boolean isWindows() {
		return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
	}

	private static File absolute(File f) {
		try {
			return f.getCanonicalFile();
		} catch (IOException e) {
			return f.getAbsoluteFile();
		}
	}

	File settingsFile() {
		return new File(conf, "hyphanet.conf");
	}

	/**
	 * Create the folders and the first files. Never overwrites a file that exists, so the node data
	 * and the settings of the user are kept.
	 */
	void prepare() throws IOException {
		for (File dir : new File[] { conf, data, logs, run, new File(data, "tmp") })
			if (!dir.isDirectory() && !dir.mkdirs())
				throw new IOException("Cannot create " + dir);

		File settings = settingsFile();
		if (!settings.exists()) {
			copyResource("hyphanet.conf", settings);
			String bridgePort = portProperty("hyphanet.bridgePort");
			if (bridgePort != null)
				Files.write(settings.toPath(),
					("\n# Port of the WebSocket bridge. Used when conf/wsbridge.conf is created.\n"
						+ "bridgePort = " + bridgePort + "\n").getBytes(StandardCharsets.UTF_8),
					StandardOpenOption.APPEND);
		}

		// A new node writes its own logs to logs/ too, and starts on the ports of this install.
		// An existing freenet.ini is not changed.
		File ini = new File(data, "freenet.ini");
		if (!ini.exists()) {
			StringBuilder text = new StringBuilder("logger.dirname=" + relative(data, logs) + "\n");
			String fproxyPort = portProperty("hyphanet.fproxyPort");
			String fcpPort = portProperty("hyphanet.fcpPort");
			if (fproxyPort != null) text.append("fproxy.port=").append(fproxyPort).append('\n');
			if (fcpPort != null) text.append("fcp.port=").append(fcpPort).append('\n');
			text.append("End\n");
			Files.write(ini.toPath(), text.toString().getBytes(StandardCharsets.UTF_8));
		}

		// Opennet seed nodes, shipped next to the jars.
		File seeds = new File(data, "seednodes.fref");
		File shipped = libDir == null ? null : new File(libDir, "seednodes.fref");
		if (!seeds.exists() && shipped != null && shipped.isFile())
			Files.copy(shipped.toPath(), seeds.toPath());

		// The bridge settings moved from data/ to conf/.
		File oldBridge = new File(data, "wsbridge.conf");
		File bridge = new File(conf, "wsbridge.conf");
		if (oldBridge.isFile() && !bridge.exists())
			Files.move(oldBridge.toPath(), bridge.toPath(), StandardCopyOption.ATOMIC_MOVE);
	}

	/** A port from a -D option (set by make install), or null when it was not given. */
	private static String portProperty(String key) throws IOException {
		String v = System.getProperty(key);
		if (v == null || v.trim().isEmpty())
			return null;
		try {
			int n = Integer.parseInt(v.trim());
			if (n < 1 || n > 65535) throw new NumberFormatException();
			return Integer.toString(n);
		} catch (NumberFormatException e) {
			throw new IOException(key + " must be a port from 1 to 65535, not \"" + v + "\"");
		}
	}

	private static String relative(File from, File to) {
		return from.toPath().relativize(to.toPath()).toString().replace('\\', '/');
	}

	static void copyResource(String name, File target) throws IOException {
		try (InputStream in = Home.class.getResourceAsStream(name)) {
			if (in == null)
				throw new IOException("Missing resource " + name);
			try (OutputStream out = new FileOutputStream(target)) {
				byte[] buffer = new byte[8192];
				int n;
				while ((n = in.read(buffer)) > 0)
					out.write(buffer, 0, n);
			}
		}
	}

	/** The class path of the node: every jar next to hyphanet.jar. */
	String classPath() {
		if (libDir == null)
			return System.getProperty("java.class.path");
		if (!new File(libDir, "freenet.jar").isFile())
			return System.getProperty("java.class.path");
		return new File(libDir, "*").getPath();
	}

	/** The java command of the running JVM, used for the node too. */
	static String javaCommand() {
		File bin = new File(System.getProperty("java.home"), "bin");
		File java = new File(bin, isWindows() ? "java.exe" : "java");
		return java.isFile() ? java.getPath() : "java";
	}
}
