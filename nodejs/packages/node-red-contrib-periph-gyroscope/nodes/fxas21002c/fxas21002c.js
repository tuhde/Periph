'use strict';

const ODR_HZ = [800, 400, 200, 100, 50, 25, 12.5];
const FULL_SCALE_DPS = [250, 500, 1000, 2000];

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { FXAS21002CFull }   = require('periph/src/chips/gyroscope/fxas21002c');

    function FXAS21002CDeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        try {
            const addr = parseInt(config.addr, 16) || 0x20;
            const connection = new I2CConnection(parseInt(config.bus), addr);
            node.driver = new FXAS21002CFull(connection);
            node.connection = connection;
            // The driver initialises itself asynchronously; apply the
            // configured ODR and full scale once it is ready.
            node.ready = (async () => {
                await node.driver.init();
                const odr = ODR_HZ[parseInt(config.odr, 10)] || 100;
                const fullScale = FULL_SCALE_DPS[parseInt(config.fullScale, 10)] || 250;
                await node.driver.configure(odr, fullScale, 0, false);
            })();
            node.ready.catch(e => {
                node.error('FXAS21002C init failed: ' + e.message);
            });
        } catch (e) {
            node.error('FXAS21002C init failed: ' + e.message);
        }
        node.on('close', function() {
            if (node.connection) node.connection.close();
        });
    }
    RED.nodes.registerType('fxas21002c-device', FXAS21002CDeviceNode);

    function FXAS21002CReadNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        node.device = RED.nodes.getNode(config.device);

        node.on('input', async function(msg, send, done) {
            if (!node.device || !node.device.driver) {
                node.error('No FXAS21002C device configured', msg);
                done();
                return;
            }
            try {
                await node.device.ready;
                const d = node.device.driver;
                const [x, y, z] = await d.gyro();
                const temperature = await d.temperature();
                msg.payload = { x: x, y: y, z: z, temperature: temperature };
                send(msg);
                done();
            } catch (e) {
                done(e);
            }
        });
    }
    RED.nodes.registerType('fxas21002c', FXAS21002CReadNode);
};
