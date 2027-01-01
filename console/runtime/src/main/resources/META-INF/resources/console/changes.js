(function () {
  'use strict';

  var DRAFT_KEY = 'qlawkus-chat-draft';
  var review = document.querySelector('.changes-review');
  if (!review) {
    return;
  }

  var openRow = null;
  var opener = null;

  function closeOpen(returnFocus) {
    if (openRow && openRow.parentNode) {
      openRow.parentNode.removeChild(openRow);
    }
    var target = opener;
    openRow = null;
    opener = null;
    if (returnFocus && target) {
      target.focus();
    }
  }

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

  function openComment(button) {
    if (opener === button) {
      closeOpen(true);
      return;
    }
    closeOpen(false);

    var lineRow = button.closest('tr');
    var fileCard = button.closest('[data-file]');
    var repo = review.getAttribute('data-repo') || '';
    var file = fileCard ? (fileCard.getAttribute('data-file') || '') : '';
    var line = button.getAttribute('data-line') || '';
    if (!lineRow || !lineRow.parentNode) {
      return;
    }

    var row = make('tr', 'diff-comment-row');
    var cell = make('td');
    cell.colSpan = 5;

    var form = make('form', 'diff-comment-form');
    var field = make('div', 'field');
    var label = make('label', 'field-label', 'Comment on ' + file + ' ' + line);
    var inputId = 'diff-comment-input';
    label.setAttribute('for', inputId);
    var textarea = make('textarea', 'textarea diff-comment-text');
    textarea.id = inputId;
    textarea.rows = 3;
    textarea.placeholder = 'Ask the agent to adjust this line';
    textarea.required = true;
    field.appendChild(label);
    field.appendChild(textarea);

    var actions = make('div', 'actions');
    var submit = make('button', 'btn btn-primary btn-sm', 'Add to chat');
    submit.type = 'submit';
    var cancel = make('button', 'btn btn-secondary btn-sm', 'Cancel');
    cancel.type = 'button';
    actions.appendChild(submit);
    actions.appendChild(cancel);

    form.appendChild(field);
    form.appendChild(actions);
    cell.appendChild(form);
    row.appendChild(cell);

    lineRow.parentNode.insertBefore(row, lineRow.nextSibling);
    openRow = row;
    opener = button;
    textarea.focus();

    cancel.addEventListener('click', function () {
      closeOpen(true);
    });

    form.addEventListener('keydown', function (event) {
      if (event.key === 'Escape') {
        event.preventDefault();
        closeOpen(true);
      }
    });

    form.addEventListener('submit', function (event) {
      event.preventDefault();
      var text = textarea.value.trim();
      if (!text) {
        textarea.focus();
        return;
      }
      var draft = 'In ' + repo + ', ' + file + ' ' + line + ': ' + text;
      try {
        window.sessionStorage.setItem(DRAFT_KEY, draft);
      } catch (ignored) {
        if (window.qlawkusToast) {
          window.qlawkusToast('Could not save the draft in this browser.', 'error');
        }
        return;
      }
      window.location.assign('/console/chat');
    });
  }

  review.addEventListener('click', function (event) {
    var button = event.target.closest('.diff-comment-btn');
    if (button) {
      openComment(button);
    }
  });
})();
