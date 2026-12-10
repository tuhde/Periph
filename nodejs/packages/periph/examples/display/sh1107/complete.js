// SH1107 complete example: 1.5" 128 x 128 OLED module (SH1107) over I2C on a Raspberry Pi (Node.js).
// Wiring: SDA=GPIO2, SCL=GPIO3 (/dev/i2c-1), VCC = 3V3; address 0x3C (SA0 = VSS) or 0x3D (SA0 = VDD1). Complete: every Full method - drawing, contrast, invert, flip, scroll, drive tuning, reads, sleep.
'use strict';
const { I2CConnection } = require('../../../src/connection/i2c');
const { SH1107Full } = require('../../../src/chips/display/sh1107');

const connection = new I2CConnection(1, 0x3C);                        // Create I2C connection, (busNumber=1, addr=0x3C)
const lcd = new SH1107Full(connection);                               // Create SH1107 driver, (connection, width=128, height=128, internalDcdc=true)

(async () => {
    await lcd.ready();
    // Framebuffer drawing: everything is composed in RAM and sent with show().
    lcd.clear();                                                      // Clear framebuffer, ()
                                                                      // zeroes every pixel of the framebuffer; the panel is unchanged until show()
    lcd.fill(true);                                                   // Fill framebuffer, (on=true)
                                                                      // sets (or clears) every pixel
    lcd.fill(false);                                                  // Fill framebuffer, (on=true)
    lcd.drawRect(0, 0, 128, 128);                                     // Draw rectangle, (x, y, w, h, on=true, fill=false)
                                                                      // one-pixel outline around the whole panel
    lcd.drawLine(0, 0, 127, 63);                                      // Draw line, (x0, y0, x1, y1, on=true)
                                                                      // Bresenham line into the framebuffer
    lcd.drawLine(0, 63, 127, 0);                                      // Draw line, (x0, y0, x1, y1, on=true)
    lcd.drawRect(10, 10, 30, 20, true, true);                         // Draw rectangle, (x, y, w, h, on=true, fill=false)
                                                                      // filled rectangle
    lcd.drawRect(18, 16, 14, 8, false, true);                         // Draw rectangle, (x, y, w, h, on=true, fill=false)
                                                                      // on=false clears pixels: a hole in the filled rectangle
    lcd.setPixel(64, 32, true);                                       // Set pixel, (x, y, on=true)
    const lit = lcd.getPixel(64, 32);                                 // Read framebuffer pixel, (x, y) → boolean
                                                                      // reads the framebuffer, not the panel
    const icon = Buffer.from([0x3C, 0x42, 0x81, 0xA5, 0x81, 0xA5, 0x99, 0x42, 0x3C, 0x00, 0x7E, 0x81, 0x81, 0x81, 0x7E, 0x00]);
    lcd.blit(100, 16, icon, 2);                                       // Copy bitmap, (x, y multiple of 8, columns, heightPages=1)
                                                                      // two page rows of 8 columns, bit 0 = top pixel
    await lcd.show();                                                 // Send framebuffer to the display, () → Promise<void>
                                                                      // per page: page + column command, then 128 data bytes in 31-byte chunks
    await new Promise((r) => setTimeout(r, 2000));
    await lcd.showPage(2);                                            // Send one framebuffer page, (page 0..15) → Promise<void>
                                                                      // cheaper partial update of 8 rows

    // Contrast and display modes.
    await lcd.setContrast(0x20);                                      // Set contrast, (value 0..255) → Promise<void>
                                                                      // segment drive current; reset value is 0x80
    await new Promise((r) => setTimeout(r, 800));
    await lcd.setContrast(0x80);                                      // Set contrast, (value 0..255) → Promise<void>
    await lcd.setInvert(true);                                        // Invert display, (on) → Promise<void>
                                                                      // RAM 0 = pixel on; RAM is unchanged
    await new Promise((r) => setTimeout(r, 800));
    await lcd.setInvert(false);                                       // Invert display, (on) → Promise<void>
    await lcd.setAllOn(true);                                         // Force all pixels on, (on) → Promise<void>
                                                                      // test mode, RAM is kept
    await new Promise((r) => setTimeout(r, 800));
    await lcd.setAllOn(false);                                        // Force all pixels on, (on) → Promise<void>
    await lcd.setFlip(true, true);                                    // Mirror display, (horizontal, vertical) → Promise<void>
                                                                      // segment re-map and COM scan direction; framebuffer unchanged
    await new Promise((r) => setTimeout(r, 1500));
    await lcd.setFlip(false, false);                                  // Mirror display, (horizontal, vertical) → Promise<void>

    // Hardware vertical scroll and drive tuning.
    for (let line = 0; line < 128; line += 2) {
        await lcd.setStartLine(line);                                 // Scroll the image up, (line 0..127) → Promise<void>
                                                                      // RAM line shown at COM0; the image wraps around
        await new Promise((r) => setTimeout(r, 30));
    }
    await lcd.setStartLine(0);                                        // Scroll the image up, (line 0..127) → Promise<void>
    await lcd.setDisplayOffset(0);                                    // Set COM offset, (offset 0..127) → Promise<void>
                                                                      // shifts the COM mapping
    await lcd.setMultiplex(128);                                      // Set multiplex ratio, (ratio 1..128) → Promise<void>
                                                                      // number of driven rows
    await lcd.setClock(1, 5);                                         // Set clock, (divide 1..16, osc 0..15) → Promise<void>
                                                                      // divide ratio 1 at the nominal oscillator frequency
    await lcd.setPrecharge(2, 2);                                     // Set pre-charge, (precharge 0..15, discharge 1..15) → Promise<void>
                                                                      // pre-charge and discharge periods in display clocks
    await lcd.setVcomDeselect(0x35);                                  // Set VCOM deselect level, (value 0..255) → Promise<void>
    await lcd.setAddressingMode('vertical');                          // Set addressing mode, (mode 'page'|'vertical') → Promise<void>
                                                                      // show() then writes column by column
    await lcd.show();                                                 // Send framebuffer to the display, () → Promise<void>
    await lcd.setAddressingMode('page');                              // Set addressing mode, (mode 'page'|'vertical') → Promise<void>

    // Reads (I2C only) and raw commands.
    const status = await lcd.readStatus();                            // Read status, () → Promise<number>
                                                                      // bit 7 BUSY, bit 6 = 1 when the display is off, bits 5..0 = chip ID 0x07
    const ram = await lcd.readPage(0, 0, 8);                          // Read display RAM, (page 0..15, column, n) → Promise<Buffer>
                                                                      // sets the address and discards the dummy byte
    await lcd.sendCommand(0xE3);                                      // Send raw command stream, (...bytes) → Promise<void>
                                                                      // NOP

    // Power.
    await lcd.setDisplay(false);                                      // Display on/off, (on) → Promise<void>
                                                                      // RAM and settings are kept
    await new Promise((r) => setTimeout(r, 1000));
    await lcd.setDisplay(true);                                       // Display on/off, (on) → Promise<void>
    await lcd.sleep();                                                // Enter sleep, () → Promise<void>
                                                                      // display off; the DC-DC stops
    await new Promise((r) => setTimeout(r, 1000));
    await lcd.wake();                                                 // Leave sleep, () → Promise<void>
                                                                      // display on and a 100 ms wait for VPP
    await lcd.setDcdc(true, 0);                                       // Switch the internal DC-DC, (on, freq=0) → Promise<void>
                                                                      // issue while the display is off; freq 0..7 sets the switching frequency; false selects an external VPP
    console.log(`status 0x${status.toString(16)}, lit ${lit}, ram ${ram.toString("hex")}`);
    connection.close();
    process.exit(0);
})().catch((e) => { console.error(e); process.exit(1); });
