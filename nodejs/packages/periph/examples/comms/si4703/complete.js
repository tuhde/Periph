'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { Si4703Full, BAND, SPACE, GPIO, SOURCE } = require('../../../src/chips/comms/si4703');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1',  10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x10', 16);

// The chip must have been reset into 2-wire mode since power-on (see Si4703Full.reset2wire).
(async () => {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
    const fm = new Si4703Full(connection, 100.0, 8);      // create Si4703 driver, (connection, frequencyMhz=100.0, volume=8, crystalOscillator=false) → Si4703Full
    await fm.init();                                      // check DEVICEID, power up, configure and tune, () → Promise<void>

    await fm.setFrequency(97.5);                          // tune to frequency, (frequencyMhz) → Promise<void>
                                                          // nearest channel; blocks until the tune completes
    console.log(await fm.frequency());                    // read tuned frequency, () → Promise<number> MHz

    await fm.setVolume(10);                               // set volume, (level 0–15) → Promise<void>
    await fm.mute(false);                                 // mute/unmute, (enable) → Promise<void>
    console.log(await fm.seek(true));                     // seek next station, (up=true) → Promise<number | null>

    await fm.configure({ band: BAND.US_EUROPE, space: SPACE['100K'], deEmphasisUs: 50, seekWrap: false });
                                                          // configure tuner, ({band, space, deEmphasisUs=50, seekWrap=false}) → Promise<void>
                                                          // re-tunes to the current frequency
    await fm.configureSeek({ threshold: 25, snr: 4, impulse: 8 });   // set seek qualifiers, ({threshold 0–127, snr 0–7, impulse 0–15}) → Promise<void>
    await fm.setMono(false);                              // force mono/allow stereo, (enable) → Promise<void>
    await fm.setSoftmute(true, 0, 0);                     // configure soft mute, (enable, rate 0–3, attenuation 0–3) → Promise<void>
    await fm.setExtendedVolumeRange(false);               // lower the volume range by 30 dB, (enable) → Promise<void>
    await fm.setStereoBlend(0);                           // stereo/mono blend range, (range 0–3) → Promise<void>
    await fm.setAgc(true);                                // enable the AGC, (enable) → Promise<void>
    await fm.setGpio(1, GPIO.HIGH_Z);                     // configure GPIO1..3, (pin, mode) → Promise<void>

    console.log(await fm.signalStrength());               // read RSSI, () → Promise<number> dBµV 0–75
    console.log(await fm.isStereo());                     // check stereo indicator, () → Promise<boolean>
    console.log(await fm.isStation());                    // check for a station, () → Promise<boolean>
    console.log(fm.partInfo());                           // part identification, () → {device, revision, firmware}

    if (fm.hasRds()) {                                    // Si4703 only, () → boolean
        await fm.enableRds(true);                         // enable RDS, (enable) → Promise<void>
        await new Promise((r) => setTimeout(r, 1000));
        console.log(await fm.rdsSynchronized());          // check RDS sync, () → Promise<boolean>
        console.log(await fm.rdsReady());                 // check RDS group ready, () → Promise<boolean>
        console.log(await fm.readRdsGroup(2));            // read raw RDS blocks, (maxErrors=2) → Promise<number[] | null>
    }

    await fm.enableInterrupt(SOURCE.SEEK_TUNE_COMPLETE);  // enable GPIO2 interrupt, (source) → Promise<void>
    console.log(await fm.pollInterrupt());                // pending sources, () → Promise<number>
    await fm.onInterrupt((s) => console.log('interrupt', s));   // subscribe, (callback(status)) → Promise<void> — falling edge on connection.intPin, else polling
    await fm.offInterrupt();                              // unsubscribe, () → Promise<void>
    await fm.disableInterrupt(SOURCE.SEEK_TUNE_COMPLETE); // disable interrupt, (source) → Promise<void>

    await fm.standby(true, false);                        // power down, (enable, audioHighImpedance=false) → Promise<void>
    await new Promise((r) => setTimeout(r, 10));
    await fm.standby(false);                              // power up and re-tune

    await connection.close();
})();
