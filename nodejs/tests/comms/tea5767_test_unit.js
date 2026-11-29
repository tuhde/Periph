'use strict';
const { I2CConnectionMock } = require('../../packages/periph/src/connection/i2c_mock');
const { TEA5767Full } = require('../../packages/periph/src/chips/comms/tea5767');

// Bit constants mirrored from nodejs/packages/periph/src/chips/comms/tea5767.js
// (module-private there, re-declared here to build expected values).
const MUTE = 0x80, SM = 0x40;
const SUD = 0x80, MS = 0x08, MR = 0x04, ML = 0x02;
const STBY = 0x40, BL = 0x20, SMUTE = 0x08, HCC = 0x04, SNC = 0x02;
const PLLREF = 0x80, DTC = 0x40;
const RF = 0x80, BLF = 0x40, STEREO = 0x80;

// Datasheet example: 100 MHz, high side, 32.768 kHz -> N = 12234 = 0x2FCA.
const INIT = [0x2F, 0xCA, 0x50, 0x1E, 0x00];
const INIT_UP = [0x2F, 0xCA, SUD | 0x50, 0x1E, 0x00];   // SUD stays set after an upward seek

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

function status(pll, { rf = true, blf = false, stereo = false, ifCount = 0x37, level = 0 } = {}) {
    return [(rf ? RF : 0) | (blf ? BLF : 0) | ((pll >> 8) & 0x3F), pll & 0xFF,
        (stereo ? STEREO : 0) | ifCount, level << 4, 0x00];
}

function withPll(w, pll) {
    const out = w.slice();
    out[0] = (out[0] & 0xC0) | (pll >> 8);
    out[1] = pll & 0xFF;
    return out;
}

function eq(buf, arr) { return Buffer.from(buf).equals(Buffer.from(arr)); }
function last(conn) { return conn.writes[conn.writes.length - 1]; }
function near(a, b) { return Math.abs(a - b) < 1e-9; }

async function newSensor() {
    const conn = new I2CConnectionMock();
    conn.queueRead(status(0x2FCA));
    const fm = new TEA5767Full(conn);
    await fm.init();
    return { conn, fm };
}

async function rejects(fn) {
    try { await fn(); return false; } catch (e) { return e instanceof RangeError; }
}

