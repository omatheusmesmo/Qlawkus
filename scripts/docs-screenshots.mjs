import { mkdir } from "node:fs/promises";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

/*
 * Regenerates the console screenshots used by site/content/console.adoc, one light and one dark image
 * per page the docs documents, including first-run setup. Not run in CI: the images are committed so
 * the docs build stays deterministic. See "Regenerating the screenshots" in site/content/console.adoc
 * for the command.
 *
 * Environment:
 *   BASE_URL            running agent with the console, default http://localhost:8080
 *   QLAWKUS_USER        default qlawkus
 *   QLAWKUS_PASSWORD    required, the admin password of that instance
 *   PLAYWRIGHT_INDEX    path to playwright's index.mjs when it is not importable as "playwright"
 *   CHROMIUM_PATH       chromium or chrome executable when the bundled browser is missing
 *   OUT_DIR             default site/public/images/console
 *   ONLY                comma-separated page slugs to capture (default: all)
 */
const here = dirname(fileURLToPath(import.meta.url));
const base = (process.env.BASE_URL ?? "http://localhost:8080").replace(/\/$/, "");
const user = process.env.QLAWKUS_USER ?? "qlawkus";
const password = process.env.QLAWKUS_PASSWORD;
const outDir = resolve(process.env.OUT_DIR ?? join(here, "..", "site", "public", "images", "console"));
const executablePath = process.env.CHROMIUM_PATH || undefined;
const playwrightEntry = process.env.PLAYWRIGHT_INDEX;
const only = process.env.ONLY
    ? new Set(process.env.ONLY.split(",").map((s) => s.trim()).filter(Boolean))
    : null;

if (!password) {
    console.error("QLAWKUS_PASSWORD is required");
    process.exit(1);
}

let playwright;
try {
    playwright = await import(playwrightEntry ? pathToFileURL(playwrightEntry).href : "playwright");
} catch {
    console.error("playwright is not importable (set PLAYWRIGHT_INDEX to its index.mjs)");
    process.exit(1);
}

const PAGES = [
    ["overview", "/console"],
    ["setup", "/console/setup"],
    ["first-tasks", "/console/chat"],
    ["chat", "/console/chat"],
    ["sessions", "/console/sessions"],
    ["waiting", "/console/waiting"],
    ["approvals", "/console/approvals"],
    ["permissions", "/console/permissions"],
    ["crews", "/console/crews"],
    ["changes", "/console/changes"],
    ["activity", "/console/activity"],
    ["voice", "/console/chat?mode=voice"],
    ["specialists", "/console/specialists"],
    ["artifacts", "/console/artifacts"],
    ["memory", "/console/memory"],
    ["conversations", "/console/conversations"],
    ["skills", "/console/skills"],
    ["cognition", "/console/cognition"],
    ["config", "/console/config"],
    ["diagnostics", "/console/diagnostics"],
    ["network", "/console/network"],
    ["usage", "/console/usage"],
    ["mcp", "/console/mcp"],
    ["schedule", "/console/schedule"],
].filter(([slug]) => !only || only.has(slug));
const THEMES = ["light", "dark"];
const VIEWPORT = { width: 1280, height: 800 };

const SAMPLE_REPLY = [
    "Here is the plan for the **release checklist**:",
    "",
    "| Step | Owner | Status |",
    "| --- | --- | --- |",
    "| Run the smoke boot | Agent | In progress |",
    "",
    "```bash",
    "scripts/smoke-image.sh ghcr.io/example/agent:dev",
    "```",
    "",
    "```mermaid",
    "graph LR",
    "  A[Smoke boot] --> B[Notes] --> C[Publish]",
    "```",
    "",
    "See the [operations guide](https://example.org/operations) for the details.",
].join("\n");

async function chatWithSampleReply(page) {
    const history = JSON.stringify({
        sessionId: "example",
        messages: [
            { role: "user", text: "Plan the release checklist" },
            { role: "assistant", text: SAMPLE_REPLY, turnId: "example" },
        ],
        before: null,
        compacted: false,
        truncated: false,
    });
    await page.route("**/api/sessions/*/messages*", (route) =>
        route.fulfill({ status: 200, contentType: "application/json", body: history }));
    await page.reload({ waitUntil: "load" });
    await page.waitForSelector(".msg-assistant .md .md-diagram svg");
}

