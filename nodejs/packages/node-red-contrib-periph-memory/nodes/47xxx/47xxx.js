'use strict';

module.exports = function(RED) {
    const { I2CConnection } = require('periph/src/connection/i2c');
    const { EERAM47XXXFull } = require('periph/src/chips/memory/_47xxx');

    function EERAM47XXXDeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        try {
            const address = parseInt(config.address, 16);
            const connection = new I2CConnection(parseInt(config.bus), address, null, null, 2);
            const control = new I2CConnection(parseInt(config.bus), address - 0x38, null, null, 1);
            node.driver      = new EERAM47XXXFull(connection, parseInt(config.size) || 512, control);
            node.connections = [connection, control];
        } catch (e) {
            node.error('47XXX init failed: ' + e.message);
        }
        node.on('close', function() {
            (node.connections || []).forEach(c => c.close());
        });
    }
    RED.nodes.registerType('47xxx-device', EERAM47XXXDeviceNode);

    function EERAM47XXXNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        node.device = RED.nodes.getNode(config.device);

        node.on('input', async function(msg, send, done) {
            if (!node.device || !node.device.driver) {
                node.error('No 47XXX device configured', msg);
                done();
                return;
            }
            try {
                const d = node.device.driver;
                const p = (msg.payload && typeof msg.payload === 'object' && !Array.isArray(msg.payload)) ? msg.payload : {};
                const pick = (k, dflt) => (p[k] != null) ? p[k] : (msg[k] != null ? msg[k] : dflt);
                const op = pick('op', 'read');
                if (op === 'read') {
                    const data = await d.read(pick('address', 0), pick('length', 1));
                    msg.payload = { data: Array.from(data) };
                } else if (op === 'write') {
                    await d.write(pick('address', 0), Buffer.from(pick('data', [])));
                    msg.payload = { ok: true };
                } else if (op === 'status') {
                    const s = await d.readStatus();
                    msg.payload = { am: (s & 0x80) !== 0, ase: (s & 0x02) !== 0, bp: (s & 0x1C) >> 2, event: (s & 0x01) !== 0 };
                } else if (op === 'store') {
                    await d.store();
                    msg.payload = { ok: true };
                } else if (op === 'recall') {
                    await d.recall();
                    msg.payload = { ok: true };
                } else {
                    node.error('Unknown op: ' + op, msg);
                    done();
                    return;
                }
                send(msg);
                done();
            } catch (e) {
                done(e);
            }
        });
    }
    RED.nodes.registerType('47xxx', EERAM47XXXNode);
};
