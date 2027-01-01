(function () {
  'use strict';

  var form = document.getElementById('chat-form');
  var attachmentInput = document.getElementById('chat-attachments');
  var attachButton = document.getElementById('chat-attach');
  var fileList = document.getElementById('chat-files');
  if (!form) {
    return;
  }

  var log = document.getElementById('chat-log');
  var empty = document.getElementById('chat-empty');
  var emptyNode = empty;
  var errorLine = document.getElementById('chat-error');
  var input = document.getElementById('chat-input');
  var send = document.getElementById('chat-send');
  var sendLabel = document.getElementById('chat-send-label');
  var endpoint = form.getAttribute('data-endpoint');
  var mode = form.getAttribute('data-tool-progress') || 'preview';
  var sessionId = form.getAttribute('data-session-id') || '';
  var sessionSelect = document.getElementById('chat-session');
  var sessionForm = document.getElementById('chat-session-form');
  var tierSelect = document.getElementById('chat-tier');
  var planToggle = document.getElementById('chat-plan-toggle');
  var tierKey = 'qlawkus-chat-tier';
  if (sessionSelect && sessionForm) {
    sessionSelect.addEventListener('change', function () {
      sessionForm.requestSubmit();
    });
  }
  function storedTier() {
    try {
      return window.localStorage.getItem(tierKey) || '';
    } catch (ignored) {
      return '';
    }
  }
  function rememberTier(value) {
    try {
      if (value) {
        window.localStorage.setItem(tierKey, value);
      } else {
        window.localStorage.removeItem(tierKey);
      }
    } catch (ignored) {
    }
  }
  function fillTiers(names) {
    if (!tierSelect) {
      return;
    }
    while (tierSelect.firstChild) {
      tierSelect.removeChild(tierSelect.firstChild);
    }
    tierSelect.parentNode.hidden = !names || names.length < 2;
    var fallback = document.createElement('option');
    fallback.value = '';
    fallback.textContent = 'Default';
    tierSelect.appendChild(fallback);
    (names || []).forEach(function (name) {
      var option = document.createElement('option');
      option.value = name;
      option.textContent = name;
      tierSelect.appendChild(option);
    });
    var chosen = storedTier();
    if (chosen && names && names.indexOf(chosen) >= 0) {
      tierSelect.value = chosen;
    } else {
      tierSelect.value = '';
      if (chosen && names) {
        rememberTier('');
      }
    }
  }
  if (tierSelect) {
    fillTiers(null);
    tierSelect.addEventListener('change', function () {
      rememberTier(tierSelect.value);
    });
    fetch('/api/chat/tiers', { headers: { Accept: 'application/json' }, credentials: 'same-origin' })
      .then(function (response) { return response.ok ? response.json() : { tiers: null }; })
      .then(function (body) { fillTiers(body && body.tiers); })
      .catch(function () { fillTiers(null); });
  }
  var planUrl = '/api/admin/plan/' + encodeURIComponent(sessionId || '');
  var planVersion = null;
  function readPlan() {
    if (!planToggle || !sessionId) {
      return Promise.resolve(null);
    }
    return fetch(planUrl, { headers: { Accept: 'application/json' }, credentials: 'same-origin' })
      .then(function (response) { return response.ok ? response.json() : null; })
      .then(function (body) {
        if (body) {
          planToggle.checked = Boolean(body.enabled);
        }
        return body;
      })
      .catch(function () { return null; });
  }
  function planNotShown(error) {
    console.error('The plan could not be shown', error);
  }
  function showNewPlan() {
    readPlan().then(function (body) {
      if (body && body.text && body.version !== planVersion) {
        var message = addMessage('assistant');
        var text = make('div', 'md');
        message.bubble.appendChild(text);
        QkMarkdown.render(text, body.text);
        follow();
      }
      planVersion = body && body.version;
    }).catch(planNotShown);
  }
  if (planToggle && sessionId) {
    readPlan().then(function (body) { planVersion = body && body.version; }).catch(planNotShown);
    planToggle.addEventListener('change', function () {
      var wanted = planToggle.checked;
      planToggle.disabled = true;
      fetch(planUrl, {
        method: wanted ? 'PUT' : 'DELETE',
        headers: { Accept: 'application/json' },
        credentials: 'same-origin'
      })
        .then(function (response) {
          if (!response.ok) {
            throw new Error('plan toggle failed');
          }
          return response.json();
        })
        .then(function (body) {
          planToggle.checked = Boolean(body && body.enabled);
        })
        .catch(function () {
          planToggle.checked = !wanted;
        })
        .finally(function () {
          planToggle.disabled = false;
        });
    });
  }
  var streaming = false;
  var controller = null;
  var turnId = '';
  var stopped = false;
  var stopping = false;
  var stick = true;
  var maxFiles = Number.parseInt(form.getAttribute('data-max-files'), 10) || 3;
  var maxBytes = Number.parseInt(form.getAttribute('data-max-bytes'), 10) || 2 * 1024 * 1024;
  var allowedTypes = /\.(pdf|png|jpe?g)$/i;
  var selected = [];
  var maxRecalled = 160;

  function make(tag, className, text) {
    var node = document.createElement(tag);
    if (className) {
      node.className = className;
    }
    if (text !== undefined) {
      node.textContent = text;
    }
    return node;
  }

  function clear(node) {
    while (node.firstChild) {
      node.removeChild(node.firstChild);
    }
  }

  function nearBottom() {
    return log.scrollHeight - log.scrollTop - log.clientHeight < 60;
  }

  function follow() {
    if (stick) {
      log.scrollTop = log.scrollHeight;
    }
  }

  log.addEventListener('scroll', function () {
    stick = nearBottom();
  });

  function relative(ts) {
    var seconds = Math.round((Date.now() - ts) / 1000);
    if (seconds < 10) {
      return 'just now';
    }
    if (seconds < 60) {
      return seconds + 's ago';
    }
    var minutes = Math.round(seconds / 60);
    if (minutes < 60) {
      return minutes + ' min ago';
    }
    var hours = Math.round(minutes / 60);
    if (hours < 24) {
      return hours + ' h ago';
    }
    return new Date(ts).toLocaleString();
  }

  function stamp() {
    var ts = Date.now();
    var node = make('time', 'msg-time', relative(ts));
    node.setAttribute('data-ts', String(ts));
    node.setAttribute('datetime', new Date(ts).toISOString());
    node.title = new Date(ts).toLocaleString();
    return node;
  }

  setInterval(function () {
    var nodes = log.querySelectorAll('time[data-ts]');
    for (var i = 0; i < nodes.length; i++) {
      nodes[i].textContent = relative(Number(nodes[i].getAttribute('data-ts')));
    }
  }, 15000);

  function duration(ms) {
    if (ms < 1000) {
      return Math.round(ms) + ' ms';
    }
    return (ms / 1000).toFixed(1) + ' s';
  }

  function addMessage(role) {
    if (empty && empty.parentNode) {
      empty.parentNode.removeChild(empty);
      empty = null;
    }
    var message = make('div', 'msg msg-' + role);
    var bubble = make('div', 'bubble bubble-' + role);
    var meta = make('div', 'msg-meta');
    meta.appendChild(stamp());
    message.appendChild(bubble);
    message.appendChild(meta);
    log.appendChild(message);
    return { root: message, bubble: bubble, meta: meta };
  }

  var liveStarted = false;
  var history = null;
  var older = null;
  var olderButton = null;
  var historyNote = null;
  var cursor = null;

  /** One row of the memories used. What the fact says is only ever text, never markup. */
  function recalledFact(id) {
    var row = make('li', '');
    return fetch('/api/admin/memory/facts/' + encodeURIComponent(id), { headers: { Accept: 'application/json' } })
      .then(function (response) {
        if (response.status === 404) {
          row.className = 'muted';
          row.textContent = 'Forgotten or corrected since';
          return { node: row, loaded: true };
        }
        if (!response.ok) {
          throw new Error('status ' + response.status);
        }
        return response.json().then(function (fact) {
          var characters = Array.from(fact.text);
          var link = make('a', '', characters.length > maxRecalled
            ? characters.slice(0, maxRecalled).join('') + '...' : fact.text);
          link.href = '/console/memory?fact=' + encodeURIComponent(id);
          row.appendChild(link);
          if (fact.source) {
            row.appendChild(make('span', 'chip mono', fact.source));
          }
          return { node: row, loaded: true };
        });
      })
      .catch(function () {
        row.className = 'muted';
        row.textContent = 'Could not load';
        return { node: row, loaded: false };
      });
  }

  /** The facts active memory gave the model for a reply, read only when the owner opens the line. */
  function recalledLine(ids) {
    if (!ids || !ids.length) {
      return null;
    }
    var details = make('details', 'msg-recalled');
    var list = make('ul', '');
    var asked = false;
    details.appendChild(make('summary', '', ids.length + (ids.length === 1 ? ' memory used' : ' memories used')));
    details.appendChild(list);
    details.addEventListener('toggle', function () {
      if (!details.open || asked) {
        return;
      }
      asked = true;
      list.setAttribute('aria-busy', 'true');
      list.replaceChildren(make('li', 'muted', 'Loading'));
      Promise.all(ids.map(recalledFact)).then(function (rows) {
        list.replaceChildren.apply(list, rows.map(function (row) { return row.node; }));
        asked = rows.every(function (row) { return row.loaded; });
      }).catch(function () {
        list.replaceChildren(make('li', 'muted', 'Could not load'));
        asked = false;
      }).finally(function () {
        list.removeAttribute('aria-busy');
      });
    });
    return details;
  }

  /** Two buttons that mark a reply for the owner. Pressing the one that is on takes the mark away. */
  function marks(session, turn, feedback) {
    var url = '/api/sessions/' + encodeURIComponent(session) + '/turns/' + encodeURIComponent(turn) + '/feedback';
    var rating = feedback ? feedback.rating : null;
    var note = feedback ? feedback.note : null;
    var saving = false;
    var group = make('span', 'msg-marks');
    group.setAttribute('role', 'group');
    group.setAttribute('aria-label', 'Was this reply helpful?');

    function show() {
      Array.from(group.children).forEach(function (button) {
        button.setAttribute('aria-pressed', String(button.getAttribute('data-rating') === rating));
      });
    }

    function save(chosen) {
      var options = { method: 'DELETE', credentials: 'same-origin' };
      if (chosen) {
        options.method = 'PUT';
        options.headers = { 'Content-Type': 'application/json', 'Accept': 'application/json' };
        options.body = JSON.stringify({ rating: chosen, note: note });
      }
      saving = true;
      fetch(url, options).then(function (response) {
        if (response.ok) {
          rating = chosen;
          note = chosen ? note : null;
          clearError();
          show();
        } else {
          showError(response.status === 404 ? 'This reply is no longer in the conversation, so it cannot be marked.'
            : 'Could not save the mark (HTTP ' + response.status + ').');
        }
      }).finally(function () {
        saving = false;
      }).catch(function () {
        showError('Could not save the mark. Check your network and try again.');
      });
    }

    [['helpful', 'Helpful'], ['not_helpful', 'Not helpful']].forEach(function (choice) {
      var button = make('button', 'msg-copy msg-mark', choice[1]);
      button.type = 'button';
      button.setAttribute('data-rating', choice[0]);
      button.addEventListener('click', function () {
        if (!saving) {
          save(rating === choice[0] ? null : choice[0]);
        }
      });
      group.appendChild(button);
    });
    show();
    return group;
  }

  function historyMessage(item) {
    var message = make('div', 'msg msg-' + item.role);
    var bubble = make('div', 'bubble bubble-' + item.role);
    if (item.role === 'assistant') {
      var body = make('div', 'md');
      QkMarkdown.render(body, item.text);
      bubble.appendChild(body);
    } else {
      bubble.textContent = item.text;
    }
    message.appendChild(bubble);
    var recalled = recalledLine(item.recalledFactIds);
    if (recalled) {
      message.appendChild(recalled);
    }
    if (item.role === 'assistant' && item.turnId) {
      var meta = make('div', 'msg-meta');
      meta.appendChild(marks(sessionId, item.turnId, item.feedback));
      message.appendChild(meta);
    }
    return message;
  }

  function historyContainer() {
    if (history) {
      return history;
    }
    history = make('div', 'chat-history');
    history.id = 'chat-history';
    history.setAttribute('aria-live', 'off');
    historyNote = make('p', 'chat-history-note');
    historyNote.id = 'chat-history-note';
    historyNote.hidden = true;
    older = make('div', 'chat-history-items');
    history.appendChild(historyNote);
    history.appendChild(older);
    log.insertBefore(history, log.firstChild);
    return history;
  }

  function offerEarlier() {
    if (olderButton) {
      olderButton.remove();
      olderButton = null;
    }
    if (cursor === null) {
      return;
    }
    olderButton = make('button', 'btn btn-secondary chat-load-earlier', 'Load earlier messages');
    olderButton.id = 'chat-load-earlier';
    olderButton.type = 'button';
    olderButton.addEventListener('click', function () {
      olderButton.disabled = true;
      olderButton.setAttribute('aria-busy', 'true');
      loadHistory(cursor);
    });
    history.insertBefore(olderButton, older);
  }

  function explain(page) {
    var parts = [];
    if (page.compacted) {
      parts.push('Earlier messages were summarized to save context.');
    }
    if (page.truncated) {
      parts.push('Older messages were dropped by the retention limit.');
    }
    historyNote.textContent = parts.join(' ');
    historyNote.hidden = parts.length === 0;
  }

  function showHistory(page, appended) {
    var items = page.messages.slice();
    if (liveStarted && !appended && items.length && items[items.length - 1].role === 'user') {
      items.pop();
    }
    if (!appended && !items.length) {
      return;
    }
    historyContainer();
    if (empty && empty.parentNode && items.length) {
      empty.parentNode.removeChild(empty);
      empty = null;
    }
    var height = log.scrollHeight;
    var fragment = document.createDocumentFragment();
    items.forEach(function (item) {
      fragment.appendChild(historyMessage(item));
    });
    older.insertBefore(fragment, older.firstChild);
    cursor = page.before === null || page.before === undefined ? null : page.before;
    explain(page);
    offerEarlier();
    if (appended) {
      log.scrollTop += log.scrollHeight - height;
    } else {
      follow();
    }
  }

  function loadHistory(before) {
    if (!sessionId || !window.QkMarkdown) {
      return;
    }
    var url = '/api/sessions/' + encodeURIComponent(sessionId) + '/messages?limit=50'
      + (before === undefined ? '' : '&before=' + encodeURIComponent(before));
    fetch(url, { headers: { 'Accept': 'application/json' }, credentials: 'same-origin' })
      .then(function (response) {
        return response.ok ? response.json() : null;
      })
      .then(function (page) {
        if (page && Array.isArray(page.messages)) {
          showHistory(page, before !== undefined);
        } else if (olderButton) {
          olderButton.disabled = false;
          olderButton.removeAttribute('aria-busy');
        }
      })
      .catch(function () {
        if (olderButton) {
          olderButton.disabled = false;
          olderButton.removeAttribute('aria-busy');
        }
      });
  }

  function reloadHistory() {
    if (streaming) {
      return;
    }
    Array.prototype.slice.call(log.children).forEach(function (node) {
      if (node !== emptyNode) {
        log.removeChild(node);
      }
    });
    if (emptyNode && !emptyNode.parentNode) {
      log.appendChild(emptyNode);
    }
    empty = emptyNode;
    history = null;
    older = null;
    olderButton = null;
    historyNote = null;
    cursor = null;
    liveStarted = false;
    loadHistory();
  }

  function copyText(text, button) {
    function done() {
      button.textContent = 'Copied';
      setTimeout(function () {
        button.textContent = 'Copy';
      }, 1500);
    }
    if (navigator.clipboard && navigator.clipboard.writeText) {
      navigator.clipboard.writeText(text).then(done, function () {});
      return;
    }
    var area = make('textarea');
    area.value = text;
    area.setAttribute('readonly', '');
    area.style.position = 'fixed';
    area.style.opacity = '0';
    document.body.appendChild(area);
    area.select();
    try {
      document.execCommand('copy');
      done();
    } catch (e) {
      button.textContent = 'Copy failed';
    }
    document.body.removeChild(area);
  }

  log.addEventListener('click', function (event) {
    var button = event.target.closest ? event.target.closest('.code-copy') : null;
    if (!button || !log.contains(button)) {
      return;
    }
    var code = button.parentNode.querySelector('pre code, pre');
    copyText(code ? code.textContent : '', button);
  });

  function Reply() {
    var message = addMessage('assistant');
    this.root = message.root;
    this.bubble = message.bubble;
    this.meta = message.meta;
    this.current = null;
    this.frame = null;
    this.texts = [];
    this.tools = {};
    this.thinking = make('div', 'thinking');
    this.thinking.appendChild(make('span', 'thinking-label', 'Thinking'));
    for (var i = 0; i < 3; i++) {
      this.thinking.appendChild(make('span', 'thinking-dot'));
    }
    this.bubble.appendChild(this.thinking);
    this.copy = null;
  }

  Reply.prototype.settle = function () {
    if (this.thinking && this.thinking.parentNode) {
      this.thinking.parentNode.removeChild(this.thinking);
    }
    this.thinking = null;
  };

  Reply.prototype.plain = function () {
    var out = [];
    for (var i = 0; i < this.texts.length; i++) {
      out.push(this.texts[i].text);
    }
    return out.join('\n\n');
  };

  Reply.prototype.hasText = function () {
    return this.texts.length > 0;
  };

  Reply.prototype.text = function (chunk) {
    this.settle();
    if (!this.current) {
      this.current = { node: make('div', 'md'), text: '' };
      this.texts.push(this.current);
      this.bubble.appendChild(this.current.node);
    }
    this.current.text += chunk;
    if (this.frame === null) {
      this.frame = requestAnimationFrame(this.flush.bind(this));
    }
  };

  Reply.prototype.flush = function () {
    if (this.frame === null) {
      return;
    }
    cancelAnimationFrame(this.frame);
    this.frame = null;
    QkMarkdown.render(this.current.node, this.current.text);
    this.offerCopy();
    follow();
  };

  Reply.prototype.offerCopy = function () {
    if (this.copy) {
      return;
    }
    var self = this;
    this.copy = make('button', 'msg-copy', 'Copy');
    this.copy.type = 'button';
    this.copy.addEventListener('click', function () {
      copyText(self.plain(), self.copy);
    });
    this.meta.appendChild(this.copy);
  };

  Reply.prototype.toolStart = function (data) {
    if (mode === 'off') {
      return;
    }
    this.flush();
    this.settle();
    this.current = null;
    var card = make('div', 'tool is-running');
    var mark = make('span', 'tool-mark');
    mark.setAttribute('aria-hidden', 'true');
    card.appendChild(mark);
    card.appendChild(make('span', 'tool-name', data.name || 'tool'));
    var time = make('span', 'tool-time');
    var args = null;
    if (data.arguments && mode === 'preview') {
      card.appendChild(make('span', 'tool-detail', data.arguments));
    }
    card.appendChild(time);
    if (data.arguments && mode === 'verbose') {
      args = make('details', 'tool-args');
      args.appendChild(make('summary', '', 'arguments'));
      args.appendChild(make('pre', '', data.arguments));
      card.appendChild(args);
    }
    this.bubble.appendChild(card);
    this.tools[data.id] = { card: card, mark: mark, time: time };
    follow();
  };

  Reply.prototype.toolEnd = function (data) {
    var tool = this.tools[data.id];
    if (!tool) {
      return;
    }
    tool.card.classList.remove('is-running');
    tool.card.classList.add(data.ok ? 'is-ok' : 'is-failed');
    tool.mark.textContent = data.ok ? '✓' : '✗';
    tool.time.textContent = duration(data.durationMs || 0);
    tool.card.setAttribute('data-ms', String(data.durationMs || 0));
    follow();
  };

  Reply.prototype.collapse = function () {
    var children = Array.prototype.slice.call(this.bubble.children);
    var run = [];

    function group() {
      if (!run.length) {
        return;
      }
      var total = 0;
      for (var i = 0; i < run.length; i++) {
        total += Number(run[i].getAttribute('data-ms')) || 0;
      }
      var details = make('details', 'tool-group');
      details.appendChild(make('summary', '', run.length + (run.length === 1 ? ' tool, ' : ' tools, ') +
        duration(total)));
      run[0].parentNode.insertBefore(details, run[0]);
      for (var j = 0; j < run.length; j++) {
        details.appendChild(run[j]);
      }
      run = [];
    }

    for (var k = 0; k < children.length; k++) {
      if (children[k].classList.contains('tool')) {
        run.push(children[k]);
      } else {
        group();
      }
    }
    group();
  };

  Reply.prototype.stopped = function () {
    this.bubble.classList.add('is-stopped');
    var node = make('span', 'msg-stopped', 'Stopped');
    this.meta.insertBefore(node, this.meta.firstChild.nextSibling);
  };

  Reply.prototype.finish = function (summary) {
    this.flush();
    this.settle();
    for (var id in this.tools) {
      if (Object.prototype.hasOwnProperty.call(this.tools, id)) {
        this.tools[id].card.classList.remove('is-running');
      }
    }
    this.collapse();
    if (summary && summary.toolCalls > 0) {
      var label = summary.toolCalls + (summary.toolCalls === 1 ? ' tool, ' : ' tools, ') +
        duration(summary.durationMs || 0);
      var node = make('span', 'msg-summary', label);
      if (summary.inputTokens != null && summary.outputTokens != null) {
        node.title = summary.inputTokens + ' tokens in, ' + summary.outputTokens + ' tokens out';
      }
      this.meta.insertBefore(node, this.meta.firstChild.nextSibling);
    }
    var recalled = recalledLine(summary && summary.recalledFactIds);
    if (recalled) {
      this.root.insertBefore(recalled, this.meta);
    }
    follow();
  };

  function showError(message) {
    errorLine.textContent = message;
    errorLine.hidden = false;
  }

  function clearError() {
    errorLine.textContent = '';
    errorLine.hidden = true;
  }

  function setStreaming(on) {
    streaming = on;
    sendLabel.textContent = on ? 'Stop' : 'Send';
    send.title = sendLabel.textContent;
    send.type = on ? 'button' : 'submit';
    fitSend();
    input.disabled = on;
    if (attachButton) attachButton.disabled = on;
    Array.prototype.forEach.call(form.querySelectorAll('.chat-file-remove'), function (button) {
      button.disabled = on;
    });
    form.classList.toggle('is-streaming', on);
    if (!on) {
      input.focus({ preventScroll: true });
    }
  }

  function formatSize(bytes) {
    if (bytes < 1024) {
      return bytes + ' B';
    }
    if (bytes < 1024 * 1024) {
      return Math.round(bytes / 1024) + ' KB';
    }
    return (bytes / (1024 * 1024)).toFixed(1) + ' MB';
  }

  function sameFile(a, b) {
    return a.name === b.name && a.size === b.size && a.lastModified === b.lastModified;
  }

  function renderFiles() {
    if (!fileList) {
      return;
    }
    fileList.textContent = '';
    selected.forEach(function (file) {
      var item = make('li', 'chat-file');
      var name = make('span', 'chat-file-name', file.name);
      name.title = file.name;
      var remove = make('button', 'chat-file-remove', '\u00d7');
      remove.type = 'button';
      remove.setAttribute('aria-label', 'Remove ' + file.name);
      remove.disabled = streaming;
      remove.addEventListener('click', function () {
        selected = selected.filter(function (other) { return other !== file; });
        renderFiles();
        clearError();
        var next = fileList.querySelector('.chat-file-remove');
        (next || attachButton).focus();
      });
      item.appendChild(name);
      item.appendChild(make('span', 'chat-file-size', formatSize(file.size)));
      item.appendChild(remove);
      fileList.appendChild(item);
    });
    fileList.hidden = selected.length === 0;
    fitSend();
  }

  function addFiles(chosen) {
    clearError();
    var problems = [];
    chosen.forEach(function (file) {
      if (selected.some(function (other) { return sameFile(other, file); })) {
        return;
      }
      if (!allowedTypes.test(file.name)) {
        problems.push(file.name + ' is not a PDF, PNG or JPEG.');
      } else if (!file.size) {
        problems.push(file.name + ' is empty.');
      } else if (file.size > maxBytes) {
        problems.push(file.name + ' is larger than ' + formatSize(maxBytes) + '.');
      } else if (selected.length >= maxFiles) {
        problems.push('Attach up to ' + maxFiles + ' files; ' + file.name + ' was left out.');
      } else {
        selected.push(file);
      }
    });
    renderFiles();
    if (problems.length) {
      showError(problems.join(' '));
    }
  }

  function fitSend() {
    send.disabled = !streaming && !input.value.trim() && !selected.length;
  }

  function fitInput() {
    input.style.height = 'auto';
    input.style.height = Math.min(input.scrollHeight, 160) + 'px';
  }

  function statusMessage(status) {
    if (status === 401 || status === 403) {
      return 'Not authorized (' + status + '). Reload the page and sign in again.';
    }
    if (status === 400) {
      return 'The agent rejected that message (400).';
    }
    return 'The agent could not answer (HTTP ' + status + ').';
  }

  function consume(reader, onEvent) {
    var decoder = new TextDecoder('utf-8');
    var pending = '';
    var name = '';
    var data = [];

    function line(text) {
      if (text === '') {
        if (data.length) {
          onEvent(name || 'message', data.join('\n'));
        }
        name = '';
        data = [];
      } else if (text.indexOf('event:') === 0) {
        name = text.substring(6).trim();
      } else if (text.indexOf('data:') === 0) {
        data.push(text.substring(text.charAt(5) === ' ' ? 6 : 5));
      }
    }

    function pump() {
      return reader.read().then(function (result) {
        if (result.done) {
          pending += decoder.decode();
          if (pending) {
            line(pending);
          }
          line('');
          return;
        }
        pending += decoder.decode(result.value, { stream: true });
        var lines = pending.split(/\r\n|\r|\n/);
        pending = lines.pop();
        for (var i = 0; i < lines.length; i++) {
          line(lines[i]);
        }
        return pump();
      });
    }

    return pump();
  }

  function parse(payload) {
    try {
      return JSON.parse(payload);
    } catch (e) {
      return null;
    }
  }

  function stop() {
    if (!streaming || stopped || stopping) {
      return;
    }
    clearError();
    if (turnId) {
      stopping = true;
      var active = controller;
      function rejected() {
        if (active === controller && !stopped) {
          stopping = false;
          showError('Could not stop this reply. Press Stop to try again.');
        }
      }
      fetch(endpoint + '/turns/' + turnId + '/cancel', { method: 'POST', credentials: 'same-origin' })
        .then(function (response) {
          if (!response.ok) {
            rejected();
          }
        }, rejected);
    } else if (controller) {
      stopped = true;
      controller.abort();
    }
  }

  function ask(message, files) {
    clearError();
    stick = true;
    stopping = false;
    stopped = false;
    turnId = '';
    controller = new AbortController();
    liveStarted = true;
    var mine = addMessage('user');
    mine.bubble.textContent = files.length
      ? [message, files.map(function (file) { return file.name; }).join(', ')].filter(Boolean).join('\n')
      : message;
    var reply = new Reply();
    follow();
    setStreaming(true);

    var failed = false;
    var summary = null;
    var session = sessionId;

    var headers = { 'Accept': 'text/event-stream' };
    var body;
    if (files.length) {
      headers['X-Qlawkus-Attachments'] = '1';
      body = new FormData();
      body.append('message', message);
      body.append('toolProgress', mode);
      files.forEach(function (file) { body.append('attachments', file); });
    } else {
      headers['Content-Type'] = 'application/json';
      var payload = { message: message, toolProgress: mode };
      if (sessionId) {
        payload.sessionId = sessionId;
      }
      if (tierSelect && tierSelect.value) {
        payload.tier = tierSelect.value;
      }
      body = JSON.stringify(payload);
    }

    fetch(endpoint, {
      method: 'POST',
      credentials: 'same-origin',
      headers: headers,
      body: body,
      signal: controller.signal
    }).then(function (response) {
      if (!response.ok) {
        failed = true;
        var type = response.headers.get('Content-Type') || '';
        if (type.indexOf('application/json') >= 0) {
          return response.json().then(function (detail) {
            showError(detail && detail.error ? detail.error : statusMessage(response.status));
          });
        }
        if (files.length && (response.status === 400 || response.status === 503)
            && type.startsWith('text/plain')) {
          return response.text().then(function (detail) { showError(detail || statusMessage(response.status)); });
        }
        showError(statusMessage(response.status));
        return;
      }
      return consume(response.body.getReader(), function (event, payload) {
        if (event === 'message') {
          reply.text(payload);
          return;
        }
        var body = parse(payload);
        if (!body) {
          return;
        }
        if (event === 'session') {
          turnId = body.turnId || '';
          session = body.id || sessionId;
        } else if (event === 'cancelled') {
          stopped = true;
          clearError();
        } else if (event === 'tool-start') {
          reply.toolStart(body);
        } else if (event === 'tool-end') {
          reply.toolEnd(body);
        } else if (event === 'done') {
          summary = body;
          clearError();
        }
      }).then(function () {
        if (!summary && !stopped) {
          failed = true;
          showError('The stream ended early. This reply may be incomplete.');
        }
      });
    }).catch(function () {
      if (!stopped) {
        failed = true;
        showError('Lost the connection to the agent. Check your network and try again.');
      }
    }).finally(function () {
      reply.finish(summary);
      var worked = Object.keys(reply.tools).length > 0 || (summary && summary.toolCalls > 0);
      if (!reply.hasText() && !worked) {
        if (!failed && !stopped) {
          showError('The agent sent no reply.');
        }
        reply.root.parentNode.removeChild(reply.root);
      } else if (stopped && !summary) {
        reply.stopped();
      } else if (failed) {
        reply.bubble.classList.add('is-cut');
      } else if (session && turnId && reply.hasText()) {
        reply.meta.appendChild(marks(session, turnId, null));
      }
      controller = null;
      turnId = '';
      setStreaming(false);
      follow();
      showNewPlan();
    });
  }

  form.addEventListener('submit', function (event) {
    event.preventDefault();
    var message = input.value.trim();
    var files = selected.slice();
    if (streaming || (!message && !files.length)) {
      return;
    }
    input.value = '';
    selected = [];
    renderFiles();
    fitInput();
    ask(message, files);
  });

  if (attachButton && attachmentInput) {
    attachButton.addEventListener('click', function () {
      attachmentInput.click();
    });
    attachmentInput.addEventListener('change', function () {
      addFiles(Array.from(attachmentInput.files));
      attachmentInput.value = '';
    });
  }

  send.addEventListener('click', function () {
    if (streaming) {
      stop();
    }
  });

  document.addEventListener('keydown', function (event) {
    if (event.key === 'Escape' && streaming && !event.defaultPrevented) {
      event.preventDefault();
      stop();
    }
  });

  input.addEventListener('keydown', function (event) {
    if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
      event.preventDefault();
      form.requestSubmit();
    }
  });

  input.addEventListener('input', function () {
    fitInput();
    fitSend();
  });

  log.addEventListener('click', function (event) {
    var task = event.target.closest('[data-prompt]');
    if (task) {
      input.value = task.getAttribute('data-prompt');
      fitInput();
      fitSend();
      input.focus();
    }
  });
  var draftKey = 'qlawkus-chat-draft';
  try {
    var pendingDraft = window.sessionStorage.getItem(draftKey);
    if (pendingDraft) {
      window.sessionStorage.removeItem(draftKey);
      input.value = input.value ? input.value + '\n' + pendingDraft : pendingDraft;
    }
  } catch (ignored) {
  }
  if (input.value) {
    fitInput();
    input.setSelectionRange(input.value.length, input.value.length);
  }
  fitSend();
  input.focus({ preventScroll: true });
  loadHistory();

  window.QkChat = {
    stopTurn: function () {
      if (streaming) {
        stop();
      }
    },
    reloadHistory: reloadHistory
  };
})();