const auth = "Basic " + Buffer.from(`${user}:${password}`).toString("base64");

async function seed() {
    const put = (path, body) =>
        fetch(base + path, {
            method: "POST",
            headers: { Authorization: auth, "Content-Type": "application/json" },
            body: JSON.stringify(body),
        });
    const specialist = await put("/api/admin/specialists", {
        id: "release-notes",
        instructions: "Summarize merged pull requests into user-facing release notes, grouped by area.",
        model: "DEFAULT",
        enabled: true,
    });
    console.log(`seed specialist: ${specialist.status}`);
    const confirmedTemplate = await put("/api/admin/crew-templates", {
        id: "release-audit",
        title: "Audit release readiness",
        placeholders: ["repo", "tag"],
        confirmed: true,
        tasks: [
            {
                name: "gather",
                brief: "Collect merged changes and test status for the repository and tag in Inputs.",
                access: "read",
                tools: ["readFile", "globFiles"],
            },
            {
                name: "verify",
                brief: "Verify changelog completeness from the gathered report.",
                access: "read",
                after: ["gather"],
                requiresSuccess: true,
            },
        ],
    });
    console.log(`seed confirmed crew template: ${confirmedTemplate.status}`);
    const draftTemplate = await put("/api/admin/crew-templates", {
        id: "docs-sync",
        title: "Sync documentation mirror",
        placeholders: ["section"],
        confirmed: false,
        tasks: [
            {
                name: "check",
                brief: "Check site/content for documentation drift in the section named in Inputs.",
                access: "read",
            },
        ],
    });
    console.log(`seed draft crew template: ${draftTemplate.status}`);
    const lifecycle = await put("/api/admin/skills/lifecycle", {});
    console.log(`seed activity: ${lifecycle.status}`);
    const listed = await fetch(base + "/api/sessions", { headers: { Authorization: auth } });
    const sessions = listed.ok ? await listed.json() : [];
    const hasExample = Array.isArray(sessions) && sessions.some((session) => session.title === "Example meeting notes");
    if (!hasExample) {
        const session = await put("/api/sessions", {
            title: "Example meeting notes",
            lifetime: "persistent",
        });
        console.log(`seed session: ${session.status}`);
    } else {
        console.log("seed session: already present");
    }
}

await mkdir(outDir, { recursive: true });
await seed().catch((e) => console.log(`seed skipped: ${e.message}`));

const browser = await playwright.chromium.launch({ executablePath });
let written = 0;
try {
    for (const theme of THEMES) {
        const context = await browser.newContext({
            viewport: VIEWPORT,
            colorScheme: theme,
            reducedMotion: "reduce",
        });
        const page = await context.newPage();
        await page.goto(base + "/console/login", { waitUntil: "load" });
        await page.fill("input[name=username]", user);
        await page.fill("input[name=password]", password);
        await Promise.all([page.waitForURL("**/console**"), page.click("button[type=submit]")]);
        for (const [slug, path] of PAGES) {
            const response = await page.goto(base + path, { waitUntil: "load" }).catch(() => null);
            if (!response || response.status() >= 400) {
                console.log(`skip ${slug}: ${response ? response.status() : "unavailable"}`);
                continue;
            }
            await page.waitForTimeout(1500);
            if (slug === "chat") {
                await chatWithSampleReply(page);
            }
            if (slug === "voice") {
                await page.waitForSelector("#voice-toggle");
            }
            if (slug === "permissions") {
                await page.locator(".permission-why summary").first().click();
            }
            await page.screenshot({ path: join(outDir, `${slug}-${theme}.png`), fullPage: slug === "setup" });
            written++;
        }
        await context.close();
    }
} finally {
    await browser.close();
}
console.log(`wrote ${written} screenshots to ${outDir}`);
