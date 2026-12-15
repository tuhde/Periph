'use strict';

const VARIANTS = {
    'SX1272': { class: 'SX1272Full' },
    'SX1273': { class: 'SX1273Full' },
};

module.exports = function(RED) {
    const { SPIConnection } = require('periph/src/connection/spi');
    const sx1272            = require('periph/src/chips/comms/sx1272');

    function SX1272DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        try {
            const variant = VARIANTS[config.variant] || VARIANTS['SX1272'];
            const connection = new SPIConnection(
                parseInt(config.bus),
                parseInt(config.device),
                { mode: 0, maxSpeedHz: 5_000_000 }
            );
            const paBoost = config.paBoost !== 'rfo';
            const cls = sx1272[variant.class];
            const radio = new cls(connection, parseInt(config.frequency), paBoost);
            radio.init().then(async () => {
                await radio.configure(parseInt(config.sf), parseInt(config.bandwidth), parseInt(config.cr), !!config.crc);
                await radio.setTxPower(parseInt(config.power), paBoost);
                node.radio = radio;
                node.connection = connection;
            }).catch((e) => node.error('SX1272 init failed: ' + e.message));
        } catch (e) {
            node.error('SX1272 init failed: ' + e.message);
        }

        node.on('close', function() {
            if (node.connection) node.connection.close();
        });
    }
    RED.nodes.registerType('sx1272-device', SX1272DeviceNode);

    function SX1272ReadNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};

        node.on('input', async function(msg, send, done) {
            if (!deviceNode.radio) { done(new Error('SX1272 not initialised')); return; }
            try {
                const d = deviceNode.radio;
                const p = msg.payload || {};

                if (p.command === 'send') {
                    let data = p.data;
                    if (typeof data === 'string') data = Buffer.from(data, 'utf8');
                    await d.send(Buffer.from(data));
                    msg.payload = { sent: true, bytes: Buffer.from(data).length };
                    send(msg);
                    done();
                    return;
                }
                if (p.command === 'receive') {
                    const buf = await d.receive(parseInt(p.timeout) || 1000);
                    msg.payload = {
                        data: buf,
                        rssi: buf ? await d.lastPacketRssi() : null,
                        snr:  buf ? await d.lastPacketSnr()  : null,
                    };
                    send(msg);
                    done();
                    return;
                }
                if (p.command === 'frequency') {
                    await d.setFrequency(parseInt(p.frequency));
                    msg.payload = { frequency: d._frequencyHz };
                    send(msg);
                    done();
                    return;
                }

                done(new Error('payload.command must be "send", "receive", or "frequency"'));
            } catch (e) { done(e); }
        });
    }
    RED.nodes.registerType('sx1272', SX1272ReadNode);
};
