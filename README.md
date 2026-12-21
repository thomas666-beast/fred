# Hyphanet

Hyphanet is a platform for censorship-resistant communication and publishing. It is peer-to-peer
software which provides a distributed, encrypted, decentralized datastore. Websites and applications
providing things like forums and chat are built on top of it.

Fred stands for Hyphanet REference Daemon (formerly Freenet REference Daemon).

## Quick start (Linux, FreeBSD, OpenBSD, macOS)

You need `make` and a JDK (the full Java kit, not only the runtime). Check with `javac -version`.
On Debian or Ubuntu, `sudo apt install make openjdk-21-jdk` installs both. The build downloads
Gradle by itself, so the first build needs internet access.

There are two Makefiles. Use the one that fits your JDK:

| File | Gradle | JDK | Use it with |
| --- | --- | --- | --- |
| `Makefile` | 9 (`gradle/wrapper`) | 17 to 27 | `make install` |
| `Makefile.origin` | 8.14 (`gradle/wrapper8`) | 17 to 21 | `make -f Makefile.origin install` |

`make` picks an installed JDK in that range on its own (it looks at `JAVA_HOME`, your `javac`,
`/usr/lib/jvm`, `/usr/local/openjdk*` on FreeBSD, `/usr/local/jdk-*` on OpenBSD and the Java folders
of macOS). `make jdk` shows which one. To choose one yourself, add `JDK=`, for example
`make install JDK=/usr/lib/jvm/java-21-openjdk-amd64`. On FreeBSD and OpenBSD use `gmake`.

    make install     # builds the project and installs the node "default" in ~/hyphanet-workspace/default
    make start       # starts the node in the background
    make status      # shows whether it runs

Then open <http://127.0.0.1:8888/> in your browser. The first visit shows a short setup wizard.
Stop the node with `make stop`.

## The workspace and the nodes

Every node lives in one folder, the workspace `~/hyphanet-workspace`, in a sub-folder with the name
of the node. Every command works only inside the workspace, and you give only the name of the node:

    make start NODE=hy2

Without `NODE=` the node is called `default`. A name may contain only letters, digits, `-` and `_`
(up to 64 characters in the `hyphanet` command), so it can never point outside the workspace. The
workspace folder is fixed: `PREFIX=` and `WORKSPACE=` on the command line are ignored on purpose. To
move it, edit the `WORKSPACE` line at the top of `mk/common.mk`.

### Several nodes on one computer

Each node needs its own ports. Give them when you install the node:

    make install NODE=hy2 FPROXY_PORT=8889 FCP_PORT=9491 BRIDGE_PORT=9492
    make start NODE=hy2

| Node | Web interface (`FPROXY_PORT`) | FCP (`FCP_PORT`) | Bridge (`BRIDGE_PORT`) |
| --- | --- | --- | --- |
| default | 8888 | 9481 | 9482 |
| hy2 | 8889 | 9491 | 9492 |
| hy3 | 8890 | 9501 | 9502 |

The ports are written once by `make install`, only when the files do not exist yet. After that,
change them in `data/freenet.ini` and `conf/` of that node. A node uses its ports whether it runs
or not, so give each node its own set.

### Seeing and removing nodes

    make list                 # every node of the workspace and whether node and bridge run
    make info                 # status, host and ports of every node
    make info NODE=hy2        # the same for one node
    make destroy NODE=hy2     # stops the node, asks yes/no, then deletes that node's folder

- `make info` shows the web address, the FCP address and the bridge address with the ports from the
  settings of the node, and whether each port is open at the moment.
- `make destroy` deletes the whole folder of one node: its data, keys, settings and logs. It needs
  `NODE=name` (no default), checks that the folder is a real folder inside the workspace (not a
  symbolic link), stops the bridge and the node, and deletes only after you answer `yes`. Any other
  answer deletes nothing, and the node stays stopped.

### What is where

    ~/hyphanet-workspace/<name>/
        lib/     the program (freenet.jar, hyphanet.jar, libraries). make uninstall removes only this.
        conf/    hyphanet.conf: watchdog, logs, memory of the node (-Xmx). wsbridge.conf: the bridge.
        data/    your node: freenet.ini, keys, datastore, downloads. Kept when you update or uninstall.
        logs/    node-2026-12-18.log (one file per day), wsbridge-<date>.log, and the node's own logs
        run/     lock and pid files while the node runs

