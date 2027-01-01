/* Import of an archive: a trial first, then its report, then the real call. Any change of the form drops the
   trial, so the button that writes always belongs to the report above it. The names in a report come from the
   archive, so everything is set as text and never as markup. */
(() => {
    const form = document.getElementById("import-form");
    if (!form) return;

    const result = document.getElementById("import-result");
    const report = document.getElementById("import-report");
    const passphraseField = document.getElementById("import-passphrase");
    const ENCRYPTED = "age-encryption.org/v1\n";
    const limit = Number(form.dataset.uploadLimit);
    const COLUMNS = [["imported", "Imported"], ["unchanged", "Unchanged"], ["removedCount", "Removed"],
        ["skippedCount", "Skipped"], ["failedCount", "Failed"]];

    function element(name, text, className) {
        const node = document.createElement(name);
        if (text !== undefined) node.textContent = text;
        if (className) node.className = className;
        return node;
    }

    function say(kind, text) {
        result.replaceChildren(element("div", text, "result-msg " + kind));
    }

    async function isEncrypted(file) {
        return !!file && await file.slice(0, ENCRYPTED.length).text() === ENCRYPTED;
    }

    function choices() {
        const data = new FormData(form);
        return {file: data.get("archive"), passphrase: data.get("passphrase"), replace: data.get("mode") === "replace",
            include: data.getAll("include")};
    }

    function payload(choice) {
        if (!choice.encrypted) return {headers: {"Content-Type": "application/zip"}, body: choice.file};
        const body = new FormData();
        body.append("archive", choice.file);
        body.append("passphrase", choice.passphrase);
        return {body};
    }

    function address(choice, extra) {
        const query = new URLSearchParams({mode: choice.replace ? "replace" : "add", ...extra});
        choice.include.forEach(part => query.append("include", part));
        return "/api/admin/import?" + query;
    }

    async function send(choice, extra) {
        const controls = [...form.elements, ...report.querySelectorAll("button")];
        controls.forEach(control => control.disabled = true);
        try {
            const response = await fetch(address(choice, extra), {method: "POST", ...payload(choice)});
            const body = await response.json().catch(() => ({}));
            if (response.ok) return body;
            say("result-err", body.error || "The import failed with status " + response.status + ".");
        } catch (_) {
            say("result-err", "The agent did not answer. Check the archive again before you repeat an import.");
        } finally {
            controls.forEach(control => control.disabled = false);
        }
        return null;
    }

    function total(answer, field) {
        return answer.parts.reduce((sum, part) => sum + part[field], 0);
    }

    function table(answer) {
        const table = element("table", undefined, "tbl");
        const head = table.createTHead().insertRow();
        ["Part", ...COLUMNS.map(column => column[1])].forEach(title => {
            const cell = element("th", title);
            cell.scope = "col";
            head.append(cell);
        });
        const body = table.createTBody();
        answer.parts.forEach(part => {
            const row = body.insertRow();
            row.insertCell().textContent = part.name;
            COLUMNS.forEach(column => row.insertCell().textContent = part[column[0]]);
        });
        const wrap = element("div", undefined, "cog-report-table");
        wrap.append(table);
        return wrap;
    }

    function list(title, count, lines) {
        if (count === 0) return [];
        const details = element("details");
        const items = element("ul");
        lines.forEach(line => items.append(element("li", line)));
        if (count > lines.length) items.append(element("li", "and " + (count - lines.length) + " more"));
        details.append(element("summary", title + ": " + count), items);
        return [details];
    }

    function details(answer) {
        const notes = lines => lines.map(line => line.entry + ": " + line.reason);
        return [...answer.parts.flatMap(part => [
            ...list(part.name + ", failed", part.failedCount, notes(part.failed)),
            ...list(part.name + ", removed", part.removedCount, part.removed),
            ...list(part.name + ", skipped", part.skippedCount, notes(part.skipped))]),
        ...list("Entries with a hidden secret, which now read [redacted]", answer.masked.length, answer.masked),
        ...list("In the archive but not asked for", answer.notAsked.length, answer.notAsked),
        ...list("Entries this release does not know", answer.ignored.length, answer.ignored)];
    }

    function show(answer, ...more) {
        report.replaceChildren(table(answer), ...details(answer), ...more);
        report.hidden = false;
        report.focus();
    }

    async function write(choice, trial) {
        const removed = total(trial, "removedCount");
        if (choice.replace && !await window.qlawkusConfirm({
            action: "Replace", target: choice.file.name,
            message: "What the archive has takes the place of what is here, and " + removed
                + (removed === 1 ? " item is removed." : " items are removed.")
                + " The agent exports itself to a file first."
        })) return;
        const answer = await send(choice, choice.replace ? {confirm: trial.token} : {});
        if (!answer) return;
        const notes = answer.parts.flatMap(part => part.notes).map(note => element("p", "Note: " + note + ".", "muted"));
        if (answer.backup) notes.unshift(element("p", "What was here before is in " + answer.backup, "muted"));
        show(answer, ...notes);
        say(answer.complete ? "result-ok" : "result-err", answer.complete
            ? "Done. " + total(answer, "imported") + " imported, " + total(answer, "removedCount") + " removed."
            : "Some items failed. Import the same archive again to finish.");
    }

    function forget() {
        report.hidden = true;
        report.replaceChildren();
        result.replaceChildren();
    }

    form.addEventListener("change", forget);
    form.elements.archive.addEventListener("change", async () => {
        const file = form.elements.archive.files[0];
        form.elements.passphrase.value = "";
        passphraseField.hidden = !await isEncrypted(file);
    });
    form.addEventListener("submit", async event => {
        event.preventDefault();
        forget();
        const choice = choices();
        if (choice.file.size > limit) {
            say("result-err", "This archive has " + (choice.file.size / 1048576).toFixed(1) + " MB and the agent accepts "
                + (limit / 1048576).toFixed(1) + " MB. Raise QUARKUS_HTTP_LIMITS_MAX_BODY_SIZE and try again.");
            return;
        }
        choice.encrypted = await isEncrypted(choice.file);
        if (choice.encrypted && !choice.passphrase) {
            passphraseField.hidden = false;
            say("result-err", "This archive is encrypted. Enter its passphrase.");
            return;
        }
        const trial = await send(choice, {dryRun: true});
        if (!trial) return;
        if (["imported", "removedCount", "skippedCount"].every(field => total(trial, field) === 0)) {
            show(trial);
            say("result-ok", "Everything in this archive is already here.");
            return;
        }
        const go = element("button", choice.replace ? "Replace" : "Import",
            "btn " + (choice.replace ? "btn-danger" : "btn-primary"));
        go.type = "button";
        go.addEventListener("click", () => void write(choice, trial));
        const actions = element("div", undefined, "actions");
        actions.append(go);
        show(trial, actions);
        say("result-ok", "Nothing has changed yet. This is what the import would do.");
    });
})();
