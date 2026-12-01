'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { SGP30Full } = require('periph/src/chips/gas/sgp30');

    const BASELINE_INTERVAL_MS = 3600 * 1000;

    function SGP30DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        node.persistBaseline = config.persistBaseline === true || config.persistBaseline === 'true';
        node.lastBaselineSave = Date.now();
        try {
            const connection = new I2CConnection(parseInt(config.bus), 0x58);
            node.connection = connection;
            node.driver = new SGP30Full(connection);
            node.ready = (async () => {
                await node.driver.init();
                // A baseline is only valid after Init_air_quality, which init() just sent.
                const saved = node.persistBaseline ? node.context().get('baseline') : undefined;
                if (Array.isArray(saved) && saved.length === 2) {
                    await node.driver.setBaseline(saved[0], saved[1]);
                }
                const humidity = parseFloat(config.humidity);
                if (!isNaN(humidity) && humidity > 0) await node.driver.setHumidity(humidity);
            })();
            node.ready.catch((e) => {
                node.error('SGP30 init failed: ' + e.message);
            });
        } catch (e) {
            node.error('SGP30 init failed: ' + e.message);
        }

        node.on('close', function() {
            if (node.connection) node.connection.close();
        });
    }
    RED.nodes.registerType('sgp30-device', SGP30DeviceNode);

    function SGP30ReadNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};
        let busy = Promise.resolve();

        node.on('input', function(msg, send, done) {
            if (!deviceNode.driver) {
                node.error('SGP30 not initialised', msg);
                done();
                return;
            }
            // One command/response exchange at a time; serialise overlapping messages.
            busy = busy.then(async () => {
                try {
                    await deviceNode.ready;
                    const driver = deviceNode.driver;
                    if (typeof msg.humidity_g_m3 === 'number') await driver.setHumidity(msg.humidity_g_m3);
                    msg.payload = await driver.read();
                    if (deviceNode.persistBaseline && Date.now() - deviceNode.lastBaselineSave >= BASELINE_INTERVAL_MS) {
                        deviceNode.lastBaselineSave = Date.now();
                        msg.baseline = await driver.getBaseline();
                        deviceNode.context().set('baseline', msg.baseline);
                    }
                    send(msg);
                    done();
                } catch (e) {
                    done(e);
                }
            });
        });
    }
    RED.nodes.registerType('sgp30', SGP30ReadNode);
};
