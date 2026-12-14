'use strict';

module.exports = function(RED) {
    const { DisplayConnection } = require('periph/src/connection/display');
    const { GpioOutputPin } = require('periph/src/connection/output_pin');
    const { PCD8544Full } = require('periph/src/chips/display/pcd8544');

    function PCD8544DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;

        try {
            const num = (v, d) => (v === undefined || v === null || v === '' ? d : Number(v));
            const { Default } = require('opengpio');
            const chip = parseInt(config.gpioChip || 0, 10);
            const dc = new GpioOutputPin(Default.output({ chip, line: parseInt(config.dcPin || 25, 10) }));
            const res = new GpioOutputPin(Default.output({ chip, line: parseInt(config.resPin || 17, 10) }));
            node.connection = new DisplayConnection({
                busNumber: parseInt(config.spiBus || 0, 10),
                deviceNumber: parseInt(config.spiDevice || 0, 10),
                dc, res, maxSpeedHz: 4000000,
            });
            node.driver = new PCD8544Full(node.connection, num(config.contrast, 60), num(config.bias, 3),
                num(config.tempCoefficient, 0));
            node.driver.ready().then(() => node.status({ fill: 'green', shape: 'dot', text: 'ready' }))
                .catch((e) => node.error('PCD8544 init failed: ' + e.message));
        } catch (e) {
            node.error('PCD8544 init failed: ' + e.message);
        }

        node.on('close', function() {
            if (node.connection) node.connection.close();
        });
    }
    RED.nodes.registerType('pcd8544-device', PCD8544DeviceNode);

    function PCD8544Node(config) {
        RED.nodes.createNode(this, config);
        const node = this;
        const deviceNode = RED.nodes.getNode(config.device) || {};

        const autoShow = config.autoShow !== false && config.autoShow !== 'false';

        // Messages are handled one at a time: two overlapping transfers would corrupt each other.
        let queue = Promise.resolve();
        node.on('input', function(msg, send, done) {
            queue = queue.then(() => handle(msg, send, done));
        });

        async function handle(msg, send, done) {
            if (!deviceNode.driver) { done(); return; }
            const d = deviceNode.driver;
            let p = msg.payload;
            try {
                await d.ready();
                if (p === null || typeof p !== 'object') p = {};
                let draw = false;
                if (p.clear) { d.clear(); draw = true; }
                if (p.pixel) { d.setPixel(p.pixel.x, p.pixel.y, p.pixel.on !== false); draw = true; }
                if (p.line) { d.drawLine(p.line.x0, p.line.y0, p.line.x1, p.line.y1, p.line.on !== false); draw = true; }
                if (p.rect) { d.drawRect(p.rect.x, p.rect.y, p.rect.w, p.rect.h, p.rect.on !== false, !!p.rect.fill); draw = true; }
                if (p.bitmap) { d.blit(p.bitmap.x, p.bitmap.y, p.bitmap.columns, p.bitmap.heightPages || 1); draw = true; }
                if (p.contrast !== undefined) await d.setContrast(Number(p.contrast));
                if (p.invert !== undefined) await d.setInvert(!!p.invert);
                if (p.display !== undefined) await d.setDisplay(!!p.display);
                if (p.show || (draw && autoShow)) await d.show();
                node.status({ fill: 'green', shape: 'dot', text: 'ready' });
                done();
            } catch (e) {
                node.status({ fill: 'red', shape: 'ring', text: e.message });
                done(e);
            }
        }
    }
    RED.nodes.registerType('pcd8544', PCD8544Node);
};
