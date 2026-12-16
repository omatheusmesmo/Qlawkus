(function (root) {
  var SCRIPT = '/_static/mermaid/dist/mermaid.min.js';
  var FENCE_END = /^(?:`{3,}|~{3,})$/;
  var STYLE_URL = /url\(\s*(?!["']?#)[^)]*\)/gi;
  var STYLE_IMPORT = /@import[^;]*;?/gi;
  var PROTECTED = [
    'secure', 'securityLevel', 'startOnLoad', 'maxTextSize', 'suppressErrorRendering', 'maxEdges',
    'theme', 'themeVariables', 'themeCSS', 'fontFamily', 'altFontFamily', 'htmlLabels', 'flowchart',
    'look', 'layout', 'darkMode', 'logLevel'
  ];
  var SVG_CONFIG = {
    USE_PROFILES: { svg: true, svgFilters: true },
    ADD_TAGS: ['style'],
    FORBID_TAGS: ['foreignObject', 'script', 'iframe', 'object', 'embed', 'image', 'a', 'animate', 'set'],
    FORBID_ATTR: ['onclick', 'onload', 'onerror', 'href', 'xlink:href'],
    RETURN_DOM_FRAGMENT: true
  };

  var MAX_CACHE = 64;
  var cache = {};
  var order = [];
  var latest = new WeakMap();
  var tracked = [];
  var queue = Promise.resolve();
  var loading = null;
  var counter = 0;

  function theme() {
    var explicit = root.document.documentElement.getAttribute('data-theme');
    if (explicit === 'light' || explicit === 'dark') {
      return explicit;
    }
    return root.matchMedia && root.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light';
  }

  function token(name, fallback) {
    var value = root.getComputedStyle(root.document.documentElement).getPropertyValue(name).trim();
    return value || fallback;
  }

  function config(mode) {
    var dark = mode === 'dark';
    return {
      startOnLoad: false,
      securityLevel: 'strict',
      htmlLabels: false,
      flowchart: { htmlLabels: false },
      suppressErrorRendering: true,
      logLevel: 5,
      theme: 'base',
      darkMode: dark,
      fontFamily: token('--font', 'sans-serif').replace(/[^A-Za-z0-9 ,"'_-]/g, ''),
      themeVariables: {
        background: token('--surface', dark ? '#1b1920' : '#ffffff'),
        primaryColor: token('--surface', dark ? '#1b1920' : '#ffffff'),
        primaryTextColor: token('--text', dark ? '#e9e6ec' : '#232027'),
        primaryBorderColor: token('--accent', '#f5821f'),
        secondaryColor: token('--accent-soft', '#fdeedd'),
        tertiaryColor: token('--bg', dark ? '#141218' : '#faf8f6'),
        lineColor: token('--muted', '#5f5a64'),
        textColor: token('--text', dark ? '#e9e6ec' : '#232027'),
        noteBkgColor: token('--accent-soft', '#fdeedd'),
        noteTextColor: token('--text', dark ? '#e9e6ec' : '#232027')
      },
      secure: PROTECTED
    };
  }

  function load() {
    if (root.mermaid) {
      return Promise.resolve(root.mermaid);
    }
    if (!loading) {
      loading = new Promise(function (resolve) {
        var script = root.document.createElement('script');
        script.src = SCRIPT;
        script.onload = function () {
          resolve(root.mermaid || null);
        };
        script.onerror = function () {
          resolve(null);
        };
        root.document.head.appendChild(script);
      });
    }
    return loading;
  }

  function clean(svg) {
    var fragment = root.DOMPurify.sanitize(svg, SVG_CONFIG);
    var styles = fragment.querySelectorAll('style');
    for (var i = 0; i < styles.length; i++) {
      styles[i].textContent = styles[i].textContent.replace(STYLE_IMPORT, '').replace(STYLE_URL, 'none');
    }
    return fragment;
  }

  function build(source, mode) {
    return load().then(function (mermaid) {
      if (!mermaid) {
        return null;
      }
      mermaid.initialize(config(mode));
      var id = 'qkd' + (++counter);
      return Promise.resolve(mermaid.parse(source, { suppressErrors: true })).then(function (valid) {
        if (valid === false) {
          return { error: true };
        }
        return mermaid.render(id, source).then(function (result) {
          return { svg: result.svg };
        });
      }).catch(function () {
        return { error: true };
      });
    });
  }

  function trim() {
    while (order.length > MAX_CACHE) {
      var oldest = -1;
      for (var i = 0; i < order.length; i++) {
        if (cache[order[i]] !== null) {
          oldest = i;
          break;
        }
      }
      if (oldest < 0) {
        return;
      }
      delete cache[order[oldest]];
      order.splice(oldest, 1);
    }
  }

  function request(source, mode, done) {
    var key = mode + '\n' + source;
    if (cache[key] !== undefined) {
      return;
    }
    cache[key] = null;
    order.push(key);
    trim();
    queue = queue.then(function () {
      return build(source, mode);
    }).then(function (result) {
      if (result) {
        cache[key] = result;
        done();
      } else {
        cache[key] = { unavailable: true };
      }
    }, function () {
      cache[key] = { error: true };
      done();
    });
  }

  function closedSources(text) {
    var found = {};
    var tokens = root.marked.lexer(text, { gfm: true });
    for (var i = 0; i < tokens.length; i++) {
      var block = tokens[i];
      if (block.type === 'code' && (block.lang || '').trim().split(/\s+/)[0] === 'mermaid') {
        var lines = block.raw.replace(/\s+$/, '').split('\n');
        if (lines.length > 1 && FENCE_END.test(lines[lines.length - 1].trim())) {
          found[block.text] = true;
        }
      }
    }
    return found;
  }

  function place(shell, entry, mode) {
    var box = root.document.createElement('div');
    box.className = 'md-diagram';
    box.setAttribute('data-diagram-theme', mode);
    shell.replaceWith(box);
    if (entry.error) {
      var note = root.document.createElement('p');
      note.className = 'md-diagram-error';
      note.setAttribute('role', 'note');
      note.textContent = 'This diagram could not be rendered. Its source is shown instead.';
      box.appendChild(note);
      box.appendChild(shell);
    } else {
      box.appendChild(clean(entry.svg));
    }
  }

  function enhance(container, text) {
    if (text.indexOf('mermaid') < 0) {
      return;
    }
    var closed = closedSources(text);
    var shells = container.querySelectorAll('.code-block');
    var mode = theme();
    for (var i = 0; i < shells.length; i++) {
      var code = shells[i].querySelector('pre > code.language-mermaid');
      if (!code) {
        continue;
      }
      var source = code.textContent.replace(/\n$/, '');
      if (!closed[source]) {
        continue;
      }
      var entry = cache[mode + '\n' + source];
      if (entry && entry.unavailable) {
        continue;
      }
      if (entry) {
        place(shells[i], entry, mode);
        track(container, text);
      } else {
        track(container, text);
        request(source, mode, refresh.bind(null, container));
      }
    }
  }

  function track(container, text) {
    latest.set(container, text);
    if (tracked.indexOf(container) < 0) {
      tracked.push(container);
    }
  }

  function refresh(container) {
    var text = latest.get(container);
    if (container.isConnected && typeof text === 'string' && root.QkMarkdown) {
      root.QkMarkdown.render(container, text);
    }
  }

  function rerenderAll() {
    tracked = tracked.filter(function (container) {
      return container.isConnected;
    });
    tracked.forEach(refresh);
  }

  function watchTheme() {
    new root.MutationObserver(rerenderAll).observe(root.document.documentElement,
      { attributes: true, attributeFilter: ['data-theme'] });
    if (root.matchMedia) {
      var query = root.matchMedia('(prefers-color-scheme: dark)');
      if (query.addEventListener) {
        query.addEventListener('change', rerenderAll);
      }
    }
  }

  watchTheme();
  root.QkDiagrams = { enhance: enhance, size: function () { return Object.keys(cache).length; } };
})(window);
