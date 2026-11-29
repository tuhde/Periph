'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { TSL2591Full, saturationCount } = require('periph/src/chips/light/tsl2591');

    function TSL2591DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        node.autoGain = config.gain === 'auto';
        try {
            node.connection = new I2CConnection(parseInt(config.bus, 10), TSL2591Full.I2C_ADDRESS);
            node.driver = new TSL2591Full(node.connection);
            node.ready = (async () => {
                await node.driver.init();
                if (!node.autoGain) {
                    const gain = parseInt(config.gain, 10);
                    await node.driver.setGain(Number.isNaN(gain) ? TSL2591Full.GAIN_MEDIUM : gain);
                }
                const atime = parseInt(config.integration, 10);
                await node.driver.setIntegrationTime(Number.isNaN(atime) ? TSL2591Full.ATIME_100MS : atime);
            })();
            node.ready.then(() => node.status({ fill: 'green', shape: 'dot', text: 'I2C' }))
                .catch((e) => node.error('TSL2591 init failed: ' + e.message));
        } catch (e) {
            node.error('TSL2591 init failed: ' + e.message);
        }

        node.on('close', async function(removed, done) {
            try {
                if (node.connection) await node.connection.close();
            } catch (e) {
                // bus may already be gone; nothing more to do on close
            } finally {
                done();
            }
        });
    }
    RED.nodes.registerType('tsl2591-device', TSL2591DeviceNode);

    function TSL2591ReadNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};

        node.on('input', async function(msg, send, done) {
            if (!deviceNode.driver) { done(new Error('TSL2591 not initialised')); return; }
            try {
                await deviceNode.ready;
                const driver = deviceNode.driver;
                if (deviceNode.autoGain) await driver.autoGain();
                const { ch0, ch1 } = await driver.readRaw();
                const limit = saturationCount(driver.getIntegrationTime());
                if (ch0 >= limit || ch1 >= limit) {
                    throw new Error(`TSL2591: channel saturated (ch0=${ch0}, ch1=${ch1})`);
                }
                const lux = driver.luxFromRaw(ch0, ch1, driver.getGain(), driver.getIntegrationTime());
                msg.payload = { lux, ch0, ch1 };
                send(msg);
                done();
            } catch (e) {
                done(e);
            }
        });
    }
    RED.nodes.registerType('tsl2591', TSL2591ReadNode);
};
