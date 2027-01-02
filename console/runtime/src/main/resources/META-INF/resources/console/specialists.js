(() => {
    "use strict";

    const api = "/api/admin/specialists";
    const templateApi = "/api/admin/crew-templates";
    const catalog = document.getElementById("specialist-catalog");
    const library = document.getElementById("specialist-library");
    const libraryPanel = document.getElementById("specialist-library-panel");
    const status = document.getElementById("specialist-status");
    const form = document.getElementById("specialist-editor");
    const heading = document.getElementById("specialist-editor-heading");
    const id = document.getElementById("specialist-id");
    const description = document.getElementById("specialist-description");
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
    const originNames = {SHIPPED: "Shipped", OVERRIDDEN: "Shipped, changed by you"};
    let availableModels = [];
    let current = null;
    let overridden = false;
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
        overridden = specialist?.origin === "OVERRIDDEN";
        heading.textContent = current ? "Edit " + current : "New specialist";
        id.value = current ?? "";
        id.readOnly = current !== null;
        description.value = specialist?.description ?? "";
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
        remove.hidden = current === null || specialist.origin === "SHIPPED";
        remove.textContent = overridden ? "Restore shipped role" : "Remove specialist";
        save.disabled = busy || model.options.length === 0;
    }

    function emptyState(text) {
        const box = element("div", undefined, "empty-state");
        box.append(element("p", text, "muted"));
        return box;
    }

    function cardButton(text, specialist, action) {
        const button = element("button", text, "btn btn-secondary btn-sm");
        button.type = "button";
        button.setAttribute("aria-label", text + " " + specialist.id);
        button.addEventListener("click", () => {
            if (!busy) action();
        });
        return button;
    }

    function copy(specialist) {
        edit(null);
        heading.textContent = "Copy of " + specialist.id;
        id.value = specialist.id.slice(0, 27) + "-copy";
        description.value = specialist.description ?? "";
        instructions.value = specialist.instructions;
        if (availableModels.includes(specialist.model)) model.value = specialist.model;
        id.focus();
        id.select();
    }

    async function toggle(specialist) {
        busy = true;
        save.disabled = true;
        const action = specialist.enabled ? "Disabled " : "Enabled ";
        try {
            await request("/" + encodeURIComponent(specialist.id), "PUT", {
                id: specialist.id,
                description: specialist.description,
                instructions: specialist.instructions,
                model: specialist.model,
                enabled: !specialist.enabled
            });
            await load(null);
            report(action + specialist.id + ".", false);
        } catch (failure) {
            report(failure.message, true);
        } finally {
            busy = false;
            save.disabled = model.options.length === 0;
        }
    }

    function card(specialist) {
        const item = element("li", undefined, "spec-card");
        const usable = specialist.enabled && availableModels.includes(specialist.model);
        const label = usable ? "Enabled" : specialist.enabled ? "Model restricted" : "Disabled";

        const top = element("div", undefined, "spec-card-top");
        top.append(element("strong", specialist.id, "mono"),
            element("span", label, "pill " + (usable ? "pill-ok" : "pill-err")));

        const meta = element("div", undefined, "spec-card-meta");
        meta.append(element("span", modelNames[specialist.model] ?? specialist.model, "chip"));
        if (originNames[specialist.origin]) meta.append(element("span", originNames[specialist.origin], "chip"));
        if (specialist.tools && specialist.tools.length) {
            meta.append(element("span", "reads " + specialist.tools.join(", "), "chip mono"));
        }
        const offByDefault = specialist.defaultOff && !specialist.enabled && specialist.origin === "SHIPPED";
        if (offByDefault) meta.append(element("span", "Off until you turn it on", "chip"));
        if (specialist.shippedChanged) meta.append(element("span", "Shipped role has changed", "pill pill-warn"));

        const actions = element("div", undefined, "row-actions");
        actions.append(cardButton(specialist.enabled ? "Disable" : "Enable", specialist, () => toggle(specialist)),
            cardButton("Edit", specialist, () => {
                edit(specialist);
                instructions.focus();
            }));
        if (specialist.origin !== "OWNER") actions.append(cardButton("Copy", specialist, () => copy(specialist)));

        item.append(top, meta);
        if (specialist.description) item.append(element("p", specialist.description, "spec-card-title"));
        item.append(element("p", specialist.instructions, "spec-card-body"));
        if (offByDefault) {
            item.append(element("p",
                "This role came switched off. Read what it does before you enable it.",
                "field-hint"));
        }
        if (specialist.score) {
            const score = specialist.score;
            item.append(element("p", score.passed + " of " + score.runs + " test answers right with " + score.model
                + " on " + score.measured, "spec-card-score"));
        }
        item.append(actions);
        return item;
    }

    function cards(specialists) {
        const list = element("ul", undefined, "spec-grid");
        list.append(...specialists.map(card));
        return list;
    }

    function render(specialists) {
        const own = specialists.filter((specialist) => specialist.origin === "OWNER");
        catalog.replaceChildren(own.length ? cards(own)
            : emptyState("Specialists created by you or the agent appear here."));

        const areas = Map.groupBy(specialists.filter((specialist) => specialist.origin !== "OWNER"),
            (specialist) => specialist.area ?? "Other");
        library.replaceChildren(...[...areas.keys()].sort((left, right) => left.localeCompare(right)).flatMap((area) =>
            [element("h3", area, "spec-area"), cards(areas.get(area))]));
        libraryPanel.hidden = areas.size === 0;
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

    function copyTemplate(template) {
        editTemplate(null);
        templateHeading.textContent = "Copy of " + template.id;
        templateId.value = template.id.slice(0, 27) + "-copy";
        templateTitle.value = template.title;
        templatePlaceholders.value = template.placeholders?.length ? template.placeholders.join(", ") : "";
        templateTasks.value = JSON.stringify(template.tasks || [], null, 2);
        templateConfirmed.checked = true;
        templateUnattended.checked = false;
        templateId.focus();
        templateId.select();
    }

    function renderTask(task) {
        const item = element("li", undefined, "spec-task");
        item.append(element("span", task.name, "mono spec-task-name"));
        const access = String(task.access || "read").toLowerCase();
        item.append(element("span", access, "chip spec-access spec-access-" + access));
        if (task.specialist) item.append(element("span", "role " + task.specialist, "chip mono"));
        if (task.tools && task.tools.length) item.append(element("span", "only " + task.tools.join(", "), "chip"));
        if (task.after && task.after.length) item.append(element("span", "after " + task.after.join(", "), "chip"));
        if (task.requiresSuccess) item.append(element("span", "requires success", "chip"));
        return item;
    }

    function renderTemplates(templates) {
        if (!templates.length) {
            templateCatalog.replaceChildren(emptyState("Crew templates saved by you or proposed by the agent appear here."));
            return;
        }

        const list = element("ul", undefined, "spec-grid");
        for (const template of templates) {
            const item = element("li", undefined, "spec-card");

            const shipped = template.origin === "SHIPPED";
            const top = element("div", undefined, "spec-card-top");
            top.append(element("strong", template.id, "mono"),
                element("span", template.confirmed ? "Confirmed" : "Draft",
                    "pill " + (template.confirmed ? "pill-ok" : "pill-warn")));
            const title = element("p", template.title, "spec-card-title");

            const meta = element("div", undefined, "spec-card-meta");
            if (shipped) {
                meta.append(element("span", "Shipped", "chip"));
            }
            if (template.placeholders && template.placeholders.length) {
                for (const placeholder of template.placeholders) {
                    meta.append(element("span", placeholder, "chip mono"));
                }
            } else {
                meta.append(element("span", "No placeholders", "muted"));
            }
            if (template.unattended) {
                meta.append(element("span", "Unattended", "pill pill-warn"));
            }

            const tasks = element("ol", undefined, "spec-tasks");
            for (const task of template.tasks || []) {
                tasks.append(renderTask(task));
            }

            const actionWrap = element("div", undefined, "row-actions");
            if (shipped) {
                const copyBtn = element("button", "Copy", "btn btn-secondary btn-sm");
                copyBtn.type = "button";
                copyBtn.setAttribute("aria-label", "Copy template " + template.id);
                copyBtn.addEventListener("click", () => {
                    if (templateBusy) return;
                    copyTemplate(template);
                });
                actionWrap.append(copyBtn);
            } else {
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
            }

            item.append(top, title, meta, tasks, actionWrap);
            list.append(item);
        }
        templateCatalog.replaceChildren(list);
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
        const restore = overridden;
        const agreed = await window.qlawkusConfirm({
            action: restore ? "Restore shipped role" : "Remove specialist",
            target: current,
            message: restore
                ? "Your changes are removed and the role as shipped takes their place."
                : "The specialist leaves the catalog and the agent can no longer delegate to it."
        });
        if (!agreed || busy) return;
        busy = true;
        save.disabled = true;
        const selected = current;
        try {
            await request("/" + encodeURIComponent(selected), "DELETE");
            await load(null);
            report((restore ? "Restored " : "Removed ") + selected + ".", false);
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
            const body = {
                id: id.value,
                description: description.value,
                instructions: instructions.value,
                model: model.value,
                enabled: enabled.checked
            };
            const saved = current
                ? await request("/" + encodeURIComponent(current), "PUT", body)
                : await request("", "POST", body);
            await load(saved);
            report("Saved " + saved.id + ".", false);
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
