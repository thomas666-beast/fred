# Hyphanet (fred) - the targets shared by Makefile (Gradle 9) and Makefile.origin (Gradle 8).
# Not used alone: Makefile and Makefile.origin set JDK_MAX and WRAPPER, then include this file.
# GNU make (on FreeBSD and OpenBSD: gmake, or use the portable archive, see README.md).


# All nodes live in one workspace folder, one sub-folder per node name. Every command works only
# inside it: pass just the name of the node, for example  make start NODE=hy2
# PREFIX and WORKSPACE given on the command line are ignored on purpose.
override WORKSPACE := $(HOME)/hyphanet-workspace
NODE ?= default

ALLOWED_CHARS := a b c d e f g h i j k l m n o p q r s t u v w x y z \
                 A B C D E F G H I J K L M N O P Q R S T U V W X Y Z \
                 0 1 2 3 4 5 6 7 8 9 - _
strip_allowed = $(if $(1),$(call strip_allowed,$(filter-out $(firstword $(1)),$(1)),$(subst $(firstword $(1)),,$(2))),$(2))
ifneq ($(words $(NODE)),1)
$(error NODE must be one name, for example NODE=hy2)
endif
ifneq ($(call strip_allowed,$(ALLOWED_CHARS),$(NODE)),)
$(error NODE '$(NODE)' may contain only letters, digits, - and _)
endif

override PREFIX := $(WORKSPACE)/$(NODE)
LIB    := $(PREFIX)/lib
DATA   := $(PREFIX)/data
LOGS   := $(PREFIX)/logs
CONF   := $(PREFIX)/conf


# Ports of this node. They are written once by "make install" (only when the files do not exist
# yet), after that change them in data/freenet.ini and conf/. For a second node on the same computer
# use another NODE name and other ports, for example:
#   make install NODE=hy2 FPROXY_PORT=8889 FCP_PORT=9491 BRIDGE_PORT=9492
FPROXY_PORT ?= 8888
FCP_PORT    ?= 9481
BRIDGE_PORT ?= 9482


# Pick the first usable JDK 17 to $(JDK_MAX): JAVA_HOME, the default javac, then the usual folders of
# Linux, FreeBSD, OpenBSD and macOS. Choose one yourself with: make JDK=/path/to/jdk
ifeq ($(origin JDK),undefined)
JDK := $(shell j=$$(command -v javac 2>/dev/null) && j=$$(readlink -f "$$j" 2>/dev/null || echo "$$j"); \
  for d in "$$JAVA_HOME" "$${j%/bin/javac}" /usr/lib/jvm/* /usr/local/openjdk* /usr/local/jdk-* \
  /Library/Java/JavaVirtualMachines/*/Contents/Home /opt/homebrew/opt/openjdk*/libexec/openjdk.jdk/Contents/Home \
  /usr/local/opt/openjdk*/libexec/openjdk.jdk/Contents/Home; do \
  [ -n "$$d" ] && [ -x "$$d/bin/javac" ] || continue; \
  v=$$("$$d/bin/javac" -version 2>&1 | sed 's/[^0-9]*\([0-9][0-9]*\).*/\1/'); \
  if [ "$$v" -ge 17 ] 2>/dev/null && [ "$$v" -le $(JDK_MAX) ]; then echo "$$d"; break; fi; done)
endif
JAVA   := $(JDK)/bin/java
GRADLE := JAVA_HOME="$(JDK)" "$(JAVA)" -Xmx64m -cp $(WRAPPER)/gradle-wrapper.jar org.gradle.wrapper.GradleWrapperMain --no-daemon -q
LAUNCH := "$(JAVA)" -Dhyphanet.home="$(PREFIX)" -jar "$(LIB)/hyphanet.jar"
# Only for "setup": the same, plus the ports that a new install starts with.
SETUP  := "$(JAVA)" -Dhyphanet.home="$(PREFIX)" \
          -Dhyphanet.fproxyPort=$(FPROXY_PORT) \
          -Dhyphanet.fcpPort=$(FCP_PORT) \
          -Dhyphanet.bridgePort=$(BRIDGE_PORT) \
          -jar "$(LIB)/hyphanet.jar"


