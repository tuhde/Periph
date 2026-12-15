'use strict';
const { Si4703Minimal, Si4703Full, SOURCE, GPIO, BAND, SPACE } = require('../../packages/periph/src/chips/comms/si4703');

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else           { console.log('FAIL', label); failed++; }
}

async function raises(fn, type = Error) {
    try { await fn(); } catch (e) { return e instanceof type; }
    return false;
}

// Register-pointer-less Si4703 simulator: writes start at 0x02, reads at 0x0A.
class SimChip {
    constructor(dev = 9, deviceid = 0x1242) {
        this.r = new Array(16).fill(0);
        this.r[0] = deviceid;
        this.r[1] = dev << 6;
        this.r[7] = 0x0100;
        this.writes = [];
        this.seekTarget = 0x0A0;
        this.intPin = null;
    }

    async write(data) {
        const buf = Buffer.from(data);
        this.writes.push(buf);
        for (let i = 0; i < buf.length / 2; i++) {
            const idx = 2 + i;
            const old = this.r[idx];
            this.r[idx] = buf.readUInt16BE(i * 2);
            if (idx === 3) {
                if ((this.r[3] & 0x8000) && !(old & 0x8000)) { this.r[11] = this.r[3] & 0x3FF; this.r[10] |= 0x4000; }
                else if (!(this.r[3] & 0x8000)) this.r[10] &= ~0x4000;
            }
            if (idx === 2) {
                if ((this.r[2] & 0x0100) && !(old & 0x0100)) {
                    this.r[11] = this.seekTarget & 0x3FF;
                    this.r[10] |= 0x4000;
                    if (this.seekTarget === 0xFFFF) this.r[10] |= 0x2000;
                } else if (!(this.r[2] & 0x0100)) this.r[10] &= ~(0x4000 | 0x2000);
            }
        }
    }

    async read(n) {
        const out = Buffer.alloc(n);
        let idx = 0x0A;
        for (let i = 0; i < n / 2; i++) {
            out.writeUInt16BE(this.r[idx], i * 2);
            idx = (idx + 1) & 0x0F;
        }
        return out;
    }
}

async function chip(Cls = Si4703Full, dev = 9, opts = []) {
    const sim = new SimChip(dev);
    const fm = new Cls(sim, 100.0, 8, ...opts);
    await fm.init();
    return { sim, fm };
}

