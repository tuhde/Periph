// UC1701 complete example: 102 x 64 monochrome LCD (EA DOGS102) on a Raspberry Pi (Node.js).
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCK=GPIO11, CS0=GPIO8 (CE0), CD=GPIO25, RST=GPIO17.
// Complete: every Full method (the NT7534 classes swap setTempCompensation for setNLine).
'use strict';
const { Default } = require('opengpio');
const { DisplayConnection } = require('../../../src/connection/display');
const { GpioOutputPin } = require('../../../src/connection/output_pin');
const { UC1701Full } = require('../../../src/chips/display/uc1701');

const dc = new GpioOutputPin(Default.output({ chip: 0, line: 25 }));     // Create CD (A0) pin, (chip, line=25) → OutputPin
const res = new GpioOutputPin(Default.output({ chip: 0, line: 17 }));    // Create RST pin, (chip, line=17) → OutputPin
const connection = new DisplayConnection({ busNumber: 0, deviceNumber: 0, dc, res, maxSpeedHz: 4000000 }); // Create display connection, (busNumber, deviceNumber, dc, res, maxSpeedHz)
const lcd = new UC1701Full(connection);                                  // Create UC1701 driver, (connection, width=102, height=64, columnOffset=30, bias=9,
                                                                         // resistorRatio=7, contrast=16, segReverse=true, comReverse=false)
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    await lcd.ready();
    lcd.clear();                                                         // Clear framebuffer, () → void
                                                                         // the panel is unchanged until show()
    lcd.fill(true);                                                      // Fill framebuffer, (on=true) → void
    lcd.fill(false);                                                     // Fill framebuffer, (on=true) → void
    lcd.drawRect(0, 0, 102, 64);                                         // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
    lcd.drawLine(0, 0, 101, 63);                                         // Draw line, (x0, y0, x1, y1, on=true) → void
    lcd.drawRect(10, 10, 30, 20, true, true);                            // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
    lcd.setPixel(51, 32, true);                                          // Set pixel, (x, y, on=true) → void
    const lit = lcd.getPixel(51, 32);                                    // Read framebuffer pixel, (x, y) → boolean
                                                                         // reads the framebuffer, not the panel
    lcd.blit(80, 16, [0x3C, 0x42, 0x81, 0xA5, 0x81, 0xA5, 0x99, 0x42]); // Copy bitmap, (x, y multiple of 8, columns, heightPages=1) → void
    await lcd.show();                                                    // Send framebuffer to the display, () → Promise<void>
    await sleep(2000);
    await lcd.showPage(2);                                               // Send one framebuffer page, (page 0..7) → Promise<void>
    await lcd.writeIcons(Buffer.alloc(102));                             // Write the icon line, (width bytes, bit 0 used) → Promise<void>

    // Contrast: the ratio is the coarse control, the electronic volume the fine one.
    await lcd.setContrast(24);                                           // Set electronic volume, (value 0..63) → Promise<void>
                                                                         // at ratios 5..7 limited to 62, 48 and 37 (VLCD below 11.5 V)
    await lcd.setResistorRatio(6);                                       // Set regulator resistor ratio, (ratio code 0..7) → Promise<void>
    await lcd.setBias(7);                                                // Set LCD bias, (7 or 9) → Promise<void>
    await sleep(1000);
    await lcd.setBias(9);                                                // Set LCD bias, (7 or 9) → Promise<void>
    await lcd.setResistorRatio(7);                                       // Set regulator resistor ratio, (ratio code 0..7) → Promise<void>
    await lcd.setContrast(16);                                           // Set electronic volume, (value 0..63) → Promise<void>
    await lcd.setTempCompensation(-0.05);                                // Set temperature compensation, (-0.05 or -0.11 %/°C) → Promise<void>
                                                                         // UC1701 only
    await lcd.setTempCompensation(-0.11);                                // Set temperature compensation, (-0.05 or -0.11 %/°C) → Promise<void>
    await lcd.setPower(true, true, true);                                // Power control, (booster, regulator, follower) → Promise<void>

    // Display modes and orientation.
    await lcd.setInvert(true);                                           // Invert display, (on) → Promise<void>
    await sleep(1000);
    await lcd.setInvert(false);                                          // Invert display, (on) → Promise<void>
    await lcd.setAllOn(true);                                            // Force all pixels on, (on) → Promise<void>
    await sleep(1000);
    await lcd.setAllOn(false);                                           // Force all pixels on, (on) → Promise<void>
    await lcd.setFlip(true, true);                                       // Mirror display, (horizontal, vertical) → Promise<void>
                                                                         // relative to the constructor orientation; rewrites the picture
    await sleep(1500);
    await lcd.setFlip(false, false);                                     // Mirror display, (horizontal, vertical) → Promise<void>
    for (let line = 0; line < 64; line += 2) {
        await lcd.setStartLine(line);                                    // Scroll the image up, (line 0..63) → Promise<void>
        await sleep(50);
    }
    await lcd.setStartLine(0);                                           // Scroll the image up, (line 0..63) → Promise<void>

    // Power, maintenance and raw commands.
    await lcd.setDisplay(false);                                         // Display on/off, (on) → Promise<void>
    await sleep(1000);
    await lcd.setDisplay(true);                                          // Display on/off, (on) → Promise<void>
    await lcd.sleep();                                                   // Enter power save, () → Promise<void>
                                                                         // display off, all pixels on
    await sleep(1000);
    await lcd.wake();                                                    // Leave power save, () → Promise<void>
    await lcd.refresh();                                                 // Refresh the controller, () → Promise<void>
                                                                         // software reset, every cached setting again, then the picture
    await lcd.sendCommand(0xE3);                                         // Send raw command stream, (...bytes) → Promise<void>
                                                                         // NOP
    // await lcd.setNLine(13);       // N-line inversion, (lines 0..32) — NT7534Full only, in place of setTempCompensation
    // await lcd.sendCommand(0xE2);  // before cutting power: discharges the LCD capacitors
    console.log('pixel read back:', lit);
    connection.close();
    process.exit(0);
})().catch((e) => { console.error(e); process.exit(1); });