# Opennet bootstrap nodes
SEEDS_URL  ?= https://raw.githubusercontent.com/hyphanet/java_installer/refs/heads/next/offline/seednodes.fref
SEEDS_FILE ?= seeds/seednodes.fref


.DEFAULT_GOAL := help
.PHONY: help jdk build test install uninstall destroy list info seeds seeds-update check-update update \
        start stop restart status logs dump bridge-start bridge-stop bridge-status \
        portable installer package clean installed old-stop


help:
	@echo "Build ($(GRADLE_NAME), JDK 17 to $(JDK_MAX))"
	@echo "  make build           compile and collect the jar files in build/output"
	@echo "  make test            run all tests"
	@echo "  make jdk             show the JDK that is used"
	@echo "  make clean           remove build output"
	@echo "Nodes (workspace: $(WORKSPACE), this node: NODE=$(NODE))"
	@echo "  make list            list the nodes of the workspace and their status"
	@echo "  make info [NODE=name]  show status, host and ports of one node (or of all nodes)"
	@echo "  make install         build and copy the program to lib/, create conf/ data/ logs/"
	@echo "                       ports of a new install: FPROXY_PORT=$(FPROXY_PORT) FCP_PORT=$(FCP_PORT) BRIDGE_PORT=$(BRIDGE_PORT)"
	@echo "                       (several nodes: use another NODE name and other ports)"
	@echo "  make uninstall       remove lib/ (your node data, settings and logs are kept)"
	@echo "  make destroy NODE=name   stop the node, ask yes/no, delete that node folder permanently"
	@echo "  make seeds           copy seeds/seednodes.fref (opennet bootstrap nodes) into data/"
	@echo "  make seeds-update    download a fresh seeds/seednodes.fref (then commit it)"
	@echo "Updates (from git, the node updates itself only through this)"
	@echo "  make check-update    tell if the upstream branch has new commits"
	@echo "  make update          git pull, rebuild, install and restart the node"
	@echo "Node (add NODE=name, default is 'default')"
	@echo "  make start | stop | restart | status | logs | dump"
	@echo "  (start runs the Java launcher: restarts the node after a crash or hang, one log file per day)"
	@echo "WebSocket bridge (optional, off until started)"
	@echo "  make bridge-start | bridge-stop | bridge-status"
	@echo "Packages (in build/dist)"
	@echo "  make portable        zip and tar.gz for every system with Java 17+ (also FreeBSD, OpenBSD)"
	@echo "  make installer       installer with its own Java for this system (.deb/.rpm, .dmg, .exe)"
	@echo "  make package         both"


jdk:
	@test -n "$(JDK)" && test -x "$(JAVA)" || { echo "No JDK 17 to $(JDK_MAX) found. Install one (for example openjdk 21) or run: make JDK=/path/to/jdk"; exit 1; }
	@echo "JDK $(JDK) ($$("$(JAVA)" -version 2>&1 | head -n 1)), $(GRADLE_NAME)"


build: jdk
	@$(GRADLE) jar copyRuntimeLibs >/dev/null 2>&1 || $(GRADLE) jar copyRuntimeLibs
	@echo "Built: $$(ls build/output/*.jar | wc -l | tr -d ' ') jar files in build/output"


test: jdk
	@$(GRADLE) test
	@echo "All tests passed"