Logs: a new file every day, a new part (`node-2026-12-18.1.log`) when a file reaches 2 MB, only 5
parts per day, and files older than 14 days are deleted. Change this in `conf/hyphanet.conf`.

### The launcher (instead of the wrapper)

`make start` runs `java -jar lib/hyphanet.jar start`, a small Java program that replaces the
Tanuki wrapper on every system:

- It starts the node with the environment variable `HY_SUPERVISED=1`, so the web interface shows
  the Restart button and no wrapper warning.
- Exit code 100 (Restart in the web interface) starts the node again after 2 seconds.
- A crash restarts it after 5 seconds, doubled up to 5 minutes. It gives up after 10 crashes that
  each came less than 2 minutes after the start. Exit code 0 (Shutdown) or `make stop` ends it.
- Watchdog: 5 minutes after the start it checks the web interface every 60 seconds. After 3 checks
  without an answer it writes a thread dump to the log, stops Java and starts it again.
- `make dump` and the thread dump button write all stack traces to the node log.
- `start` also starts the WebSocket bridge once the node answers. `stop` stops the bridge first and
  then the node. `make bridge-start` and `make bridge-stop` control the bridge alone.

All of these numbers are settings in `conf/hyphanet.conf`; the comments there explain each one.
The node updates itself only through `make update` (auto-update stays off). Starting at boot is not
part of this; run `make start` from your session start-up if you want it.

### Make commands

All commands that work on one node take `NODE=name` (default `default`).

| Command | What it does |
| --- | --- |
| `make` | lists all commands |
| `make build` | compiles and collects the jar files in `build/output` |
| `make test` | runs all tests |
| `make install` / `make uninstall` | copies or removes the program of one node (node data, settings and logs are kept) |
| `make list` / `make info` | shows the nodes of the workspace, their state, hosts and ports |
| `make destroy NODE=name` | stops one node and deletes its folder after a yes/no question |
| `make start` / `stop` / `restart` / `status` / `logs` / `dump` | controls the node in the background |
| `make bridge-start` / `bridge-stop` / `bridge-status` | controls the WebSocket bridge of the node |
| `make portable` | `build/dist/hyphanet-<build>-portable.zip` and `.tar.gz` |
| `make installer` | an installer with its own Java for the system you run it on |
| `make check-update` / `make update` | checks git for new commits / pulls, installs and restarts |
| `make seeds` / `make seeds-update` | copies the opennet seed nodes into the node / downloads a fresh list |
| `make clean` | removes build output |

Updating: `make update` (or `git pull`, then `make install` and `make restart`).

## The `hyphanet` command (without make)

The packages do not need `make`. The same program, the launcher, has the same commands, and the
workspace rules are the same:

    hyphanet start --node hy2
    hyphanet list
    hyphanet info
    hyphanet destroy --node hy2

| Command | What it does |
| --- | --- |
| `start`, `stop`, `restart`, `status` | control the node in the background (`start` also starts the bridge, `stop` stops it first) |
| `dump`, `logs [lines]` | thread dump to the node log, end of the node log (50 lines by default) |
| `bridge-start`, `bridge-stop`, `bridge-status` | the WebSocket bridge alone |
| `run` | runs the node in the foreground (Ctrl+C stops it) |
| `app` | starts the node if needed and opens the web interface (default without arguments) |
| `setup` | creates the folders and the settings file |
| `create --node name [fproxy fcp bridge]` | makes a new node in the workspace. Without ports it takes the first free set: 8888/9481/9482, then 8889/9491/9492, and so on |
| `list` | the nodes of the workspace and their state |
| `info [--node name]` | host and ports of one node, or of all nodes |
| `destroy --node name` | stops the node, asks yes/no, deletes that node's folder |
| `help` | shows this list |

`--node name` (or `-n name`, or `--node=name`) selects a node of the workspace. Without it, a command
uses the folder of the package: the folder of the unpacked archive for the portable package, and the
folder of your user for an installer (see below). A node that does not exist yet must be made with
`create` first.

Without `make` and without the package, the same works with `java -jar lib/hyphanet.jar <command>`.

## Packages

