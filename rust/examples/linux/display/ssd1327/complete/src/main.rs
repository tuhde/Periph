//! SSD1327 complete example: every Ssd1327Full method on a 1.5" 128 x 128 16-gray OLED module over I2C on a Raspberry Pi (Linux host).
//!
//! Wiring: SDA=GPIO2, SCL=GPIO3 (/dev/i2c-1), VCC = 3V3, panel supply VCC (8-18 V) on the module; address 0x3C (SA0 = VSS) or 0x3D (SA0 = VCI). For 4-wire SPI use Ssd1327SpiFull::new_spi with a DisplayBus (no BUSY). Complete use: drawing, bitmaps, partial update, contrast, modes, flip, scroll and sleep.
use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::display::ssd1327::Ssd1327Full;

fn sleep(ms: u64) {
    std::thread::sleep(std::time::Duration::from_millis(ms));
}

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x3C);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut lcd = Ssd1327Full::new(dev, addr, Delay, 128, 128, 0x00).expect("init SSD1327"); // Create SSD1327 driver, (i2c, addr=0x3C, delay, width=128, height=128, remap=0x00)

    lcd.clear(0);                                                           // Clear framebuffer, (gray 0..15)
    lcd.fill(3);                                                            // Fill framebuffer, (gray 0..15)
    lcd.set_pixel(64, 64, 15);                                              // Set pixel, (x, y, gray 0..15)
    println!("{}", lcd.get_pixel(64, 64));                                  // Read framebuffer pixel, (x, y) → gray 0..15
    lcd.draw_line(0, 0, 127, 127, 15);                                      // Draw line, (x0, y0, x1, y1, gray)
    lcd.draw_rect(10, 10, 50, 30, 12, false);                               // Draw rectangle outline, (x, y, w, h, gray, fill)
    lcd.draw_rect(70, 10, 50, 30, 8, true);                                 // Draw filled rectangle, (x, y, w, h, gray, fill)
    lcd.blit(10, 60, &[0x3C, 0x42, 0x81, 0x81, 0x81, 0x81, 0x42, 0x3C], 8, 8, 15).expect("blit");// Copy 1-bpp bitmap, (x, y, data, w, h, gray) → ()
    lcd.blit_gray(30, 60, &[0x10, 0x32, 0x54, 0x76], 8, 1).expect("blit_gray");// Copy 4-bpp bitmap, (x, y, data, w, h) → ()
    lcd.show().expect("show");                                              // Send framebuffer to the display, () → ()
    lcd.draw_rect(100, 100, 20, 20, 15, true);
    lcd.show_region(100, 100, 20, 20).expect("show_region");                // Send a window only, (x, y, w, h) → ()

    lcd.set_contrast(0x40).expect("set_contrast");                          // Set contrast, (value 0..255) → ()
    lcd.set_invert(true).expect("set_invert");                              // Invert display, (on) → ()
    sleep(500);
    lcd.set_invert(false).expect("set_invert");
    lcd.set_all_on(1).expect("set_all_on");                                 // Test modes, (mode 0 normal, 1 all GS15, 2 all GS0) → ()
    sleep(500);
    lcd.set_all_on(0).expect("set_all_on");
    lcd.set_flip(true, false).expect("set_flip");                           // Mirror the picture, (horizontal, vertical) → ()
    sleep(500);
    lcd.set_flip(false, false).expect("set_flip");
    lcd.set_remap(0x00).expect("set_remap");                                // Raw re-map byte, (value) → ()
    lcd.set_start_line(0).expect("set_start_line");                         // Display start line, (line 0..127) → ()
    lcd.set_display_offset(0).expect("set_display_offset");                 // Display offset, (offset 0..127) → ()
    lcd.set_multiplex(128).expect("set_multiplex");                         // Multiplex ratio, (ratio 16..128) → ()
    lcd.set_clock(1, 0).expect("set_clock");                                // Clock, (divide 1..16, osc 0..15) → ()
    lcd.set_phase_length(4, 7).expect("set_phase_length");                  // Phase length, (phase1 1..15, phase2 1..15) → ()
    lcd.set_second_precharge(false, 4).expect("set_second_precharge");      // Second pre-charge, (enable, period 1..15) → ()
    lcd.set_precharge_voltage(5).expect("set_precharge_voltage");           // Pre-charge voltage, (value 0..8) → ()
    lcd.set_vcomh(5).expect("set_vcomh");                                   // VCOMH level, (value 0..7) → ()
    lcd.set_gray_table(Some(&[1, 2, 3, 4, 6, 8, 10, 12, 14, 16, 18, 20, 22, 24, 28])).expect("set_gray_table");// Gray table, (Some(15 strictly increasing widths 1..63) or None) → ()
    lcd.set_gray_table(None).expect("set_gray_table");                      // Linear gray table
    lcd.set_vdd_regulator(true).expect("set_vdd_regulator");                // VDD regulator, (internal) → ()
    lcd.set_external_vsl(false).expect("set_external_vsl");                 // External VSL, (external) → ()
    lcd.set_gpio(2).expect("set_gpio");                                     // GPIO pins, (mode 0..3) → ()
    lcd.set_command_lock(false).expect("set_command_lock");                 // Command lock, (lock) → ()
    lcd.send_command(&[0x84]).expect("send_command");                       // Raw command bytes, (bytes) → ()
    lcd.set_display(true).expect("set_display");                            // Display on/off, (on) → ()

    lcd.set_scroll_horizontal(true, 0, 127, 0, 0, 63).expect("set_scroll_horizontal");// Scroll setup, (right, start_row, end_row, interval 0..7, start_col, end_col) → ()
    lcd.scroll_start().expect("scroll_start");                              // Start scrolling, () → ()
    sleep(3000);
    lcd.scroll_stop().expect("scroll_stop");                                // Stop scrolling and rewrite the RAM, () → ()
    lcd.sleep(true).expect("sleep");                                        // Enter sleep, (deep) → ()
    sleep(1000);
    lcd.wake().expect("wake");                                              // Leave sleep, () → ()
}
