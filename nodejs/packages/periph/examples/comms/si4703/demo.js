'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { Si4703Full } = require('../../../src/chips/comms/si4703');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1',  10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x10', 16);

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// --- FM band scanner ---
// Tune to the bottom of the band, then seek upward until the band limit
// (SKMODE=1, the default, makes seek() return null there).
(async () => {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
    const fm = new Si4703Full(connection, 87.5, 10);
    await fm.init();

    await fm.setFrequency(87.5);                          // tune to frequency, (frequencyMhz) → Promise<void>
    if (fm.hasRds()) await fm.enableRds(true);            // enable RDS on a Si4703, (enable) → Promise<void>

    const stations = [];
    for (;;) {
        const freq = await fm.seek(true);                 // seek next station, (up=true) → Promise<number | null>
        if (freq === null) break;
        const rssi = await fm.signalStrength();           // read RSSI, () → Promise<number> dBµV
        const stereo = (await fm.isStereo()) ? 'stereo' : 'mono';   // check stereo indicator, () → Promise<boolean>

        // Program service name: group types 0A/0B carry 8 characters, two per
        // segment, addressed by block B bits 1:0. Collect for up to 3 s.
        let name = '(no RDS name)';
        if (fm.hasRds()) {
            const chars = new Array(8).fill(null);
            const start = Date.now();
            while (Date.now() - start < 3000 && chars.includes(null)) {
                const group = await fm.readRdsGroup();    // read raw RDS blocks, (maxErrors=2) → Promise<number[] | null>
                if (group && (group[1] >> 12) === 0) {
                    const seg = group[1] & 0x03;
                    chars[seg * 2] = String.fromCharCode(group[3] >> 8);
                    chars[seg * 2 + 1] = String.fromCharCode(group[3] & 0xFF);
                }
                await sleep(40);
            }
            if (!chars.includes(null)) name = chars.join('').trim();
        }
        console.log(`${freq.toFixed(2)} MHz  RSSI=${String(rssi).padStart(3)}  ${stereo}  ${name}`);
        stations.push({ freq, rssi });
    }

    if (stations.length) {
        const best = stations.reduce((a, b) => (b.rssi > a.rssi ? b : a));
        await fm.setVolume(0);                            // set volume, (level 0–15) → Promise<void>
        await fm.setFrequency(best.freq);
        for (let level = 0; level <= 10; level++) {       // fade in the strongest station
            await fm.setVolume(level);
            await sleep(200);
        }
        console.log(`Strongest: ${best.freq.toFixed(2)} MHz`);
    }

    await fm.standby(true);                               // power down, (enable, audioHighImpedance=false) → Promise<void>
    await connection.close();
})();
