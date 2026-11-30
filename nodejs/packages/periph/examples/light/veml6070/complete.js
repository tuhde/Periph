'use strict';

const { I2CConnection } = require('../../../src/connection/i2c');
const { VEML6070Full } = require('../../../src/chips/light/veml6070');

const I2C_BUS = parseInt(process.env.I2C_BUS || '1', 10);
const sleep = (ms) => new Promise(r => setTimeout(r, ms));

const connection = new I2CConnection(I2C_BUS, 0x38);                     // Create I²C connection, (bus=1, addr=0x38) → Connection
const connectionMsb = new I2CConnection(I2C_BUS, 0x39);                  // Create I²C connection, (bus=1, addr=0x39) → Connection
const ara = new I2CConnection(I2C_BUS, 0x18);                            // Create I²C connection, (bus=1, addr=0x18) → Connection
const sensor = new VEML6070Full(connection, connectionMsb, ara);         // Create VEML6070 driver, (connection, connectionMsb, araConnection=null) → void
                                                                         // araConnection is only needed by pollInterrupt()

async function main() {
    await sensor.init();                                                 // Clear ACK, start at 1T, () → void
                                                                         // writes command 0x06

    console.log(sensor.refreshTime(300));                                // Refresh time, (rsetKohm=300) → number s
                                                                         // RSET / 2.4 ms x IT factor
    await sleep(200);
    console.log(await sensor.readUva());                                 // Read UVA, () → number steps
                                                                         // MSB from 0x39, then LSB from 0x38
    console.log(await sensor.readIrradiance(300));                       // Read irradiance, (rsetKohm=300) → number W/m²
                                                                         // 0.05 W/m² per step at 100 ms refresh

    await sensor.setIntegrationTime(2);                                  // Set integration time, (factor 0.5|1|2|4) → void
    console.log(sensor.getIntegrationTime());                            // Get integration time, () → number
                                                                         // from the shadow command (no read-back)
    console.log(sensor.command().toString(16));                          // Last command byte, () → number
                                                                         // 0x0A at 2T

    await sensor.shutdown();                                             // Enter shutdown, () → void
                                                                         // 1 µA, SD = 1
    await sensor.wake();                                                 // Leave shutdown, () → void
                                                                         // wait one refresh time before reading

    await sensor.setAck(true, 145);                                      // Configure ACK, (enabled, thresholdSteps=102) → void
                                                                         // threshold 102 or 145 steps
    await sensor.setAck(false);

    await sensor.onInterrupt((status) => console.log('ACK', status));    // Subscribe, (callback) → void
                                                                         // ACK pin edge, or 5 ms ARA polling
    await sensor.enableInterrupt(102);                                   // Enable ACK, (thresholdSteps=102) → void
    console.log(await sensor.pollInterrupt());                           // Read the ARA, () → number
                                                                         // 1 if the sensor was alerting; releases ACK
    await sensor.disableInterrupt();                                     // Disable ACK, () → void
    await sensor.offInterrupt();                                         // Unsubscribe, () → void
}

main().catch(err => { console.error(err); process.exit(1); });