| System | Command | Result in `build/dist` | Needs |
| --- | --- | --- | --- |
| Linux | `make installer` | `hyphanet_0.7.<build>_amd64.deb` (or `.rpm`) | `fakeroot` for .deb, `rpm-build` for .rpm |
| macOS | `make installer` | `Hyphanet-1.0.<build>.dmg` | nothing more |
| Windows | `gradlew.bat installer` | `Hyphanet-0.7.<build>.exe` | [WiX Toolset](https://wixtoolset.org) on `PATH` |
| FreeBSD, OpenBSD, any | `make portable` | `hyphanet-<build>-portable.tar.gz` and `.zip` | Java 17+ on the computer that runs it |

`-PinstallerType=app-image` makes a folder instead of an installer (for example
`./gradlew installer -PinstallerType=app-image`). The icons are in `packaging/icons`.

### Portable archive

Unpack it anywhere. It has `bin/hyphanet` (Linux, macOS, FreeBSD, OpenBSD) and `bin/hyphanet.cmd`
(Windows), which start `lib/hyphanet.jar` with the Java of your computer (`JAVA_HOME` if it is set,
otherwise `java` on the `PATH`). `README.txt` inside has the steps for FreeBSD and OpenBSD.

    hyphanet/bin/hyphanet create --node t1
    hyphanet/bin/hyphanet start --node t1
    hyphanet/bin/hyphanet info
    hyphanet/bin/hyphanet stop --node t1

### Installers

The installers bring their own Java and add menu entries with icons: **Hyphanet** (starts the node
if needed and opens the web interface) and **Hyphanet Stop**. They also add a command line launcher
called `hyphanet-cli`. Without arguments it shows the help, and with arguments it runs them, like
`hyphanet`: `hyphanet-cli list`, `hyphanet-cli start --node hy2`. It sits in the program folder of
the installation, which is not on the `PATH` of your shell.

Without `--node`, an installed program uses the folder of your user: `~/.local/share/hyphanet`
(Linux), `~/Library/Application Support/Hyphanet` (macOS) or `%LOCALAPPDATA%\Hyphanet` (Windows).
`list`, `info` and `destroy` look only at the workspace, so that default node is not shown by them
and cannot be deleted by them.

### What was tested

| Package | State |
| --- | --- |
| `make install` and all `make` commands above | tested with three nodes at the same time |
| Portable archive on Linux (`bin/hyphanet`) | tested: create, list, start, info, stop and destroy |
| `bin/hyphanet.cmd` on Windows | not run yet |
| Installers (.deb, .rpm, .dmg, .exe) and `hyphanet-cli` | not tested yet |

## Web interface

The web interface has one theme, Modern: sidebar menu, status bar that stays in view, light and
dark mode that follows your system, and a layout that works on small screens. It uses no files from
outside the node. Details are in [MODERNIZATION.md](MODERNIZATION.md).

With the WebSocket bridge running (see below), the pages also update by themselves: the peer bar,
the alert counter, the queue progress and a notification when something new happens, without
reloading the page. Without the bridge the pages work as before.

## WebSocket bridge (optional)

The bridge is a small separate program that lets browsers and scripts talk to the node's FCP port
over a WebSocket. The node itself is not changed. `make start` (and `hyphanet start`) start it after
the node, and `make stop` stops it before the node. You can also control it alone:

    make bridge-start     # also: make bridge-stop, make bridge-status

The first start creates `conf/wsbridge.conf` of the node (for example
`~/hyphanet-workspace/default/conf/wsbridge.conf`) with a random access token (owner-only
permissions). Logs go to `logs/wsbridge-<date>.log`. Each node has its own bridge on its own port
(`BRIDGE_PORT`).

### Use it from the web interface

The address you open in the browser must be in `allowedOrigins`. Restart the bridge after changing it:

    allowedOrigins=http://127.0.0.1:8888,http://localhost:8888

For a node on other ports, use its own web port, for example `http://127.0.0.1:8889`. After that,
pages update by themselves: the peer bar, the alert counter, the queue progress and notifications.
The node puts the bridge address and token into the pages of full-access clients, and the browser
connects without any setup.

### Use it from a script

Connect to `ws://127.0.0.1:9482/fcp` (the port of your node) with any WebSocket client. No Origin
header is needed; the token is.

1. Send `{"t":"auth","app":"<token>"}`. The bridge answers `{"t":"ready","session":"...",...}`.
2. Send FCP messages as JSON: `{"t":"fcp","id":1,"name":"ClientHello","fields":{...}}`. Ids count up from 1.
3. Events come back as `{"t":"fcp","seq":1,"name":"NodeHello","fields":{...}}`.
4. Acknowledge events with `{"t":"ack","n":<seq>}`. If the connection drops, reconnect with
   `"session"` and `"ack"` in the first frame within `resumeSeconds` and nothing is lost.
5. Files travel as `chunk` frames of up to 32 KiB after a message that has `"chunks":N`.

The complete protocol is in [MODERNIZATION.md](MODERNIZATION.md).

### Settings in `wsbridge.conf`

| Setting | Default | Meaning |
| --- | --- | --- |
| `bind`, `port`, `path` | `127.0.0.1`, `9482`, `/fcp` | where the bridge listens |
| `fcpHost`, `fcpPort` | `127.0.0.1`, `9481` | where the node's FCP is |
| `token` | random | the access token, at least 32 characters |
| `allowedOrigins` | the web address of the node | web pages allowed to connect, comma separated |
| `maxPendingBytes` | 16 MiB | largest message with data, up to 256 MiB |
| `maxConnections` | 8 | clients at the same time |
| `idleTimeoutSeconds` | 300 | closes a silent connection |
| `resumeSeconds` | 60 | how long a dropped session can be resumed |
| `tlsKeystore`, `tlsKeystorePassword` | empty | needed to listen on a non-local address (`wss://`) |

### Security

- Local only by default. A non-local `bind` is refused unless `tlsKeystore` is set.
- Login comes first, the token is compared in constant time, and a wrong token is closed with code 4001.
- Keep `bind=127.0.0.1` and keep `allowedOrigins` to your own interface address: anyone who can
  read the source of a full-access page can read the token.
- The bridge has not had a security review yet.

## Testing

    make test

To run only some tests, use Gradle directly, for example

    ./gradlew test --tests '*M3UFilterTest'

`NewPacketFormatTest.testLostLastAck` failed once in a full run and passed when run alone. If it
fails, run it again on its own before looking for a cause.

### Run your changes as node

`make install` followed by `make restart` runs your build (add `NODE=name` for a node other than
`default`).

To override values set in `build.gradle` put them into [the file](https://docs.gradle.org/8.14.3/userguide/build_environment.html)
`gradle.properties` in the format `variable = value`. For instance:

    org.gradle.parallel = true
    org.gradle.daemon = true
    org.gradle.jvmargs=-Xms256m -Xmx1024m
    org.gradle.configureondemand=true

    tasks.withType(Test)  {
      maxParallelForks = Runtime.runtime.availableProcessors()
    }

## Contributing

See our [contributor guidelines](CONTRIBUTING.md).

### Get in contact

* Ask the [development mailing list](https://www.hyphanet.org/pages/help.html#mailing-lists)
  or join us in [IRC](https://web.libera.chat/?nick=Rabbit|?#freenet) - `#freenet` on
  `irc.libera.chat`.
* You can file problems in the [bug tracker](https://freenet.mantishub.io/my_view_page.php).

## Add a new dependency

All dependencies must be available via Hyphanet, so it must be added to
dependencies.properties.

- Add it to build.gradle dependencies *and* dependencyVerification.
  Run `./gradlew jar --debug` to find files that fail the
  verification.
- fcpupload {dependencyfile.jar}
- add it to all installers: wininstaller-innosetup, java_installer, mactray. Search for `jna-platform` to find out where to put and register the dependency.
- add dependency and the CHK to `dependencies.properties`.
- update `scripts/update.sh` and `res/wrapper.conf` and `res/unix/run.sh` in java_installer to include the dependency.

With the example of pebble: The filename is just the jarfile. The key is what fcpupload returns. Size is `wc -c filename.jar`, sha256 is `sha256sum filename.jar`, order is where it should be put in `wrapper.conf` in wrapper.java.classpath.

```
pebble.version=3.1.5
pebble.filename=pebble-3.1.5.jar
pebble.filename-regex=pebble-*.jar
pebble.key=CHK@y~p8HMUVXmVgfSnrmUyu2UNXMO9uMDHS5nwo2YuOKvw,yzwLFP0GXa8RjwRpicQCPFKNggDXLkTQKH8nISe0qUY,AAMC--8/pebble-3.1.5.jar
pebble.size=318169
pebble.sha256=85e77f9fd64c0a1f85569db8f95c1fb8e6ef8b296f4d6206440dc6306140c1a1
pebble.type=CLASSPATH
pebble.order=4
```

## Licensing
Hyphanet is under the GPL, version 2 or later - see LICENSE. We use some
code under the Apache license version 2 (mostly apache commons stuff), and some
modified BSD code (Mantissa). All of which is compatible with the GPL, although
arguably ASL2 is only compatible with GPL3. Some plugins are GPL3.
