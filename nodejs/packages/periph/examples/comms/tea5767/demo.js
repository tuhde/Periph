'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { TEA5767Full } = require('../../../src/chips/comms/tea5767');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1',  10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x60', 16);

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function main() {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
    const fm = new TEA5767Full(connection, 87.5);             // Create TEA5767 driver, (connection, frequencyMhz=87.5 MHz)

    // --- Scan the US/Europe band from the bottom ---
    // Each seek starts one 100 kHz step above the current station and stops on
    // the next one; null means the search ran into the top of the band.
    await fm.configure({ band: TEA5767Full.BAND_US_EUROPE }); // Configure tuner, ({band, clock, highSideInjection, deEmphasis, searchStopLevel})
    await fm.setFrequency(87.5);                              // Tune to frequency, (frequencyMhz MHz)
    await fm.mute(true);                                      // Mute/unmute, (enable)

    const stations = [];
    for (;;) {
        const freq = await fm.seek(true);                     // Seek next station, (up=true) → number MHz|null
        if (freq === null) break;

        // --- Let the stereo decoder lock, then log the station ---
        // The IF counter should read about 0x37 (225 kHz); counts outside
        // 0x31-0x3E hint that the search stopped beside the carrier.
        await sleep(200);
        const s = await fm.readStatus();                      // Read all status fields, () → object
        const bar = '#'.repeat(s.signalLevel).padEnd(15);
        const mode = (s.stereo ? 'STEREO' : 'mono').padEnd(6);
        const note = (s.ifCounter >= 0x31 && s.ifCounter <= 0x3E) ? '' : '  off-tune?';
        const ifHex = s.ifCounter.toString(16).toUpperCase().padStart(2, '0');
        console.log(`${freq.toFixed(2).padStart(6)} MHz  level ${String(s.signalLevel).padStart(2)} ${bar} ${mode}  IF 0x${ifHex}${note}`);
        stations.push({ freq, level: s.signalLevel, stereo: s.stereo });
    }

    console.log();
    console.log(`Scan complete: ${stations.length} station(s) found`);

    // --- Play the best station: strongest level, stereo wins ties ---
    if (stations.length > 0) {
        const score = (st) => st.level * 2 + (st.stereo ? 1 : 0);
        const best = stations.reduce((a, b) => (score(b) > score(a) ? b : a));
        await fm.setFrequency(best.freq);                     // Tune to frequency, (frequencyMhz MHz)
        await fm.mute(false);                                 // Mute/unmute, (enable)
        console.log(`Now playing ${best.freq.toFixed(2)} MHz`);
    }

    await connection.close();
}

main();
