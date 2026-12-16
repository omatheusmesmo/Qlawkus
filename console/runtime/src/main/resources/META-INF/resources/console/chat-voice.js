(function () {
  'use strict';

  var button = document.getElementById('chat-voice');
  var layer = document.getElementById('voice-layer');
  var form = document.getElementById('chat-form');
  if (!button || !layer || !form || typeof layer.showModal !== 'function') {
    return;
  }

  var body = document.getElementById('voice-layer-body');
  var closeButton = document.getElementById('voice-layer-close');
  var endpoint = layer.getAttribute('data-layer');
  var sessionId = form.getAttribute('data-session-id') || '';
  var session = null;
  var loading = null;

  function mount() {
    if (session) {
      return Promise.resolve(session);
    }
    if (loading) {
      return loading;
    }
    var url = endpoint + (sessionId ? '?sessionId=' + encodeURIComponent(sessionId) : '');
    loading = fetch(url, { headers: { 'Accept': 'text/html' }, credentials: 'same-origin' })
      .then(function (response) {
        if (!response.ok) {
          throw new Error('status ' + response.status);
        }
        return response.text();
      })
      .then(function (html) {
        body.innerHTML = html;
        session = window.QkVoice.mount(body.querySelector('#voice'));
        return session;
      })
      .catch(function () {
        body.textContent = 'The voice layer could not be loaded. Close it and try again.';
        return null;
      })
      .then(function (mounted) {
        loading = null;
        return mounted;
      });
    return loading;
  }

  function dropModeParameter() {
    var url = new URL(window.location.href);
    if (url.searchParams.get('mode') === 'voice') {
      url.searchParams.delete('mode');
      window.history.replaceState(null, '', url.pathname + url.search + url.hash);
    }
  }

  function open() {
    if (layer.open) {
      return;
    }
    if (window.QkChat) {
      window.QkChat.stopTurn();
    }
    mount().then(function () {
      if (!layer.open) {
        layer.showModal();
      }
    });
  }

  button.addEventListener('click', open);
  closeButton.addEventListener('click', function () {
    layer.close();
  });

  layer.addEventListener('cancel', function (event) {
    if (session && session.interrupt()) {
      event.preventDefault();
    }
  });

  layer.addEventListener('close', function () {
    if (session) {
      session.stop();
    }
    dropModeParameter();
    if (window.QkChat) {
      window.QkChat.reloadHistory();
    }
    button.focus();
  });

  if (new URLSearchParams(window.location.search).get('mode') === 'voice') {
    open();
  }
})();