async function main() {
    {
        const { sim, fm } = await chip();
        checkTrue('init: enabled and unmuted', (sim.r[2] & 0x4001) === 0x4001);
        checkTrue('init: SKMODE set', !!(sim.r[2] & 0x0400));
        checkTrue('init: de-emphasis 50us', !!(sim.r[4] & 0x0800));
        checkTrue('init: seek threshold 0x19 spacing 100k volume 8', sim.r[5] === ((0x19 << 8) | 0x10 | 8));
        checkTrue('init: SKSNR 4 SKCNT 8', sim.r[6] === 0x48);
        checkTrue('init: channel 125', (sim.r[3] & 0x3FF) === 125);
        checkTrue('init: TUNE cleared', !(sim.r[3] & 0x8000));
        checkTrue('init: 0x07 untouched', sim.r[7] === 0x0100 && sim.writes.every((w) => w.length <= 10));
        checkTrue('part_info Si4703', fm.partInfo().device === 9 && fm.hasRds());
    }
    {
        const { fm } = await chip(Si4703Full, 1);
        checkTrue('part_info Si4702', fm.partInfo().device === 1 && !fm.hasRds());
        checkTrue('Si4702 enableRds raises', await raises(() => fm.enableRds(true)));
    }
    {
        const fm = new Si4703Minimal(new SimChip(9, 0x1234));
        checkTrue('wrong DEVICEID raises', await raises(() => fm.init()));
    }
    {
        const { sim, fm } = await chip(Si4703Full, 9, [true]);
        checkTrue('crystal: XOSCEN written', sim.r[7] === 0x8100);
        checkTrue('crystal: 6-word write first', sim.writes[0].length === 12);
        checkTrue('crystal: gpio3 range error', await raises(() => fm.setGpio(3, 1), RangeError));
    }
    {
        const { sim, fm } = await chip();
        await fm.setFrequency(97.5);
        checkTrue('setFrequency chan 100', (sim.r[3] & 0x3FF) === 100);
        checkTrue('frequency reads back', Math.abs(await fm.frequency() - 97.5) < 1e-9);
        checkTrue('out-of-band raises', await raises(() => fm.setFrequency(80.0), RangeError));
        await fm.setVolume(15);
        checkTrue('setVolume', (sim.r[5] & 0xF) === 15);
        checkTrue('volume range', await raises(() => fm.setVolume(16), RangeError));
        await fm.mute(true);
        checkTrue('mute clears DMUTE', !(sim.r[2] & 0x4000));
        await fm.mute(false);
        checkTrue('unmute sets DMUTE', !!(sim.r[2] & 0x4000));

        sim.seekTarget = 0x0A0;
        const res = await fm.seek(true);
        checkTrue('seek up: frequency', Math.abs(res - 103.5) < 1e-9);
        checkTrue('seek: SEEK cleared, SEEKUP set', !(sim.r[2] & 0x0100) && !!(sim.r[2] & 0x0200));
        sim.seekTarget = 0xFFFF;
        checkTrue('seek: SF/BL gives null', (await fm.seek(false)) === null);
        checkTrue('seek down bit', !(sim.r[2] & 0x0200));

        await fm.configure({ band: BAND.JAPAN, space: SPACE['50K'], deEmphasisUs: 75, seekWrap: true });
        checkTrue('configure band/space', ((sim.r[5] >> 6) & 3) === 2 && ((sim.r[5] >> 4) & 3) === 2);
        checkTrue('configure 75us', !(sim.r[4] & 0x0800));
        checkTrue('configure wrap clears SKMODE', !(sim.r[2] & 0x0400));
        checkTrue('configure retunes inside band', Math.abs(await fm.frequency() - 90.0) < 1e-9);
        checkTrue('configure invalid', await raises(() => fm.configure({ band: 3 }), RangeError));

        await fm.configureSeek({ threshold: 30, snr: 5, impulse: 10 });
        checkTrue('configureSeek', (sim.r[5] >> 8) === 30 && (sim.r[6] & 0xFF) === 0x5A);
        await fm.setMono(true);
        checkTrue('setMono', !!(sim.r[2] & 0x2000));
        await fm.setSoftmute(false, 2, 3);
        checkTrue('setSoftmute', !!(sim.r[2] & 0x8000) && (sim.r[6] >> 12) === 0xB);
        await fm.setExtendedVolumeRange(true);
        checkTrue('setExtendedVolumeRange', !!(sim.r[6] & 0x100));
        await fm.setStereoBlend(2);
        checkTrue('setStereoBlend', ((sim.r[4] >> 6) & 3) === 2);
        await fm.setAgc(false);
        checkTrue('setAgc off sets AGCD', !!(sim.r[4] & 0x0400));
        await fm.setGpio(1, GPIO.HIGH);
        await fm.setGpio(2, GPIO.FUNCTION);
        await fm.setGpio(3, GPIO.LOW);
        checkTrue('setGpio fields', (sim.r[4] & 0x3F) === 0x27);
        checkTrue('gpio1 function range error', await raises(() => fm.setGpio(1, GPIO.FUNCTION), RangeError));

        sim.r[10] = 0x1000 | 0x0100 | 50;
        checkTrue('signalStrength', (await fm.signalStrength()) === 50);
        checkTrue('isStereo', await fm.isStereo());
        checkTrue('isStation false when AFCRL', !(await fm.isStation()));
        sim.r[10] = 0x0100 | 50;
        checkTrue('isStation true', await fm.isStation());
        sim.r[10] = 0x0100 | 10;
        checkTrue('isStation false below threshold', !(await fm.isStation()));

        await fm.enableRds(true);
        checkTrue('enableRds: RDS and RDSM', !!(sim.r[4] & 0x1000) && !!(sim.r[2] & 0x0800));
        sim.r[10] = 0x8000 | 0x0800;
        checkTrue('rdsReady', await fm.rdsReady());
        checkTrue('rdsSynchronized', await fm.rdsSynchronized());
        sim.r[12] = 0x1111; sim.r[13] = 0x2222; sim.r[14] = 0x3333; sim.r[15] = 0x4444;
        sim.r[11] = 0;
        checkTrue('readRdsGroup', JSON.stringify(await fm.readRdsGroup()) === JSON.stringify([0x1111, 0x2222, 0x3333, 0x4444]));
        sim.r[11] = 3 << 14;
        checkTrue('readRdsGroup rejects uncorrectable', (await fm.readRdsGroup()) === null);
        sim.r[11] = 1 << 14;
        checkTrue('readRdsGroup accepts level 1', (await fm.readRdsGroup(1)) !== null);
        checkTrue('readRdsGroup rejects level 1 at max 0', (await fm.readRdsGroup(0)) === null);
        sim.r[10] = 0;
        checkTrue('readRdsGroup null when not ready', (await fm.readRdsGroup()) === null);
    }
    {
        const { sim, fm } = await chip();
        await fm.mute(true);
        await fm.enableRds(true);
        await fm.standby(true, true);
        checkTrue('standby: RDS cleared', !(sim.r[4] & 0x1000));
        checkTrue('standby: AHIZEN set', !!(sim.r[7] & 0x4000));
        checkTrue('standby: setFrequency throws', await raises(() => fm.setFrequency(100.0)));
        sim.r[2] = 0;
        await fm.standby(false);
        checkTrue('wake: AHIZEN cleared', !(sim.r[7] & 0x4000));
        checkTrue('wake: enabled and still muted', (sim.r[2] & 0x4001) === 0x0001);
        checkTrue('wake: RDS restored', !!(sim.r[4] & 0x1000));
        checkTrue('wake: retuned', (sim.r[3] & 0x3FF) === 125);
    }
    {
        const { sim, fm } = await chip();
        await fm.enableInterrupt(SOURCE.SEEK_TUNE_COMPLETE | SOURCE.RDS_READY);
        checkTrue('enableInterrupt bits', (sim.r[4] & 0xC000) === 0xC000 && ((sim.r[4] >> 2) & 3) === 1);
        await fm.disableInterrupt(SOURCE.RDS_READY);
        checkTrue('disable one keeps GPIO2', !!(sim.r[4] & 0x4000) && ((sim.r[4] >> 2) & 3) === 1);
        await fm.disableInterrupt(SOURCE.SEEK_TUNE_COMPLETE);
        checkTrue('disable all frees GPIO2', ((sim.r[4] >> 2) & 3) === 0);
        sim.r[10] = 0x8000 | 0x4000;
        checkTrue('pollInterrupt', (await fm.pollInterrupt()) === 3);

        let trigger = null;
        let handler = null;
        sim.intPin = {
            onEdge: async (h, t) => { handler = h; trigger = t; },
            offEdge: async () => { handler = null; },
        };
        const got = [];
        await fm.onInterrupt((s) => got.push(s));
        checkTrue('onInterrupt: falling edge', trigger === 'falling');
        await handler();
        checkTrue('onInterrupt: callback', got.length === 1 && got[0] === 3);
        await fm.offInterrupt();
        checkTrue('offInterrupt', handler === null);
    }
    {
        const log = [];
        const pin = (name) => ({ set: async (high) => log.push([name, high]) });
        await Si4703Minimal.reset2wire(pin('rst'), pin('sdio'));
        checkTrue('reset2wire sequence', JSON.stringify(log) === JSON.stringify([['sdio', false], ['rst', false], ['rst', true]]));
    }
    {
        const { fm } = await chip(Si4703Minimal);
        checkTrue('Minimal has no Full API', fm.configure === undefined);
    }

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main();
