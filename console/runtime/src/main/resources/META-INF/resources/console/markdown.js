(function (root) {
  var LINK_URL = /^(?:https?:|mailto:|#|\/(?!\/))/i;
  var IMAGE_URL = /^(?:data:image\/(?:png|jpeg|gif|webp);base64,[a-z0-9+\/=]*|\/(?!\/)[^\s]*)$/i;
  var MAX_DATA_IMAGE = 100000;
  var REL = 'noopener noreferrer nofollow';

  var FORBIDDEN_TAGS = [
    'style', 'form', 'input', 'button', 'textarea', 'select', 'option', 'svg', 'math', 'picture',
    'source', 'video', 'audio', 'track', 'iframe', 'frame', 'frameset', 'object', 'embed', 'link',
    'meta', 'base', 'script', 'template', 'details', 'summary'
  ];

  var CONFIG = {
    USE_PROFILES: { html: true },
    FORBID_TAGS: FORBIDDEN_TAGS,
    FORBID_ATTR: ['style', 'srcset', 'sizes', 'ping', 'formaction', 'action', 'background', 'poster'],
    ALLOWED_URI_REGEXP: /^(?:https?:|mailto:|#|\/(?!\/)|data:image\/(?:png|jpeg|gif|webp);base64,)/i,
    ALLOW_DATA_ATTR: false,
    ALLOW_UNKNOWN_PROTOCOLS: false,
    SANITIZE_NAMED_PROPS: true,
    RETURN_DOM_FRAGMENT: true
  };

  function ready() {
    return typeof root.marked !== 'undefined' && typeof root.DOMPurify !== 'undefined'
      && root.DOMPurify.isSupported;
  }

  function element(tag, className, text) {
    var node = root.document.createElement(tag);
    if (className) {
      node.className = className;
    }
    if (text) {
      node.textContent = text;
    }
    return node;
  }

  function host(source) {
    try {
      return new URL(source, root.location.href).hostname || 'unknown';
    } catch (e) {
      return 'unknown';
    }
  }

  function imageAsLink(image) {
    var source = image.getAttribute('src') || '';
    var absolute = /^https?:\/\//i.test(source);
    var replacement;
    if (absolute) {
      replacement = element('a', 'md-image-link', '[image: ' + host(source) + ']');
      replacement.setAttribute('href', source);
      replacement.setAttribute('target', '_blank');
      replacement.setAttribute('rel', REL);
    } else {
      replacement = element('span', 'md-image-link', '[image: omitted]');
    }
    image.replaceWith(replacement);
  }

  function keepImage(image) {
    var source = image.getAttribute('src') || '';
    if (!IMAGE_URL.test(source)) {
      return false;
    }
    if (source.indexOf('data:') === 0 && source.length > MAX_DATA_IMAGE) {
      return false;
    }
    return true;
  }

  function secure(fragment) {
    var images = fragment.querySelectorAll('img');
    for (var i = 0; i < images.length; i++) {
      if (keepImage(images[i])) {
        images[i].setAttribute('loading', 'lazy');
        images[i].setAttribute('referrerpolicy', 'no-referrer');
        images[i].removeAttribute('srcset');
      } else {
        imageAsLink(images[i]);
      }
    }
    var links = fragment.querySelectorAll('a');
    for (var j = 0; j < links.length; j++) {
      var link = links[j];
      var href = link.getAttribute('href');
      if (href !== null && !LINK_URL.test(href)) {
        link.removeAttribute('href');
      }
      if (link.hasAttribute('href')) {
        link.setAttribute('target', '_blank');
        link.setAttribute('rel', REL);
      }
    }
    var tables = fragment.querySelectorAll('table');
    for (var k = 0; k < tables.length; k++) {
      var wrap = element('div', 'table-wrap');
      tables[k].replaceWith(wrap);
      wrap.appendChild(tables[k]);
    }
    var blocks = fragment.querySelectorAll('pre');
    for (var m = 0; m < blocks.length; m++) {
      var shell = element('div', 'code-block');
      var copy = element('button', 'code-copy', 'Copy');
      copy.type = 'button';
      copy.setAttribute('aria-label', 'Copy code');
      blocks[m].replaceWith(shell);
      shell.appendChild(copy);
      shell.appendChild(blocks[m]);
    }
    return fragment;
  }

  function plain(container, text) {
    container.replaceChildren();
    var p = element('p', '', text);
    p.style.whiteSpace = 'pre-wrap';
    container.appendChild(p);
  }

  function render(container, text) {
    if (!ready()) {
      plain(container, text);
      return;
    }
    var html = root.marked.parse(text, { gfm: true, breaks: true, async: false });
    var fragment = root.DOMPurify.sanitize(html, CONFIG);
    container.replaceChildren(secure(fragment));
    if (root.QkDiagrams) {
      root.QkDiagrams.enhance(container, text);
    }
  }

  root.QkMarkdown = { render: render, ready: ready };
})(window);
