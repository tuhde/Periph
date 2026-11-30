'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { MCP7940NFull } = require('periph/src/chips/rtc/mcp7940n');

    function MCP7940NDeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        try {
            const address = parseInt(config.address, 16) || MCP7940NFull.I2C_ADDRESS;
            const connection = new I2CConnection(parseInt(config.bus, 10), address);
            node.driver = new MCP7940NFull(connection);
            node.connection = connection;
            // battery: true sets VBATEN on deploy (this also clears PWRFAIL); false leaves it as found.
            const battery = config.battery === true || config.battery === 'true';
            node.ready = node.driver.init()
                .then(() => (battery ? node.driver.enableBattery(true) : undefined))
                .catch((e) => node.error('MCP7940N init failed: ' + e.message));
        } catch (e) {
            node.error('MCP7940N init failed: ' + e.message);
        }

        node.on('close', async function(removed, done) {
            try {
                if (node.connection) await node.connection.close();
            } finally {
                done();
            }
        });
    }
    RED.nodes.registerType('mcp7940n-device', MCP7940NDeviceNode);

    function MCP7940NNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};

        node.on('input', async function(msg, send, done) {
            if (!deviceNode.driver) { done(); return; }
            try {
                await deviceNode.ready;
                const s = msg.payload && typeof msg.payload === 'object' ? msg.payload.set : null;
                if (s && typeof s === 'object') {
                    await deviceNode.driver.setDatetime(s.year, s.month, s.day, s.weekday, s.hour, s.minute, s.second);
                    done();
                    return;
                }
                const dt = await deviceNode.driver.getDatetime();
                msg.payload = {
                    ...dt,
                    oscillator_running: await deviceNode.driver.oscillatorRunning(),
                    power_failed: await deviceNode.driver.powerFailed(),
                };
                send(msg);
                done();
            } catch (e) {
                done(e);
            }
        });
    }
    RED.nodes.registerType('mcp7940n', MCP7940NNode);
};
