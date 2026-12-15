/* Feedback for crew actions. The cancel-crew button posts to /api/admin/crews/{id}/cancel which answers 200
   JSON, while /console/crews action endpoints return 200 HTML with X-Crew-Notice or 4xx JSON with X-Crew-Refresh
   when the live fragment should refresh immediately. Every message is set as text. */
(function () {
  "use strict";

  document.addEventListener("htmx:afterRequest", function (event) {
    var source = event.detail && event.detail.elt;
    var xhr = event.detail && event.detail.xhr;
    if (!source || !xhr) {
      return;
    }
    if (xhr.status === 200) {
      var notice = xhr.getResponseHeader && xhr.getResponseHeader("X-Crew-Notice");
      if (notice && window.qlawkusToast) {
        window.qlawkusToast(notice, "ok");
        return;
      }
      if (source.hasAttribute && source.hasAttribute("data-crew-cancel") && window.qlawkusToast) {
        window.qlawkusToast(source.getAttribute("data-ok") || "Crew cancelled.", "ok");
      }
      return;
    }
    if (xhr.status >= 400 && xhr.getResponseHeader && xhr.getResponseHeader("X-Crew-Refresh") === "true") {
      var live = document.getElementById("crew-live");
      var crewId = live && live.getAttribute("data-crew");
      if (crewId && window.htmx) {
        window.htmx.ajax("GET", "/console/crews/" + encodeURIComponent(crewId) + "/live", {
          target: "#crew-live",
          swap: "outerHTML"
        });
      }
    }
  });
}());