install: build old-stop
	@mkdir -p "$(LIB)"
	@rm -f "$(LIB)"/*.jar
	@cp build/output/* "$(LIB)/"
	@$(SETUP) setup
	@echo "Installed node '$(NODE)' in $(PREFIX). Start it with: make start NODE=$(NODE)"


# A node started by the earlier shell supervisor of this Makefile (data/node.pid) is stopped once.
old-stop:
	@if [ -f "$(DATA)/node.pid" ] && kill -0 "$$(cat "$(DATA)/node.pid")" 2>/dev/null; then \
	    touch "$(DATA)/node.stop"; \
	    [ -f "$(DATA)/node.jvm.pid" ] && kill "$$(cat "$(DATA)/node.jvm.pid")" 2>/dev/null; \
	    i=0; while [ $$i -lt 60 ] && kill -0 "$$(cat "$(DATA)/node.pid")" 2>/dev/null; do sleep 1; i=$$((i+1)); done; \
	    echo "Stopped the node of the earlier shell supervisor"; fi; \
	rm -f "$(DATA)/node.pid" "$(DATA)/node.jvm.pid" "$(DATA)/node.stop"


installed:
	@test -f "$(LIB)/hyphanet.jar" || { echo "Node '$(NODE)' is not installed yet. Run: make install NODE=$(NODE)"; exit 1; }
	@test -x "$(JAVA)" || { echo "No JDK 17 to $(JDK_MAX) found. Run: make JDK=/path/to/jdk"; exit 1; }


list:
	@if [ ! -d "$(WORKSPACE)" ]; then echo "No workspace yet ($(WORKSPACE)). Create a node with: make install NODE=name"; exit 0; fi; \
	n=0; for d in "$(WORKSPACE)"/*/; do \
	    [ -d "$$d" ] || continue; d=$${d%/}; name=$${d##*/}; n=$$((n+1)); \
	    if [ -f "$$d/lib/hyphanet.jar" ] && [ -x "$(JAVA)" ]; then \
	        st=$$("$(JAVA)" -Dhyphanet.home="$$d" -jar "$$d/lib/hyphanet.jar" status 2>&1 | head -n 1); \
	    else st="not installed"; fi; \
	    printf '%-16s %s\n' "$$name" "$$st"; \
	done; \
	[ $$n -gt 0 ] || echo "No nodes in $(WORKSPACE). Create one with: make install NODE=name"


info:
	@if [ "$(origin NODE)" = "file" ]; then set -- "$(WORKSPACE)"/*/; else set -- "$(PREFIX)/"; fi; \
	found=0; for d in "$$@"; do \
	    [ -d "$$d" ] || continue; d=$${d%/}; name=$${d##*/}; found=1; \
	    echo "$$name  ($$d)"; \
	    if [ -f "$$d/lib/hyphanet.jar" ] && [ -x "$(JAVA)" ]; then \
	        ns=$$("$(JAVA)" -Dhyphanet.home="$$d" -jar "$$d/lib/hyphanet.jar" status 2>&1 | head -n 1); \
	        bs=$$("$(JAVA)" -Dhyphanet.home="$$d" -jar "$$d/lib/hyphanet.jar" bridge-status 2>&1 | head -n 1); \
	        fp=$$(sed -n 's/^fproxy\.port=//p' "$$d/data/freenet.ini" 2>/dev/null | head -n 1 | tr -d ' \r'); fp=$${fp:-8888}; \
	        fc=$$(sed -n 's/^fcp\.port=//p' "$$d/data/freenet.ini" 2>/dev/null | head -n 1 | tr -d ' \r'); fc=$${fc:-9481}; \
	        br=$$(sed -n 's/^port=//p' "$$d/conf/wsbridge.conf" 2>/dev/null | head -n 1 | tr -d ' \r'); br=$${br:-9482}; \
	        echo "  node:      $$ns"; \
	        echo "  bridge:    $$bs"; \
	        echo "  ports:     web $$fp = web interface (open http://127.0.0.1:$$fp/ in the browser)"; \
	        echo "             fcp $$fc = FCP, for programs and the bridge"; \
	        echo "             bridge $$br = WebSocket bridge (browser pages, scripts)"; \
	        pids=$$(printf '%s\n%s\n' "$$ns" "$$bs" | sed -n 's/.*java pid \([0-9][0-9]*\).*/\1/p'); \
	        socks=$$(for p in $$pids; do \
	            if command -v ss >/dev/null 2>&1; then ss -ltnp 2>/dev/null | grep "pid=$$p," | awk '{print $$4}'; \
	            else lsof -nP -iTCP -sTCP:LISTEN -a -p $$p 2>/dev/null | awk 'NR>1{print $$9}'; fi; \
	        done | sort -u); \
	        out=""; for s in $$socks; do \
	            p=$${s##*:}; \
	            case "$$p" in "$$fp") l=web;; "$$fc") l=fcp;; "$$br") l=bridge;; *) l=other;; esac; \
	            out="$$out$$s=$$l  "; \
	        done; \
	        echo "  listening: $${out:--}"; \
	    else echo "  not installed"; fi; \
	done; \
	[ $$found -eq 1 ] || echo "No node found in $(WORKSPACE) (see: make list)"


