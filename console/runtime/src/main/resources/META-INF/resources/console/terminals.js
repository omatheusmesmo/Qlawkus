/* Read-only live viewer for interactive terminal sessions, backed by xterm.js and
   GET /api/admin/terminals/{id}/stream (SSE). Input is disabled and no send route exists.
   The browser reconnects a broken stream to the same address, which starts again from the first
   line, so the screen is cleared each time a stream opens. */
(function () {
  "use strict";

  var viewer = document.getElementById("terminal-viewer");
  var screen = document.getElementById("terminal-screen");
  var title = document.getElementById("terminal-viewer-title");
  var stateBadge = document.getElementById("terminal-viewer-state");
  var note = document.getElementById("terminal-viewer-note");
  var closeButton = document.getElementById("terminal-viewer-close");
  if (!viewer || !screen || !title || !stateBadge || !note || !closeButton) {
    return;
  }

  var activeSource = null;
  var activeTerminal = null;
  var activeFit = null;
  var observer = null;

  function token(name, fallback) {
    var value = window.getComputedStyle(document.documentElement).getPropertyValue(name).trim();
    return value || fallback;
  }

  function theme() {
    return {
      background: token("--code-bg", "#141218"),
      foreground: token("--code-text", "#e9e6ec"),
      cursor: token("--code-bg", "#141218"),
      selectionBackground: token("--accent-soft", "#4a3219")
    };
  }

  function setState(text, tone) {
    stateBadge.textContent = text;
    stateBadge.className = "pill" + (tone === "ok" ? " pill-ok" : tone === "err" ? " pill-err" : "");
  }

  function setNote(text) {
    if (text) {
      note.textContent = text;
      note.hidden = false;
    } else {
      note.textContent = "";
      note.hidden = true;
    }
  }

  function stop() {
    if (activeSource) {
      activeSource.close();
      activeSource = null;
    }
    if (observer) {
      observer.disconnect();
      observer = null;
    }
    if (activeTerminal) {
      activeTerminal.dispose();
      activeTerminal = null;
    }
    activeFit = null;
    screen.replaceChildren();
  }

  function parseJson(raw) {
    try {
      return JSON.parse(raw);
    } catch (ignored) {
      return null;
    }
  }

  function open(sessionId, command) {
    stop();
    viewer.hidden = false;
    title.textContent = command ? command : sessionId;
    setState("connecting", "run");
    setNote("");

    if (!window.Terminal) {
      setState("unavailable", "err");
      setNote("Terminal viewer script did not load.");
      return;
    }

    var term = new window.Terminal({
      disableStdin: true,
      cursorBlink: false,
      convertEol: true,
      scrollback: 5000,
      fontSize: 13,
      fontFamily: token("--mono", "ui-monospace, SFMono-Regular, Menlo, monospace"),
      theme: theme()
    });
    activeTerminal = term;
    if (window.FitAddon && window.FitAddon.FitAddon) {
      activeFit = new window.FitAddon.FitAddon();
      term.loadAddon(activeFit);
    }
    term.open(screen);
    if (activeFit) {
      activeFit.fit();
      if (window.ResizeObserver) {
        observer = new window.ResizeObserver(function () {
          if (activeFit) {
            activeFit.fit();
          }
        });
        observer.observe(screen);
      }
    }

    var url = "/api/admin/terminals/" + encodeURIComponent(sessionId) + "/stream?offset=0";
    var source = new window.EventSource(url);
    activeSource = source;

    source.addEventListener("open", function () {
      if (activeSource === source) {
        activeTerminal.reset();
        setNote("");
        setState("running", "run");
      }
    });

    source.addEventListener("truncated", function (event) {
      if (activeSource !== source) {
        return;
      }
      var payload = parseJson(event.data);
      if (payload && payload.droppedLines > 0) {
        setNote("Earlier output truncated (" + payload.droppedLines + " lines dropped).");
      }
    });

    source.addEventListener("output", function (event) {
      if (activeSource !== source || !activeTerminal) {
        return;
      }
      var payload = parseJson(event.data);
      if (!payload || !Array.isArray(payload.lines)) {
        return;
      }
      for (var i = 0; i < payload.lines.length; i++) {
        activeTerminal.writeln(String(payload.lines[i]));
      }
    });

    source.addEventListener("end", function (event) {
      if (activeSource !== source) {
        return;
      }
      var payload = parseJson(event.data);
      var status = (payload && payload.status) ? String(payload.status) : "ended";
      setState(status, status === "exited" ? "ok" : "err");
      source.close();
      activeSource = null;
    });

    source.addEventListener("error", function () {
      if (activeSource !== source) {
        return;
      }
      if (source.readyState === window.EventSource.CLOSED) {
        setState("disconnected", "err");
        activeSource = null;
      }
    });
  }

  document.addEventListener("click", function (event) {
    var button = event.target.closest("[data-watch-terminal]");
    if (!button) {
      return;
    }
    var sessionId = button.getAttribute("data-watch-terminal");
    if (!sessionId) {
      return;
    }
    open(sessionId, button.getAttribute("data-terminal-command") || "");
  });

  closeButton.addEventListener("click", function () {
    stop();
    viewer.hidden = true;
  });

  var themeObserver = new window.MutationObserver(function () {
    if (activeTerminal) {
      activeTerminal.options.theme = theme();
    }
  });
  themeObserver.observe(document.documentElement, { attributes: true, attributeFilter: ["data-theme"] });
}());
