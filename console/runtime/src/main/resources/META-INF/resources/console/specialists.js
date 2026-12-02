(() => {
    "use strict";

    const api = "/api/admin/specialists";
    const templateApi = "/api/admin/crew-templates";
    const catalog = document.getElementById("specialist-catalog");
    const status = document.getElementById("specialist-status");
    const form = document.getElementById("specialist-editor");
    const heading = document.getElementById("specialist-editor-heading");
    const id = document.getElementById("specialist-id");
    const instructions = document.getElementById("specialist-instructions");
    const model = document.getElementById("specialist-model");
    const enabled = document.getElementById("specialist-enabled");
    const save = document.getElementById("specialist-save");
    const reset = document.getElementById("specialist-new");
    const remove = document.getElementById("specialist-remove");

    const templateCatalog = document.getElementById("crew-template-catalog");
    const templateStatus = document.getElementById("crew-template-status");
    const templateForm = document.getElementById("crew-template-editor");
    const templateHeading = document.getElementById("crew-template-editor-heading");
    const templateId = document.getElementById("crew-template-id");
    const templateTitle = document.getElementById("crew-template-title");
    const templatePlaceholders = document.getElementById("crew-template-placeholders");
    const templateTasks = document.getElementById("crew-template-tasks");
    const templateConfirmed = document.getElementById("crew-template-confirmed");
    const templateUnattended = document.getElementById("crew-template-unattended");
    const templateSave = document.getElementById("crew-template-save");
    const templateConfirmBtn = document.getElementById("crew-template-confirm");
    const templateNew = document.getElementById("crew-template-new");
    const templateRemove = document.getElementById("crew-template-remove");

    const modelNames = {DEFAULT: "Default chain", FALLBACK: "Local fallback", PRIMARY: "Primary", SECONDARY: "Secondary"};
    let availableModels = [];
    let current = null;
    let currentTemplate = null;
    let busy = false;
    let templateBusy = false;

    function report(text, error) {
        status.textContent = text;
        window.qlawkusToast(text, error ? "error" : "ok");
    }

    function reportTemplate(text, error) {
        templateStatus.textContent = text;
        window.qlawkusToast(text, error ? "error" : "ok");
    }

    async function requestUrl(baseUrl, path, method = "GET", body, fallbackError) {
        const options = {method, headers: {"Accept": "application/json"}};
        if (body !== undefined) {
            options.headers["Content-Type"] = "application/json";
            options.body = JSON.stringify(body);
        }
        const response = await fetch(baseUrl + path, options);
        if (!response.ok) {
            const problem = await response.json().catch(() => null);
            throw new Error(problem?.error || fallbackError + " (" + response.status + ").");
        }
        return response.status === 204 ? null : response.json();
    }

    function request(path, method = "GET", body) {
        return requestUrl(api, path, method, body, "The specialist request failed");
    }

    function requestTemplate(path, method = "GET", body) {
        return requestUrl(templateApi, path, method, body, "The crew template request failed");
    }

    function element(tag, text, className) {
        const node = document.createElement(tag);
        if (text !== undefined) node.textContent = text;
        if (className) node.className = className;
        return node;
    }

    function edit(specialist) {
        current = specialist?.id ?? null;
        heading.textContent = current ? "Edit " + current : "New specialist";
        id.value = current ?? "";
        id.readOnly = current !== null;
        instructions.value = specialist?.instructions ?? "";
        enabled.checked = specialist?.enabled ?? true;
        model.replaceChildren();
        for (const tier of availableModels) {
            model.add(new Option(modelNames[tier] ?? tier, tier));
        }
        if (specialist && !availableModels.includes(specialist.model)) {
            model.add(new Option((modelNames[specialist.model] ?? specialist.model) + " (restricted)", specialist.model));
        }
        if (specialist) model.value = specialist.model;
        reset.hidden = current === null;
        remove.hidden = current === null;
        save.disabled = busy || model.options.length === 0;
    }

    function render(specialists) {
        if (!specialists.length) {
            catalog.replaceChildren(element("p", "Specialists created by you or the agent appear here.", "muted"));
            return;
        }

        const table = element("table", undefined, "tbl tbl-stack");
        const headers = table.createTHead().insertRow();
        for (const title of ["Specialist", "Model", "Status", "Actions"]) {
            const cell = element("th", title);
            cell.scope = "col";
            headers.append(cell);
        }

        const rows = table.createTBody();
        for (const specialist of specialists) {
            const row = rows.insertRow();
            const description = row.insertCell();
            description.dataset.label = "Specialist";
            description.append(element("strong", specialist.id, "mono"),
                element("div", specialist.instructions, "specialist-instructions muted"));
            const tier = row.insertCell();
            tier.dataset.label = "Model";
            tier.textContent = modelNames[specialist.model] ?? specialist.model;
            const state = row.insertCell();
            state.dataset.label = "Status";
            const usable = specialist.enabled && availableModels.includes(specialist.model);
            const label = usable ? "Enabled" : specialist.enabled ? "Model restricted" : "Disabled";
            state.append(element("span", label, "pill " + (usable ? "pill-ok" : "pill-err")));
            const actions = row.insertCell();
            actions.dataset.label = "Actions";
            const button = element("button", "Edit", "btn btn-secondary btn-sm");
            button.type = "button";
            button.setAttribute("aria-label", "Edit " + specialist.id);
            button.addEventListener("click", () => {
                if (busy) return;
                edit(specialist);
                instructions.focus();
            });
            actions.append(button);
        }
        catalog.replaceChildren(table);
    }

    function editTemplate(template) {
        currentTemplate = template?.id ?? null;
        templateHeading.textContent = currentTemplate ? "Edit " + currentTemplate : "New crew template";
        templateId.value = currentTemplate ?? "";
        templateId.readOnly = currentTemplate !== null;
        templateTitle.value = template?.title ?? "";
        templatePlaceholders.value = template?.placeholders?.length ? template.placeholders.join(", ") : "";
        templateTasks.value = template?.tasks ? JSON.stringify(template.tasks, null, 2) : "";
        templateTasks.removeAttribute("aria-invalid");
        templateConfirmed.checked = template ? Boolean(template.confirmed) : true;
        templateUnattended.checked = Boolean(template?.unattended);
        templateConfirmBtn.hidden = !template || Boolean(template.confirmed);
        templateNew.hidden = currentTemplate === null;
        templateRemove.hidden = currentTemplate === null;
        templateSave.disabled = templateBusy;
    }

    function describeTask(task) {
        const parts = [String(task.access || "read").toLowerCase()];
        if (task.tools && task.tools.length) parts.push("only " + task.tools.join(", "));
        if (task.after && task.after.length) parts.push("after " + task.after.join(", "));
        if (task.requiresSuccess) parts.push("requires-success");
        return task.name + " (" + parts.join(", ") + ")";
    }

    function renderTemplates(templates) {
        if (!templates.length) {
            templateCatalog.replaceChildren(
                element("p", "Crew templates saved by you or proposed by the agent appear here.", "muted"));
            return;
        }

        const table = element("table", undefined, "tbl tbl-stack");
        const headers = table.createTHead().insertRow();
        for (const title of ["Template", "Placeholders", "Status", "Actions"]) {
            const cell = element("th", title);
            cell.scope = "col";
            headers.append(cell);
        }

        const rows = table.createTBody();
        for (const template of templates) {
            const row = rows.insertRow();
            const summary = row.insertCell();
            summary.dataset.label = "Template";
            const taskSummary = (template.tasks || []).map(describeTask).join("; ");
            summary.append(
                element("strong", template.id, "mono"),
                element("div", template.title),
                element("div", taskSummary, "specialist-instructions muted"));

            const placeholders = row.insertCell();
            placeholders.dataset.label = "Placeholders";
            if (template.placeholders && template.placeholders.length) {
                placeholders.append(element("span", template.placeholders.join(", "), "mono"));
            } else {
                placeholders.append(element("span", "None", "muted"));
            }

            const state = row.insertCell();
            state.dataset.label = "Status";
            state.append(element("span", template.confirmed ? "Confirmed" : "Draft",
                "pill " + (template.confirmed ? "pill-ok" : "pill-warn")));
            if (template.unattended) {
                state.append(" ", element("span", "Unattended", "pill pill-warn"));
            }

            const actions = row.insertCell();
            actions.dataset.label = "Actions";
            const actionWrap = element("div", undefined, "row-actions");
            if (!template.confirmed) {
                const confirmBtn = element("button", "Confirm", "btn btn-primary btn-sm");
                confirmBtn.type = "button";
                confirmBtn.setAttribute("aria-label", "Confirm " + template.id);
                confirmBtn.addEventListener("click", () => confirmTemplateById(template.id));
                actionWrap.append(confirmBtn);
            }
            const editBtn = element("button", "Edit", "btn btn-secondary btn-sm");
            editBtn.type = "button";
            editBtn.setAttribute("aria-label", "Edit template " + template.id);
            editBtn.addEventListener("click", () => {
                if (templateBusy) return;
                editTemplate(template);
                templateTitle.focus();
            });
            actionWrap.append(editBtn);

            const removeBtn = element("button", "Remove", "btn btn-danger btn-sm");
            removeBtn.type = "button";
            removeBtn.setAttribute("aria-label", "Remove template " + template.id);
            removeBtn.addEventListener("click", () => removeTemplateById(template.id));
            actionWrap.append(removeBtn);

            actions.append(actionWrap);
        }
        templateCatalog.replaceChildren(table);
    }

    async function load(specialist) {
        const data = await request("");
        availableModels = data.models;
        render(data.specialists);
        edit(specialist);
        catalog.setAttribute("aria-busy", "false");
    }

    async function loadTemplates(selected) {
        const data = await requestTemplate("");
        renderTemplates(data.templates || []);
        editTemplate(selected);
        templateCatalog.setAttribute("aria-busy", "false");
    }

    async function confirmTemplateById(selectedId) {
        if (templateBusy || !selectedId) return;
        templateBusy = true;
        templateSave.disabled = true;
        try {
            const confirmed = await requestTemplate("/" + encodeURIComponent(selectedId) + "/confirm", "POST");
            await loadTemplates(currentTemplate === selectedId ? confirmed : null);
            reportTemplate("Confirmed " + selectedId + ".", false);
        } catch (failure) {
            reportTemplate(failure.message, true);
        } finally {
            templateBusy = false;
            templateSave.disabled = false;
        }
    }

    async function removeTemplateById(selectedId) {
        if (templateBusy || !selectedId) return;
        const agreed = await window.qlawkusConfirm({
            action: "Remove crew template",
            target: selectedId,
            message: "The crew template is removed and the agent can no longer run it."
        });
        if (!agreed || templateBusy) return;
        templateBusy = true;
        templateSave.disabled = true;
        try {
            await requestTemplate("/" + encodeURIComponent(selectedId), "DELETE");
            await loadTemplates(null);
            reportTemplate("Removed " + selectedId + ".", false);
        } catch (failure) {
            reportTemplate(failure.message, true);
        } finally {
            templateBusy = false;
            templateSave.disabled = false;
        }
    }

    reset.addEventListener("click", () => {
        if (!busy) {
            edit(null);
            id.focus();
        }
    });

    templateNew.addEventListener("click", () => {
        if (!templateBusy) {
            editTemplate(null);
            templateId.focus();
        }
    });

    templateConfirmBtn.addEventListener("click", () => confirmTemplateById(currentTemplate));
    templateRemove.addEventListener("click", () => removeTemplateById(currentTemplate));

    templateTasks.addEventListener("input", () => {
        templateTasks.removeAttribute("aria-invalid");
    });

    remove.addEventListener("click", async () => {
        if (busy || !current) return;
        const agreed = await window.qlawkusConfirm({
            action: "Remove specialist",
            target: current,
            message: "The specialist leaves the catalog and the agent can no longer delegate to it."
        });
        if (!agreed || busy) return;
        busy = true;
        save.disabled = true;
        const selected = current;
        try {
            await request("/" + encodeURIComponent(selected), "DELETE");
            await load(null);
            report("Removed " + selected + ".", false);
        } catch (failure) {
            report(failure.message, true);
        } finally {
            busy = false;
            save.disabled = model.options.length === 0;
        }
    });

    form.addEventListener("submit", async (event) => {
        event.preventDefault();
        if (busy) return;
        busy = true;
        save.disabled = true;
        try {
            const body = {id: id.value, instructions: instructions.value, model: model.value, enabled: enabled.checked};
            if (current) {
                await request("/" + encodeURIComponent(current), "PUT", body);
            } else {
                await request("", "POST", body);
            }
            await load(body);
            report("Saved " + body.id + ".", false);
        } catch (failure) {
            report(failure.message, true);
        } finally {
            busy = false;
            save.disabled = model.options.length === 0;
        }
    });

    templateForm.addEventListener("submit", async (event) => {
        event.preventDefault();
        if (templateBusy) return;
        let parsedTasks;
        try {
            parsedTasks = JSON.parse(templateTasks.value);
        } catch {
            templateTasks.setAttribute("aria-invalid", "true");
            templateTasks.focus();
            reportTemplate("Tasks must be valid JSON.", true);
            return;
        }
        if (!Array.isArray(parsedTasks)) {
            templateTasks.setAttribute("aria-invalid", "true");
            templateTasks.focus();
            reportTemplate("Tasks must be a JSON array.", true);
            return;
        }
        const placeholders = templatePlaceholders.value
            .split(",")
            .map((item) => item.trim())
            .filter(Boolean);
        const body = {
            id: templateId.value,
            title: templateTitle.value,
            placeholders,
            tasks: parsedTasks,
            confirmed: templateConfirmed.checked,
            unattended: templateUnattended.checked
        };
        templateBusy = true;
        templateSave.disabled = true;
        try {
            const saved = currentTemplate
                ? await requestTemplate("/" + encodeURIComponent(currentTemplate), "PUT", body)
                : await requestTemplate("", "POST", body);
            await loadTemplates(saved);
            reportTemplate("Saved " + saved.id + ".", false);
        } catch (failure) {
            reportTemplate(failure.message, true);
        } finally {
            templateBusy = false;
            templateSave.disabled = false;
        }
    });

    load(null).catch((failure) => {
        catalog.setAttribute("aria-busy", "false");
        catalog.replaceChildren();
        report(failure.message, true);
    });

    loadTemplates(null).catch((failure) => {
        templateCatalog.setAttribute("aria-busy", "false");
        templateCatalog.replaceChildren();
        reportTemplate(failure.message, true);
    });
})();