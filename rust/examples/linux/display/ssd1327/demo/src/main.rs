//! SSD1327 demo example: 1.5" 128 x 128 16-gray OLED module (SSD1327) over I2C on a Raspberry Pi (Linux host).
//!
//! Wiring: SDA=GPIO2, SCL=GPIO3 (/dev/i2c-1), VCC = 3V3, panel supply VCC (8-18 V) on the module; address 0x3C (SA0 = VSS) or 0x3D (SA0 = VCI). For 4-wire SPI use Ssd1327SpiFull::new_spi with a DisplayBus (no BUSY). Demo: 16 gray bars with a border and diagonal, a contrast fade, inverse flashes, a gamma gray table, hardware scroll and sleep.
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

    let draw_ramp = |lcd: &mut Ssd1327Full<_>| {
        lcd.clear(0);                                                       // Clear framebuffer, (gray 0..15)
        for g in 0..16 {
            lcd.draw_rect(g * 8, 0, 8, 128, g as u8, true);                 // Draw filled rectangle, (x, y, w, h, gray, fill)
        }
        lcd.draw_rect(0, 0, 128, 128, 15, false);                           // Draw rectangle outline, (x, y, w, h, gray, fill)
        lcd.draw_line(0, 0, 127, 127, 8);                                   // Draw line, (x0, y0, x1, y1, gray)
        lcd.show().expect("show");                                          // Send framebuffer to the display, () → ()
    };

    // --- 16 vertical gray bars ---
    // Bar g has gray level g, so the ramp shows the whole linear gray-scale table.
    draw_ramp(&mut lcd);

    // --- Fade the contrast down and back up ---
    for v in (0..=255u8).rev().step_by(5).chain((0..=255u8).step_by(5)) {
        lcd.set_contrast(v).expect("set_contrast");                         // Set contrast, (value 0..255) → ()
        sleep(20);
    }

    // --- Flash the inverse display twice ---
    for _ in 0..2 {
        lcd.set_invert(true).expect("set_invert");                          // Invert display, (on) → ()
        sleep(400);
        lcd.set_invert(false).expect("set_invert");                         // Invert display, (on) → ()
        sleep(400);
    }

    // --- Gamma-corrected gray table ---
    // Squared pulse widths make the dark bars darker; the framebuffer is redrawn unchanged.
    let mut gamma = [0u8; 15];
    for (i, w) in gamma.iter_mut().enumerate() {
        let g = (i + 1) as u32;
        *w = (1 + g * g * 27 / 196 + g) as u8;
    }
    lcd.set_gray_table(Some(&gamma)).expect("set_gray_table");              // Gray table, (Some(15 strictly increasing widths 1..63) or None) → ()
    draw_ramp(&mut lcd);
    sleep(2000);
    lcd.set_gray_table(None).expect("set_gray_table");                      // Gray table, (None = linear) → ()
    draw_ramp(&mut lcd);

    // --- Hardware horizontal scroll for five seconds ---
    lcd.set_scroll_horizontal(true, 0, 127, 0, 0, 63).expect("set_scroll_horizontal");// Scroll setup, (right, start_row, end_row, interval 0..7, start_col, end_col) → ()
    lcd.scroll_start().expect("scroll_start");                              // Start scrolling, () → ()
    sleep(5000);
    lcd.scroll_stop().expect("scroll_stop");                                // Stop scrolling and rewrite the RAM, () → ()

    // --- Power down ---
    // Deep sleep switches the display and the internal VDD regulator off; the RAM is kept.
    lcd.sleep(true).expect("sleep");                                        // Enter sleep, (deep) → ()
}
