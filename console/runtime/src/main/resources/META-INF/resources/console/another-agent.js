/* The files of another agent: what they hold is listed for the owner to pick from, and only the ids of what is picked go
   back, with the digest of the archive that was shown. Another choice of file drops the list. Every text comes from that
   archive, so all of it is set as text and never as markup. */
(() => {
    const form = document.getElementById("other-form");
    if (!form) return;

    const API = "/api/admin/import/foreign";
    const result = document.getElementById("other-result");
    const found = document.getElementById("other-found");
    const notes = document.getElementById("other-notes");
    const count = document.getElementById("other-count");
    const go = found.querySelector("[type=submit]");
    let shown = null;

    function node(name, className, ...content) {
        const created = document.createElement(name);
        if (className) created.className = className;
        created.append(...content);
        return created;
    }

    function say(kind, ...content) {
        result.replaceChildren(node("div", "result-msg " + kind, ...content));
    }

    function plural(number, one, many) {
        return number + " " + (number === 1 ? one : many);
    }

    async function send(button, path, request) {
        const controls = [...form.elements, go];
        controls.forEach(control => control.disabled = true);
        button.classList.add("is-busy");
        try {
            const response = await fetch(path, {method: "POST", ...request});
            const body = await response.json().catch(() => ({}));
            if (response.ok) return body;
            say("result-err", body.error || "The agent answered with status " + response.status + ".");
        } catch (_) {
            say("result-err", "The agent did not answer. Look inside the archive again before you repeat this.");
        } finally {
            controls.forEach(control => control.disabled = false);
            button.classList.remove("is-busy");
        }
        return null;
    }

    function choice(entry, ...content) {
        const box = node("input");
        box.type = "checkbox";
        box.name = "id";
        box.value = entry.id;
        box.disabled = entry.known;
        const text = node("span", "inst-choice-text", ...content);
        if (entry.known) text.append(node("span", "muted inst-choice-where", "Already here"));
        return node("li", "", node("label", "inst-choice", box, text));
    }

    function statement(item) {
        return choice(item, node("span", "other-text", item.text),
            node("span", "muted mono inst-choice-where", item.path + ", line " + item.line));
    }

    function skill(item) {
        const about = [node("span", "inst-choice-name mono", item.name), node("span", "other-text", item.description || "")];
        if (item.scripts.length > 0) about.push(node("span", "inst-choice-where", "Scripts: " + item.scripts.join(", ")));
        return choice(item, ...about, node("span", "muted mono inst-choice-where", item.path));
    }

    function persona(item) {
        return choice(item, node("span", "inst-choice-name", "Make it the persona of this agent"),
            node("span", "other-text other-persona", item.text));
    }

    function fill(part, rows) {
        const section = found.querySelector("[data-part=" + part + "]");
        section.querySelector("ul").replaceChildren(...rows);
        section.hidden = rows.length === 0;
    }

    function list(title, entries) {
        if (entries.length === 0) return [];
        return [node("details", "", node("summary", "", title + ": " + entries.length),
            node("ul", "", ...entries.map(entry => node("li", "", entry.entry + ": " + entry.reason))))];
    }

    function boxes(within) {
        return [...within.querySelectorAll("input[name=id]:not(:disabled)")];
    }

    function tally() {
        const picked = boxes(found).filter(box => box.checked).length;
        go.disabled = picked === 0;
        count.textContent = picked === 0 ? "Nothing is picked yet." : picked + " picked.";
        found.querySelectorAll("[data-part]").forEach(section => {
            const all = section.querySelector("[data-pick-all]");
            if (!all) return;
            const open = boxes(section);
            all.hidden = open.length === 0;
            all.textContent = open.every(box => box.checked) ? "Pick none" : "Pick all";
        });
    }

    function forget() {
        shown = null;
        found.hidden = true;
        result.replaceChildren();
    }

    async function look(archive, button) {
        const preview = await send(button, API + "/preview", {headers: {"Content-Type": "application/zip"}, body: archive});
        if (!preview) return false;
        shown = {archive, digest: preview.digest};
        fill("items", preview.items.map(statement));
        fill("skills", preview.skills.map(skill));
        fill("persona", preview.persona ? [persona(preview.persona)] : []);
        notes.replaceChildren(...list("Cannot come in", preview.refused), ...list("Not read", preview.leftOut));
        tally();
        go.parentElement.hidden = boxes(found).length === 0;
        found.hidden = false;
        return true;
    }

    function outcome(answer) {
        const parts = [];
        if (answer.imported > 0) parts.push(plural(answer.imported, "fact", "facts") + " remembered.");
        if (answer.persona) parts.push("The persona is in use from the next turn.");
        if (answer.unchanged > 0) parts.push(plural(answer.unchanged, "was", "were") + " already here.");
        const message = [answer.complete ? "Done. " : "Some of it failed. Pick it and try again. ", parts.join(" ")];
        if (answer.proposed.length > 0) {
            const link = node("a", "", plural(answer.proposed.length, "skill waits", "skills wait") + " for you");
            link.href = "/console/skills";
            message.push(" ", link, ".");
        }
        answer.failed.forEach(entry => message.push(node("div", "", entry.entry + ": " + entry.reason)));
        answer.notes.forEach(note => message.push(node("div", "", "Note: " + note + ".")));
        return message;
    }

    form.addEventListener("change", forget);
    form.addEventListener("submit", async event => {
        event.preventDefault();
        forget();
        const archive = form.elements.archive.files[0];
        const limit = Number(form.dataset.uploadLimit);
        if (archive.size > limit) {
            say("result-err", "This archive is larger than the " + (limit / 1048576).toFixed(1)
                + " MB the agent accepts. Send fewer files or raise QUARKUS_HTTP_LIMITS_MAX_BODY_SIZE.");
            return;
        }
        if (await look(archive, form.querySelector("button"))) {
            const nothing = go.parentElement.hidden;
            say("result-ok", nothing ? "There is nothing new in this archive." : "Nothing has changed yet. Pick what to keep.");
            found.focus();
        }
    });
    found.addEventListener("change", tally);
    found.addEventListener("click", event => {
        const all = event.target.closest("[data-pick-all]");
        if (!all) return;
        const open = boxes(all.closest("[data-part]"));
        const pick = !open.every(box => box.checked);
        open.forEach(box => box.checked = pick);
        tally();
    });
    found.addEventListener("submit", async event => {
        event.preventDefault();
        const ids = boxes(found).filter(box => box.checked).map(box => box.value);
        const {archive, digest} = shown;
        const body = new FormData();
        body.append("archive", archive, "agent.zip");
        body.append("selection", new Blob([JSON.stringify({digest, ids})], {type: "application/json"}), "selection.json");
        const answer = await send(go, API, {body});
        if (answer) {
            await look(archive, go);
            say(answer.complete ? "result-ok" : "result-err", ...outcome(answer));
        }
        result.scrollIntoView({block: "center"});
    });
})();
