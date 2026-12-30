import assert from "node:assert/strict";
import { after, test } from "node:test";
import { createRequire } from "node:module";
import { fileURLToPath } from "node:url";

const { chromium } = createRequire(import.meta.url)(process.env.PLAYWRIGHT_INDEX || "playwright");
const browser = await chromium.launch({ executablePath: process.env.CHROMIUM_PATH || undefined });
after(() => browser.close());

async function reply(t) {
    const page = await browser.newPage();
    t.after(() => page.close());
    await page.setContent(`<div id="chat-log"></div><div id="chat-error" hidden></div>
        <form id="chat-form" data-endpoint="/api/chat">
        <textarea id="chat-input"></textarea><button id="chat-send"><span id="chat-send-label">Send</span></button></form>`);
    await page.evaluate(() => {
        window.renders = 0;
        window.QkMarkdown = {
            render(node, text) { window.renders++; node.textContent = text; }
        };
        window.stops = 0;
        window.fetch = async url => {
            if (url.endsWith("/cancel")) {
                return new Response("", { status: ++window.stops === 1 ? 404 : 200 });
            }
            return new Response(new ReadableStream({ start(controller) {
                window.feed = (text, end = false) => {
                    controller.enqueue(new TextEncoder().encode(text));
                    if (end) controller.close();
                };
                window.feed('event:session\ndata:{"turnId":"example"}\n\n');
            }}));
        };
    });
    await page.addScriptTag({ path: fileURLToPath(new URL(
        "../../../console/runtime/src/main/resources/META-INF/resources/console/chat.js", import.meta.url)) });
    await page.fill("#chat-input", "Example question");
    await page.click("#chat-send");
    return page;
}

test("a failed Stop can be retried on the same turn", async t => {
    const page = await reply(t);
    await page.click("#chat-send");
    assert.equal(await page.evaluate(() => stops), 1);
    assert.ok(await page.isVisible("#chat-error"));
    await page.click("#chat-send");
    assert.equal(await page.evaluate(() => stops), 2);
    await page.evaluate(() => feed('data:partial\n\nevent:cancelled\ndata:{}\n\n', true));
    assert.ok(await page.isVisible(".is-stopped"));
    assert.ok(await page.isHidden("#chat-error"));
});

test("EOF without a terminal event preserves and flags the partial answer", async t => {
    const page = await reply(t);
    await page.evaluate(() => feed("data:Step one\n\n", true));
    assert.equal(await page.textContent(".md"), "Step one");
    assert.ok(await page.isVisible(".is-cut"));
    assert.ok(await page.isVisible("#chat-error"));
    assert.ok(await page.isEnabled("#chat-input"));
});

test("a burst renders once per text block and flushes before tools and done", async t => {
    const page = await reply(t);
    await page.evaluate(() => feed("data:a\n\n".repeat(80) +
        'event:tool-start\ndata:{"id":"1","name":"lookup"}\n\ndata:b\n\nevent:done\ndata:{}\n\n', true));
    assert.deepEqual(await page.locator(".md").allTextContents(), ["a".repeat(80), "b"]);
    assert.equal(await page.evaluate(() => renders), 2);
    assert.ok(await page.isHidden("#chat-error"));
});
