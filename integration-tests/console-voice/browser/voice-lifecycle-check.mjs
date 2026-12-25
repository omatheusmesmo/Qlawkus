import assert from "node:assert/strict";
import { createRequire } from "node:module";
import { after, test } from "node:test";
import { fileURLToPath } from "node:url";

const { chromium } = createRequire(import.meta.url)(process.env.PLAYWRIGHT_INDEX || "playwright");
const resources = new URL("../../../console-voice/runtime/src/main/resources/", import.meta.url);
const browser = await chromium.launch({ executablePath: process.env.CHROMIUM_PATH || undefined });
after(() => browser.close());

async function panel(t) {
    const page = await browser.newPage({ reducedMotion: "reduce" });
    t.after(() => page.close());
    await page.route("https://example.test/", route => route.fulfill({
        path: fileURLToPath(new URL("templates/console/voice-layer.html", resources))
    }));
    await page.goto("https://example.test/");
    await page.evaluate(() => {
        window.requests = [];
        window.sockets = [];
        window.sources = [];
        navigator.mediaDevices.getUserMedia = () => new Promise((resolve, reject) => {
            const track = { live: true, stop() { this.live = false; } };
            requests.push({ track, grant: () => resolve({ getTracks: () => [track] }), reject });
        });
        class AudioNode {
            port = {};
            gain = {};
            connect() {}
            disconnect() {}
        }
        window.AudioWorkletNode = AudioNode;
        window.AudioContext = class {
            audioWorklet = { addModule: () => window.loading || Promise.resolve() };
            createMediaStreamSource(stream) { sources.push(stream); return new AudioNode(); }
            createGain() { return new AudioNode(); }
            createAnalyser() { return new AudioNode(); }
            close() {}
        };
        window.WebSocket = class {
            static OPEN = 1;
            readyState = 1;
            constructor() {
                sockets.push(this);
                queueMicrotask(() => this.emit({ type: "ready" }));
            }
            emit(event) { this.onmessage({ data: JSON.stringify(event) }); }
            send(raw) {
                const message = JSON.parse(raw);
                if (message.type !== "text") return;
                this.emit({ type: "transcript", turn: 1, typed: true, text: message.text });
                this.emit({ type: "text", turn: 1, chunk: "Reply " + message.text });
                this.emit({ type: "turn-done", turn: 1 });
            }
            close() { this.readyState = 3; }
        };
    });
    await page.addScriptTag({ path: fileURLToPath(new URL("META-INF/resources/console/voice.js", resources)) });
    await page.evaluate(() => QkVoice.mount(document.querySelector("#voice")));
    await page.click("#voice-toggle");
    return page;
}

test("a grant after Stop releases the microphone without connecting", async t => {
    const page = await panel(t);
    await page.click("#voice-toggle");
    await page.evaluate(() => requests[0].grant());
    assert.deepEqual(await page.evaluate(() => [requests[0].track.live, sockets.length]), [false, 0]);
    assert.equal(await page.textContent("#voice-state"), "Idle");
});

for (const action of ["grant", "reject"]) {
    test("a late " + action + " leaves the new microphone and connection alone", async t => {
        const page = await panel(t);
        await page.click("#voice-toggle");
        await page.click("#voice-toggle");
        await page.evaluate(() => requests[1].grant());
        await page.evaluate(action => requests[0][action](), action);
        assert.deepEqual(await page.evaluate(() => [requests[1].track.live, sockets.length]), [true, 1]);
        await page.click("#voice-toggle");
        assert.equal(await page.evaluate(() => requests[1].track.live), false);
    });
}

test("a worklet that loads after restart cannot attach the previous microphone", async t => {
    const page = await panel(t);
    await page.evaluate(() => {
        window.loading = new Promise(resolve => window.loaded = resolve);
        requests[0].grant();
    });
    await page.click("#voice-toggle");
    await page.click("#voice-toggle");
    await page.evaluate(() => {
        window.loading = null;
        requests[1].grant();
    });
    await page.evaluate(() => loaded());
    assert.deepEqual(await page.evaluate(() => [sources.length, sockets.length]), [1, 1]);
});

test("turn one belongs to its own socket after restart", async t => {
    const page = await panel(t);
    for (const [index, text] of ["first", "second"].entries()) {
        if (index) {
            await page.click("#voice-toggle");
            await page.click("#voice-toggle");
        }
        await page.evaluate(i => requests[i].grant(), index);
        await page.fill("#voice-text", text);
        await page.click("#voice-send");
    }
    await page.evaluate(() => sockets[0].emit({ type: "text", turn: 2, chunk: "stale" }));
    assert.deepEqual(await page.locator(".voice-line").allTextContents(),
        ["first", "Reply first", "second", "Reply second"]);
});
