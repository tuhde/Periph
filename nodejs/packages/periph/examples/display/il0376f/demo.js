// IL0376F demo: status card on a 200 x 300 B/W e-paper panel, Raspberry Pi (Node.js).
// Wiring: DIN=GPIO10, CLK=GPIO11, CS=GPIO8, DC=GPIO25, RST=GPIO17, BUSY=GPIO24.
// The printed refresh time is the number the spec's Timing Constraints are missing.
'use strict';
const { Default } = require('opengpio');
const { DisplayConnection, WireMode } = require('../../../src/connection/display');
const { GpioOutputPin } = require('../../../src/connection/output_pin');
const { PollingInputPin } = require('../../../src/connection/input_pin');
const { IL0376FFull, BLACK, GRAY1, GRAY2, WHITE } = require('../../../src/chips/display/il0376f');

// The chip has no OTP waveform: WAVEFORM must be the module vendor's eight 15-byte LUTs (0x20..0x27).
// This all-zero placeholder drives nothing; replace it before expecting a picture.
const WAVEFORM = Buffer.alloc(120);

const dc   = new GpioOutputPin(Default.output({ chip: 0, line: 25 }));   // Create D/C# pin, (chip, line=25) → OutputPin
const res  = new GpioOutputPin(Default.output({ chip: 0, line: 17 }));   // Create RES# pin, (chip, line=17) → OutputPin
const busyIn = Default.input({ chip: 0, line: 24 });
const busy = new PollingInputPin(() => (busyIn.value ? 1 : 0), 1000);    // Create BUSY_N pin, (chip, line=24) → InputPin
const connection = new DisplayConnection({ busNumber: 0, deviceNumber: 0, dc, res, busy }); // Create display connection, (busNumber, deviceNumber, dc, res, busy)
const epd = new IL0376FFull(connection, WAVEFORM);                        // Create IL0376F driver, (connection, waveform, {width=200, height=300, busyTimeoutMs=30000})

(async () => {
    await epd.ready();

    // --- Compose the status card in the framebuffer ---
    // White page, a one-pixel black border inset by 4 px (a frame on the very edge is
    // hidden by the panel bezel) and a filled black header bar across the top 30 rows.
    epd.clear(WHITE);                                                    // Fill framebuffer, (color=WHITE)
    epd.drawRect(4, 4, 192, 292, BLACK);                                 // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
    epd.drawRect(5, 5, 190, 30, BLACK, true);                            // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)

    // --- Bar chart of eight readings ---
    // Axes first, then one filled bar per value in black, Gray1 or Gray2; the tallest bar is an outline to flag the peak.
    const values = [30, 55, 80, 45, 120, 90, 60, 100];
    epd.drawLine(20, 270, 190, 270, BLACK);                              // Draw line, (x0, y0, x1, y1, color=BLACK)
    epd.drawLine(20, 70, 20, 270, BLACK);                                // Draw line, (x0, y0, x1, y1, color=BLACK)
    const fills = [BLACK, GRAY1, GRAY2];
    const peak = Math.max(...values);
    values.forEach((v, i) => {
        epd.drawRect(28 + i * 20, 270 - v, 14, v, fills[i % 3], v !== peak); // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
    });

    // --- Refresh and time it ---
    // show() resolves after the whole DTM1/DTM2/PON/DRF/POF sequence.
    const start = Date.now();
    await epd.show();                                                    // Refresh panel, () → Promise<void>
    console.log('refresh took', (Date.now() - start) / 1000, 's');

    // --- Save the image and power down ---
    // The panel keeps the picture without power; power-off stops the controller drawing current.
    await epd.sleep();                                                   // Power off, () → Promise<void>
    connection.close();
    process.exit(0);
})().catch((e) => { console.error(e); process.exit(1); });
