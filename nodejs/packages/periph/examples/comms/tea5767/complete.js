'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { TEA5767Full } = require('../../../src/chips/comms/tea5767');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1',  10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x60', 16);

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function main() {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
    const fm = new TEA5767Full(connection, 100.0);            // Create TEA5767 driver, (connection, frequencyMhz=100.0 MHz)
                                                              // writes all five control bytes and starts the initial tune
    await fm.init();                                          // Wait for the initial tune, () → Promise<void>
                                                              // surfaces a bus error at a predictable point

    await fm.setFrequency(97.5);                              // Tune to frequency, (frequencyMhz MHz)
                                                              // computes the PLL word and waits for the ready flag
    console.log(await fm.frequency());                        // Read tuned frequency, () → number MHz
                                                              // converts the chip's actual PLL word back to MHz

    await fm.mute(true);                                      // Mute/unmute, (enable)
                                                              // enable=true mutes both channels
    await fm.mute(false);

    console.log(await fm.seek(true));                         // Seek next station, (up=true) → number MHz|null
                                                              // autonomous search; null means the band limit was reached

    await fm.configure({ band: TEA5767Full.BAND_US_EUROPE, clock: TEA5767Full.CLOCK_32K,
        highSideInjection: true, deEmphasis: TEA5767Full.DE_EMPHASIS_50US,
        searchStopLevel: TEA5767Full.SSL_MID });              // Configure tuner, ({band, clock, highSideInjection, deEmphasis, searchStopLevel})
                                                              // recomputes the PLL word and re-tunes to the current frequency

    await fm.setMono(false);                                  // Force mono/allow stereo, (enable)
                                                              // false lets the stereo decoder work
    await fm.setChannelMute(false, false);                    // Mute single channels, (left, right)
                                                              // a muted channel also forces mono
    await fm.setSoftMute(true);                               // Soft mute on/off, (enable)
                                                              // attenuates the audio as the signal gets weak
    await fm.setHighCutControl(true);                         // High cut control on/off, (enable)
                                                              // narrows the audio bandwidth on weak signals
    await fm.setStereoNoiseCancel(true);                      // Stereo noise cancelling on/off, (enable)
                                                              // blends stereo to mono on weak signals

    await fm.setPort(1, false);                               // Drive software port, (port 1–2, high)
                                                              // open-collector output; high=true releases the pin
    await fm.setSearchIndicator(true);                        // Ready flag on SWPORT1, (enable)
                                                              // SWPORT1 then goes HIGH when a tuning completes

    console.log(await fm.isReady());                          // Check ready flag, () → boolean
                                                              // true once the last preset or search has completed
    console.log(await fm.bandLimitReached());                 // Check band limit flag, () → boolean
                                                              // true if a search ran into the band edge
    console.log(await fm.isStereo());                         // Check stereo indicator, () → boolean
                                                              // true if the station is received in stereo
    console.log(await fm.signalLevel());                      // Read level ADC, () → number 0–15
                                                              // about 3 dB per step, no absolute scale
    console.log(await fm.ifCounter());                        // Read IF counter, () → number 0–127
                                                              // about 0x37 (225 kHz) when on tune
    console.log(await fm.readStatus());                       // Read all status fields, () → object
                                                              // one 5-byte read: frequencyMhz, ready, bandLimit, stereo, signalLevel, ifCounter

    await fm.standby(true);                                   // Enter/leave standby, (enable)
                                                              // low-current mode; the bus stays active
    await sleep(1000);
    await fm.standby(false);

    await connection.close();
}

main();
