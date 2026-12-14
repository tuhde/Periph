'use strict';

module.exports = function(RED) {
    const { DisplayConnection } = require('periph/src/connection/display');
    const { GpioOutputPin } = require('periph/src/connection/output_pin');
    const { UC1701Full, NT7534Full } = require('periph/src/chips/display/uc1701');

    function UC1701DeviceNode(config) {
        RED.nodes.createNode(this, config);
        const node = this;

        try {
            const num = (v, d) => (v === undefined || v === null || v === '' ? d : Number(v));
            const flag = (v, d) => (v === undefined || v === '' ? d : v === true || v === 'true');
            const nt = config.chip === 'nt7534';
            const args = [
                num(config.width, nt ? 128 : 102),
                num(config.height, 64),
                num(config.columnOffset, nt ? 0 : 30),
                num(config.bias, 9),
                num(config.ratio, nt ? 4 : 7),
                num(config.contrast, nt ? 32 : 16),
                flag(config.segReverse, !nt),
                flag(config.comReverse, nt),
            ];
            const { Default } = require('opengpio');
            const chip = parseInt(config.gpioChip || 0, 10);
            const dc = new GpioOutputPin(Default.output({ chip, line: parseInt(config.dcPin || 25, 10) }));
            const res = new GpioOutputPin(Default.output({ chip, line: parseInt(config.resPin || 17, 10) }));
            node.connection = new DisplayConnection({
                busNumber: parseInt(config.spiBus || 0, 10),
                deviceNumber: parseInt(config.spiDevice || 0, 10),
                dc, res, maxSpeedHz: 4000000,
            });
            node.driver = new (nt ? NT7534Full : UC1701Full)(node.connection, ...args);
            node.driver.ready().then(() => node.status({ fill: 'green', shape: 'dot', text: 'ready' }))
                .catch((e) => node.error('UC1701 init failed: ' + e.message));
        } catch (e) {
            node.error('UC1701 init failed: ' + e.message);
        }

        node.on('close', function() {
            if (node.connection) node.connection.close();
        });
    }
    RED.nodes.registerType('uc1701-device', UC1701DeviceNode);

    function UC1701Node(config) {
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
                if (p.scroll !== undefined) await d.setStartLine(Number(p.scroll));
                if (p.show || (draw && autoShow)) await d.show();
                node.status({ fill: 'green', shape: 'dot', text: 'ready' });
                done();
            } catch (e) {
                node.status({ fill: 'red', shape: 'ring', text: e.message });
                done(e);
            }
        }
    }
    RED.nodes.registerType('uc1701', UC1701Node);
};