async function main() {
    let { conn, fm } = await newSensor();
    checkTrue('init_writes_defaults', conn.writes.length === 1 && eq(conn.writes[0], INIT));
    conn.queueRead(status(0x2FCA));
    checkTrue('frequency_100', (await fm.frequency()) === 100.0);
    conn.queueRead(status(12369));
    checkTrue('frequency_101_1', near(await fm.frequency(), 101.1));

    ({ conn, fm } = await newSensor());
    conn.queueRead(status(10709));
    await fm.setFrequency(87.5);
    checkTrue('set_frequency_87_5', eq(last(conn), withPll(INIT, 10709)));
    checkTrue('set_frequency_range', await rejects(() => fm.setFrequency(110.0)));

    ({ conn, fm } = await newSensor());
    await fm.mute(true);
    checkTrue('mute_true', eq(last(conn), [0x2F | MUTE, 0xCA, 0x50, 0x1E, 0x00]));
    await fm.mute(false);
    checkTrue('mute_false', eq(last(conn), INIT));

    ({ conn, fm } = await newSensor());
    conn.queueRead(status(12369));
    conn.queueRead(status(12369));
    let result = await fm.seek(true);
    let start = 12247;   // 100.1 MHz
    checkTrue('seek_search_write', eq(conn.writes[1], [SM | MUTE | (start >> 8), start & 0xFF, SUD | 0x50, 0x1E, 0x00]));
    checkTrue('seek_clears_sm', eq(conn.writes[2], withPll(INIT_UP, 12369)));
    checkTrue('seek_result', near(result, 101.1));

    ({ conn, fm } = await newSensor());
    conn.queueRead(status(12369));
    conn.queueRead(status(12369));
    await fm.seek(false);
    start = 12222;       // 99.9 MHz
    checkTrue('seek_down_write', eq(conn.writes[1], [SM | MUTE | (start >> 8), start & 0xFF, 0x50, 0x1E, 0x00]));

    ({ conn, fm } = await newSensor());
    conn.queueRead(status(13211, { blf: true }));   // stopped at 108 MHz
    conn.queueRead(status(0x2FCA));
    result = await fm.seek(true);
    checkTrue('seek_band_limit_null', result === null);
    checkTrue('seek_band_limit_retunes', eq(last(conn), INIT_UP));

    ({ conn, fm } = await newSensor());
    await fm.mute(true);
    conn.queueRead(status(12369));
    conn.queueRead(status(12369));
    await fm.seek(true);
    checkTrue('seek_keeps_mute', (last(conn)[0] & MUTE) !== 0);

    ({ conn, fm } = await newSensor());
    conn.queueRead(status(8018));
    await fm.configure({ clock: TEA5767Full.CLOCK_13M });
    checkTrue('configure_13m', eq(last(conn), [8018 >> 8, 8018 & 0xFF, 0x50, 0x0E, 0x00]));
    conn.queueRead(status(8018));
    checkTrue('frequency_13m', (await fm.frequency()) === 100.0);

    ({ conn, fm } = await newSensor());
    conn.queueRead(status(8018));
    await fm.configure({ clock: TEA5767Full.CLOCK_6M5 });
    checkTrue('configure_6m5', eq(last(conn), [8018 >> 8, 8018 & 0xFF, 0x50, 0x0E, PLLREF]));

    ({ conn, fm } = await newSensor());
    conn.queueRead(status(12180));
    await fm.configure({ band: TEA5767Full.BAND_JAPAN, highSideInjection: false,
        deEmphasis: TEA5767Full.DE_EMPHASIS_75US, searchStopLevel: TEA5767Full.SSL_HIGH });
    checkTrue('configure_low_side', eq(last(conn), [12180 >> 8, 12180 & 0xFF, 0x60, 0x1E | BL, DTC]));
    conn.queueRead(status(12180));
    checkTrue('frequency_low_side', (await fm.frequency()) === 100.0);
    checkTrue('configure_ssl_range', await rejects(() => fm.configure({ searchStopLevel: 0 })));

    ({ conn, fm } = await newSensor());
    const w = INIT.slice();
    await fm.setMono(true);
    w[2] |= MS;
    checkTrue('set_mono', eq(last(conn), w));
    await fm.setChannelMute(true, false);
    w[2] |= ML;
    checkTrue('set_channel_mute_left', eq(last(conn), w));
    await fm.setChannelMute(false, true);
    w[2] = (w[2] & ~ML) | MR;
    checkTrue('set_channel_mute_right', eq(last(conn), w));
    await fm.setSoftMute(false);
    w[3] &= ~SMUTE;
    checkTrue('set_soft_mute', eq(last(conn), w));
    await fm.setHighCutControl(false);
    w[3] &= ~HCC;
    checkTrue('set_high_cut_control', eq(last(conn), w));
    await fm.setStereoNoiseCancel(false);
    w[3] &= ~SNC;
    checkTrue('set_stereo_noise_cancel', eq(last(conn), w));

    ({ conn, fm } = await newSensor());
    await fm.setPort(1, true);
    checkTrue('set_port_1', eq(last(conn), [0x2F, 0xCA, 0x51, 0x1E, 0x00]));
    await fm.setPort(2, true);
    checkTrue('set_port_2', eq(last(conn), [0x2F, 0xCA, 0x51, 0x9E, 0x00]));
    await fm.setSearchIndicator(true);
    checkTrue('set_search_indicator', eq(last(conn), [0x2F, 0xCA, 0x51, 0x9F, 0x00]));
    checkTrue('set_port_range', await rejects(() => fm.setPort(3, true)));

    ({ conn, fm } = await newSensor());
    await fm.standby(true);
    checkTrue('standby_on', eq(last(conn), [0x2F, 0xCA, 0x50, 0x1E | STBY, 0x00]));
    conn.queueRead(status(0x2FCA));
    await fm.standby(false);
    checkTrue('standby_off', eq(last(conn), INIT));

    ({ conn, fm } = await newSensor());
    conn.queueRead(status(0x2FCA, { rf: true }));
    checkTrue('is_ready', await fm.isReady());
    conn.queueRead(status(0x2FCA, { rf: false }));
    checkTrue('is_ready_false', !(await fm.isReady()));
    conn.queueRead(status(0x2FCA, { blf: true }));
    checkTrue('band_limit_reached', await fm.bandLimitReached());
    conn.queueRead(status(0x2FCA, { stereo: true }));
    checkTrue('is_stereo', await fm.isStereo());
    conn.queueRead(status(0x2FCA, { level: 11 }));
    checkTrue('signal_level', (await fm.signalLevel()) === 11);
    conn.queueRead(status(0x2FCA, { ifCount: 0x36 }));
    checkTrue('if_counter', (await fm.ifCounter()) === 0x36);
    conn.queueRead(status(12369, { stereo: true, ifCount: 0x38, level: 9 }));
    const s = await fm.readStatus();
    checkTrue('read_status', near(s.frequencyMhz, 101.1) && s.ready && !s.bandLimit && s.stereo &&
        s.signalLevel === 9 && s.ifCounter === 0x38);

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main();
