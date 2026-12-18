'use strict';

/**
 * Thrown when a chip did not respond or finish in time, as opposed to a failed
 * bus transfer. Every driver and connection timeout carries
 * `code === 'ETIMEDOUT'`; timeouts that have no chip-specific error class are
 * also `instanceof TimeoutError`.
 */
class TimeoutError extends Error {
    /** @param {string} message - Description of what timed out. */
    constructor(message) {
        super(message);
        this.name = 'TimeoutError';
        this.code = 'ETIMEDOUT';
    }
}

/**
 * Mark a chip-specific error as a timeout without changing its class.
 * @template {Error} E
 * @param {E} err
 * @returns {E} The same error, with `code` set to `'ETIMEDOUT'`.
 */
function asTimeout(err) {
    err.code = 'ETIMEDOUT';
    return err;
}

module.exports = { TimeoutError, asTimeout };
