'use strict';
/**
 * Conformance test for #975: a bus that fails *after* init must not terminate
 * the process through work a driver does in the background (interrupt poll
 * timers, edge handlers, asGpio() facades), and the error must reach the
 * caller through `onError` / `lastError`.
 *
 * Every exported *Full class with an onInterrupt() is subscribed on a working
 * mock bus, which is then made to fail while its poll timer runs. New drivers
 * are picked up automatically. A source scan additionally checks that every
 * timer and edge handler in the chip drivers goes through guard().
 *
 * Run: node nodejs/tests/conformance/poll_failure_test_unit.js
 */

const { AsyncLocalStorage } = require('async_hooks');
const fs = require('fs');
const path = require('path');

const CHIPS = path.resolve(__dirname, '../../packages/periph/src/chips');

// Poll periods range from 5 ms to seconds; run them all fast.
const realSetInterval = global.setInterval;
global.setInterval = (fn, ms, ...args) => {
    const ctx = als.getStore();
    if (ctx) ctx.timers++;
    const t = realSetInterval(fn, 10, ...args);
    if (ctx) ctx.handles.push(t);
    return t;
};

const als = new AsyncLocalStorage();
const escaped = new Map();
function onEscape(err) {
    const ctx = als.getStore();
    const name = ctx ? ctx.name : '(unattributed)';
    if (!escaped.has(name)) escaped.set(name, String((err && err.message) || err));
}
process.on('unhandledRejection', onEscape);
process.on('uncaughtException', onEscape);

function conn(ctx) {
    const methods = {};
    return new Proxy({}, {
        get(target, key) {
            if (typeof key !== 'string' || key === 'then') return undefined;
            if (key === 'intPin') return null;
            return methods[key] ||= async (...args) => {
                if (ctx.dead) { ctx.failures++; throw new Error('NACK after init'); }
                const n = key === 'read' ? args[0] : args[1];
                return Buffer.alloc(typeof n === 'number' ? n : 64);
            };
        },
    });
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const withTimeout = (p, ms) => {
    let t;
    return Promise.race([p, new Promise((_, rej) => { t = setTimeout(() => rej(new Error('timed out')), ms); })])
        .finally(() => clearTimeout(t));
};

let passed = 0, failed = 0;
function check(label, ok, detail = '') {
    if (ok) { passed++; return; }
    failed++;
    console.log(`FAIL ${label}${detail ? ': ' + detail : ''}`);
}

function* chipFiles() {
    for (const category of fs.readdirSync(CHIPS).sort()) {
        for (const file of fs.readdirSync(path.join(CHIPS, category)).sort()) {
            if (file.endsWith('.js')) yield `${category}/${file}`;
        }
    }
}

function scanSources() {
    const bad = [];
    for (const rel of chipFiles()) {
        fs.readFileSync(path.join(CHIPS, rel), 'utf8').split('\n').forEach((line, i) => {
            const timer = /(?<![.\w])setInterval\((?!guard\()/.test(line) && !/async setInterval\(/.test(line);
            const handler = /_(edge|int)Handler[AB]? = (?!null|guard\()/.test(line);
            const setter = /set value\(v\).*_setPin/.test(line) && !/guard\(/.test(line);
            if (timer || handler || setter) bad.push(`${rel}:${i + 1}: ${line.trim()}`);
        });
    }
    check('every timer, edge handler and asGpio setter goes through guard()',
          bad.length === 0, '\n  ' + bad.join('\n  '));
}

let subscribed = 0, observed = 0;

async function pollClass(rel, cls, C) {
    const ctx = { name: `${rel} ${cls}`, dead: false, failures: 0, timers: 0, handles: [] };
    let driver, reported = null;
    await als.run(ctx, async () => {
        try {
            driver = new C(conn(ctx), conn(ctx), 2457600);
        } catch (_) {
            return;
        }
        if (typeof driver.onInterrupt !== 'function') return;
        // Let init finish (or fail on the zero-filled ID), then pretend it succeeded.
        await withTimeout(Promise.resolve(driver._ready), 3000).catch(() => {});
        driver._ready = Promise.resolve();
        driver.onError = (e) => { reported = e; };
        const before = ctx.timers;
        try {
            await withTimeout(Promise.resolve(driver.onInterrupt(() => {})), 3000);
        } catch (_) {
            return;
        }
        if (ctx.timers === before) return;
        subscribed++;
        ctx.failures = 0;
        ctx.dead = true;
        await sleep(400);
        if (ctx.failures > 0 && driver.lastError) {
            observed++;
            check(`${ctx.name} calls onError`, reported !== null);
        }
    });
    ctx.handles.forEach(clearInterval);
    for (const t of [].concat(driver && driver._pollTimer || [])) { clearInterval(t); clearTimeout(t); }
    if (driver) driver._intCallback = null;
}

async function sweep() {
    const queue = [];
    for (const rel of chipFiles()) {
        for (const [cls, C] of Object.entries(require(path.join(CHIPS, rel)))) {
            if (typeof C === 'function' && /^[A-Z].*Full$/.test(cls)) queue.push([rel, cls, C]);
        }
    }
    await Promise.all(Array.from({ length: 16 }, async () => {
        while (queue.length) await pollClass(...queue.shift());
    }));
    await sleep(300);
    for (const [name, message] of escaped) check(name, false, `escaped: ${message}`);
    check(`${subscribed} drivers polled on a failing bus without an escaped error`,
          subscribed >= 60 && escaped.size === 0);
    check(`${observed} drivers reported the failure through lastError`, observed >= 40);
}

/** The three reproductions from the issue, on both port expanders that have them. */
async function gpioFacades() {
    for (const [file, cls] of [['pcf8574', 'Pcf8574Full'], ['pcf8575', 'Pcf8575Full'], ['mcp23017', 'Mcp23017Full']]) {
        for (const dir of ['in', 'out']) {
            const ctx = { name: `${cls} asGpio ${dir}`, dead: false, failures: 0, timers: 0, handles: [] };
            await als.run(ctx, async () => {
                const chip = new (require(path.join(CHIPS, 'io_expander', file))[cls])(conn(ctx));
                await sleep(50);
                const gpio = (dir === 'out' ? chip.pin(0, 'out') : chip.pin(0)).asGpio();
                await sleep(50);
                ctx.dead = true;
                if (dir === 'out') gpio.value = true;
                await sleep(200);
                check(`${ctx.name} reports through lastError`,
                      chip.lastError && chip.lastError.message === 'NACK after init');
                if (gpio.stop) gpio.stop();
            });
            ctx.handles.forEach(clearInterval);
        }
    }
}

(async () => {
    scanSources();
    await gpioFacades();
    await sweep();
    console.log(`${passed} passed, ${failed} failed (${subscribed} polled, ${observed} observed)`);
    process.exit(failed ? 1 : 0);
})();
