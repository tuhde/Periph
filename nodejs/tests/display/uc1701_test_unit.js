'use strict';
/** Unit test for the UC1701 / NT7534 driver — mocked display connection, no hardware. */

const { UC1701Minimal, UC1701Full, NT7534Minimal, NT7534Full } = require('../../packages/periph/src/chips/display/uc1701');
const { DisplayConnectionMock } = require('../../packages/periph/src/connection/display_mock');

let passed = 0;
let failed = 0;

function check(label, condition) {
    if (condition) { console.log('PASS', label); passed++; } else { console.log('FAIL', label); failed++; }
}

async function rejects(label, fn) {
    try {
        await fn();
        check(label, false);
    } catch (e) {
        check(label, e instanceof RangeError);
    }
}

const cmds = (c, start = 0) => c.events.slice(start).filter((e) => e.type === 'command').map((e) => e.cmd);
const datas = (c, start = 0) => c.events.slice(start).filter((e) => e.type === 'data').map((e) => e.data);
const same = (a, b) => a.length === b.length && a.every((v, i) => v === b[i]);

async function main() {
    const c = new DisplayConnectionMock();
    const lcd = new UC1701Minimal(c);
    await lcd.ready();
    check('uc_geometry_102x64', lcd.width === 102 && lcd.height === 64);
    check('uc_reset_first', c.events[0].type === 'reset');
    check('uc_setup_stream', same(cmds(c).slice(0, 12), [0xAE, 0xA2, 0xA1, 0xC0, 0x40, 0xA6, 0xA4, 0x27, 0x81, 16, 0xFA, 0x90]));
    check('uc_power_sequence', same(cmds(c).slice(12, 15), [0x2C, 0x2E, 0x2F]));
    check('uc_clears_pages_0_to_8', datas(c).length === 9 && datas(c).every((d) => d.length === 132 && d.every((b) => !b)));
    check('uc_display_on_last', cmds(c).at(-1) === 0xAF);
    let n = c.events.length;
    lcd.setPixel(101, 63);
    await lcd.show();
    check('uc_show_column_0_reversed', same(cmds(c, n).slice(0, 3), [0xB0, 0x10, 0x00]));
    check('uc_show_data', datas(c, n).length === 8 && datas(c, n)[0].length === 102 && datas(c, n)[7][101] === 0x80);

    const o = new DisplayConnectionMock();
    const top = new UC1701Minimal(o, 102, 64, 30, 9, 7, 16, false, true);
    await top.ready();
    n = o.events.length;
    await top.show();
    check('uc_12_oclock_column_30', same(cmds(o, n).slice(0, 3), [0xB0, 0x11, 0x0E]));
    await rejects('uc_vlcd_limit_7', () => new UC1701Minimal(new DisplayConnectionMock(), 102, 64, 30, 9, 7, 38));
    await rejects('uc_vlcd_limit_6', () => new UC1701Minimal(new DisplayConnectionMock(), 102, 64, 30, 9, 6, 49));
    await rejects('uc_vlcd_limit_5', () => new UC1701Minimal(new DisplayConnectionMock(), 102, 64, 30, 9, 5, 63));
    await rejects('uc_invalid_ratio', () => new UC1701Minimal(new DisplayConnectionMock(), 102, 64, 30, 9, 8));
    await rejects('uc_invalid_offset', () => new UC1701Minimal(new DisplayConnectionMock(), 102, 64, 31));
    await new UC1701Minimal(new DisplayConnectionMock(), 102, 64, 30, 9, 4, 63).ready();
    check('uc_ratio4_unlimited', true);

    const f = new DisplayConnectionMock();
    const full = new UC1701Full(f);
    await full.ready();
    const sent = async (action) => {
        const start = f.events.length;
        await action();
        return cmds(f, start);
    };
    check('uc_no_st7565_methods', !full.setBooster && !full.setRegulationRatio && !full.setNLine && !full.setHighPower);
    check('uc_contrast_37', same(await sent(() => full.setContrast(37)), [0x81, 37]));
    await rejects('uc_contrast_over_limit', () => full.setContrast(38));
    check('uc_ratio_6', same(await sent(() => full.setResistorRatio(6)), [0x26]));
    await full.setContrast(48);
    await rejects('uc_ratio_7_rejected_at_48', () => full.setResistorRatio(7));
    check('uc_temp_005', same(await sent(() => full.setTempCompensation(-0.05)), [0xFA, 0x10]));
    await rejects('uc_temp_invalid', () => full.setTempCompensation(-0.1));
    check('uc_sleep', same(await sent(() => full.sleep()), [0xAE, 0xA5]));
    check('uc_wake', same(await sent(() => full.wake()), [0xA4, 0xAF]));
    let stream = await sent(() => full.refresh());
    check('uc_refresh', same(stream.slice(0, 13), [0xE2, 0xA2, 0xA1, 0xC0, 0x40, 0xA6, 0xA4, 0x26, 0x81, 48, 0xFA, 0x10, 0x2F])
          && stream.at(-1) === 0xAF);

    const nc = new DisplayConnectionMock();
    const nt = new NT7534Minimal(nc);
    await nt.ready();
    check('nt_setup_and_power', nt.width === 128 && same(cmds(nc).slice(0, 13),
          [0xAE, 0xA2, 0xA0, 0xC8, 0x40, 0xA6, 0xA4, 0x24, 0x81, 32, 0x2C, 0x2E, 0x2F]));
    await new NT7534Minimal(new DisplayConnectionMock(), 128, 64, 0, 9, 7, 63).ready();
    check('nt_no_vlcd_limit', true);

    const nf = new DisplayConnectionMock();
    const nfull = new NT7534Full(nf);
    await nfull.ready();
    let start = nf.events.length;
    await nfull.setNLine(13);
    check('nt_n_line_on', same(cmds(nf, start), [0x85, 12]));
    await rejects('nt_n_line_range', () => nfull.setNLine(33));
    await nfull.setResistorRatio(5);
    start = nf.events.length;
    await nfull.refresh();
    check('nt_refresh', same(cmds(nf, start).slice(0, 13),
          [0xE2, 0xA2, 0xA0, 0xC8, 0x40, 0xA6, 0xA4, 0x25, 0x81, 32, 0x85, 12, 0x2F]));
    check('nt_no_temp_compensation', !nfull.setTempCompensation);

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed ? 1 : 0);
}

main();
