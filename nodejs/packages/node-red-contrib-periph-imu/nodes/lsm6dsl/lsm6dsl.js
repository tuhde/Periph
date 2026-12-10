'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { SPIConnection } = require('periph/src/connection/spi');
    const { LSM6DSLFull } = require('periph/src/chips/imu/lsm6dsl');

    function LSM6DSLDeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        try {
            let connection;
            if (config.transport === 'spi') {
                // 4-wire SPI mode 3, read bit 0x80, no multi-byte bit (burst needs CTRL3_C.IF_INC, set by the driver).
                connection = new SPIConnection(parseInt(config.bus), parseInt(config.device) || 0,
                    { mode: 3, readBit: 0x80, multiByteBit: null, maxSpeedHz: 10000000 });
            } else {
                const address = parseInt(config.address, 16) || 0x6A;
                connection = new I2CConnection(parseInt(config.bus), address);
            }
            node.connection = connection;
            node.driver = new LSM6DSLFull(connection);
            // The driver initialises itself asynchronously; configure it once ready.
            node.ready = (async () => {
                await node.driver.init();
                const odr = parseInt(config.odr);
                const code = Number.isNaN(odr) ? 4 : odr;
                const gyroRange = parseInt(config.gyroRange);
                await node.driver.configureAccel(parseInt(config.accelRange) || 0, code);
                await node.driver.configureGyro(Number.isNaN(gyroRange) ? 1 : gyroRange, code);
                await new Promise((r) => setTimeout(r, 80));   // settle after the range / ODR change
            })();
            node.ready.catch((e) => {
                node.error('LSM6DSL init failed: ' + e.message);
            });
        } catch (e) {
            node.error('LSM6DSL init failed: ' + e.message);
        }

        node.on('close', function() {
            if (node.connection) node.connection.close();
        });
    }
    RED.nodes.registerType('lsm6dsl-device', LSM6DSLDeviceNode);

    function LSM6DSLReadNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};

        node.on('input', async function(msg, send, done) {
            if (!deviceNode.driver) {
                node.error('LSM6DSL not initialised', msg);
                done();
                return;
            }
            try {
                await deviceNode.ready;
                const [accel, gyro, temperature] = await deviceNode.driver.readAll();
                msg.payload = {
                    accel: { x: accel[0], y: accel[1], z: accel[2] },
                    gyro: { x: gyro[0], y: gyro[1], z: gyro[2] },
                    temperature,
                };
                send(msg);
                done();
            } catch (e) {
                done(e);
            }
        });
    }
    RED.nodes.registerType('lsm6dsl', LSM6DSLReadNode);
};
