'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { Si4703Minimal } = require('../../../src/chips/comms/si4703');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1',  10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x10', 16);

// The chip must have been reset into 2-wire mode since power-on:
// Si4703Minimal.reset2wire(rstPin, sdioPin) before opening the bus, or breakout wiring that straps GPIO1/GPIO3 high.
(async () => {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
    const fm = new Si4703Minimal(connection, 100.0, 8);   // create Si4703 driver, (connection, frequencyMhz=100.0, volume=8, crystalOscillator=false) → Si4703Minimal
    await fm.init();                                      // check DEVICEID, power up, configure and tune, () → Promise<void>

    setInterval(async () => {
        const freq = await fm.seek(true);                 // seek to next station, (up=true) → Promise<number | null>
        if (freq !== null) console.log(`${freq} MHz`);
    }, 3000);
})();