seeds:
	@mkdir -p "$(DATA)"
	@test -f "$(SEEDS_FILE)" || $(MAKE) -f $(SELF) --no-print-directory seeds-update
	@cp "$(SEEDS_FILE)" "$(DATA)/seednodes.fref"
	@echo "Seed nodes copied to $(DATA)/seednodes.fref"


seeds-update:
	@mkdir -p "$(dir $(SEEDS_FILE))"
	@if curl -fsSL -o "$(SEEDS_FILE).tmp" "$(SEEDS_URL)"; then \
	    mv "$(SEEDS_FILE).tmp" "$(SEEDS_FILE)"; echo "Updated $(SEEDS_FILE). Commit it."; \
	else rm -f "$(SEEDS_FILE).tmp"; echo "Could not download $(SEEDS_URL)"; exit 1; fi


check-update:
	@git fetch -q && n=$$(git rev-list --count HEAD..@{u}); \
	if [ "$$n" -gt 0 ]; then echo "$$n new commit(s) upstream. Run: make update"; else echo "Up to date"; fi


update:
	@git pull --ff-only
	@$(MAKE) -f $(SELF) --no-print-directory install
	@$(MAKE) -f $(SELF) --no-print-directory restart


uninstall: old-stop
	@if [ -f "$(LIB)/hyphanet.jar" ]; then $(LAUNCH) bridge-stop >/dev/null; $(LAUNCH) stop; fi
	@rm -rf "$(LIB)"
	@echo "Removed $(LIB). Kept: $(DATA) (node), $(CONF) (settings), $(LOGS) (logs)"


destroy:
	@test "$(origin NODE)" != "file" || { echo "Say which node: make destroy NODE=name (see: make list)"; exit 1; }
	@test -d "$(PREFIX)" || { echo "No node named '$(NODE)' in $(WORKSPACE) (see: make list)"; exit 1; }
	@test ! -L "$(PREFIX)" || { echo "Refusing: $(PREFIX) is a symbolic link"; exit 1; }
	@echo "Stopping the node '$(NODE)' and its bridge"
	@$(MAKE) -f $(SELF) --no-print-directory old-stop
	@if [ -f "$(LIB)/hyphanet.jar" ] && [ -x "$(JAVA)" ]; then \
	    $(LAUNCH) bridge-stop >/dev/null 2>&1 || true; \
	    $(LAUNCH) stop || true; \
	fi
	@echo "This deletes $(PREFIX) permanently: node data, keys, settings and logs."
	@printf "Delete node '$(NODE)'? (yes/no): "; read ans; \
	case "$$ans" in \
	    yes|YES|y|Y) rm -rf "$(PREFIX)"; echo "Deleted $(PREFIX)";; \
	    *) echo "Nothing deleted. $(PREFIX) is kept (the node is stopped)";; \
	esac


start: installed
	@$(LAUNCH) start


stop: installed
	@$(LAUNCH) stop


restart: installed
	@$(LAUNCH) restart


status: installed
	@$(LAUNCH) status || true


logs: installed
	@$(LAUNCH) logs


dump: installed
	@$(LAUNCH) dump


bridge-start: installed
	@$(LAUNCH) bridge-start


bridge-stop: installed
	@$(LAUNCH) bridge-stop


bridge-status: installed
	@$(LAUNCH) bridge-status || true


portable: jdk
	@$(GRADLE) portable >/dev/null 2>&1 || $(GRADLE) portable
	@echo "Built: $$(cd build/dist && ls hyphanet-*-portable.* | tr '\n' ' ')in build/dist"


installer: jdk
	@$(GRADLE) installer
	@echo "Built in build/dist: $$(cd build/dist && ls | grep -v portable | tr '\n' ' ')"


package: portable installer


clean:
	@rm -rf build
	@echo "Removed build output"
