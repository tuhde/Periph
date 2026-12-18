'use strict';

/** Minimum time between two onError calls for one driver instance. */
const REPORT_INTERVAL_MS = 1000;

const _lastReport = new WeakMap();

/**
 * Record a failure from work a driver does in the background.
 *
 * `owner.lastError` is always set. `owner.onError`, if the application assigned
 * a function to it, is called at most once per second, so a 5 ms poll loop on a
 * dead bus does not flood the caller.
 *
 * @param {object} owner - The driver instance the work belongs to.
 * @param {Error} err - The failure.
 */
function report(owner, err) {
    owner.lastError = err;
    if (typeof owner.onError !== 'function') return;
    const now = Date.now();
    const last = _lastReport.get(owner);
    if (last !== undefined && now - last < REPORT_INTERVAL_MS) return;
    _lastReport.set(owner, now);
    try {
        owner.onError(err);
    } catch (_) {
        // A throwing error handler must not take the process down either.
    }
}

/**
 * Wrap a function that runs without a caller to reject to: an interrupt poll
 * timer, an edge handler, an asGpio() facade. A throw or rejection is passed to
 * {@link report} and the returned promise always resolves.
 *
 * @param {object} owner - The driver instance the work belongs to.
 * @param {function} fn - Sync or async function; must return its promise, if any.
 * @returns {function(...*): Promise<void>}
 */
function guard(owner, fn) {
    return async (...args) => {
        try {
            await fn(...args);
        } catch (err) {
            report(owner, err);
        }
    };
}

module.exports = { guard, report };
