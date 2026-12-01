/* Feedback for cancelling a crew. The cancel button posts to the admin endpoint, which answers 200 with the crew as
   JSON, so the shared handler (which announces 204 and errors only) stays silent on it: this announces the success.
   The live fragment shows the new state at its next poll. The message is set as text. */
(function () {
  "use strict";

  document.addEventListener("htmx:afterRequest", function (event) {
    var source = event.detail && event.detail.elt;
    var xhr = event.detail && event.detail.xhr;
    if (!source || !xhr || xhr.status !== 200 || !source.hasAttribute || !source.hasAttribute("data-crew-cancel")) {
      return;
    }
    if (window.qlawkusToast) {
      window.qlawkusToast(source.getAttribute("data-ok") || "Crew cancelled.", "ok");
    }
  });
}());
