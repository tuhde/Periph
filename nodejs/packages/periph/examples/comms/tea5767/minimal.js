'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { TEA5767Minimal } = require('../../../src/chips/comms/tea5767');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1',  10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x60', 16);

const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
const fm = new TEA5767Minimal(connection, 100.0);       // Create TEA5767 driver, (connection, frequencyMhz=100.0 MHz)

setInterval(async () => {
    const freq = await fm.seek(true);                    // Seek next station, (up=true) → number MHz|null
    if (freq === null) await fm.setFrequency(87.5);      // Tune to frequency, (frequencyMhz MHz)
    else console.log(`${freq} MHz`);
}, 3000);
