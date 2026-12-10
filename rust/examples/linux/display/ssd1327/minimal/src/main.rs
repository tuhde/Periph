//! SSD1327 minimal example: 1.5" 128 x 128 16-gray OLED module (SSD1327) over I2C on a Raspberry Pi (Linux host).
//!
//! Wiring: SDA=GPIO2, SCL=GPIO3 (/dev/i2c-1), VCC = 3V3, panel supply VCC (8-18 V) on the module; address 0x3C (SA0 = VSS) or 0x3D (SA0 = VCI). For 4-wire SPI use Ssd1327SpiFull::new_spi with a DisplayBus (no BUSY). Minimal use: a gray ramp, a border and a diagonal.
use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::display::ssd1327::Ssd1327Minimal;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x3C);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut lcd = Ssd1327Minimal::new(dev, addr, Delay, 128, 128, 0x00).expect("init SSD1327"); // Create SSD1327 driver, (i2c, addr=0x3C, delay, width=128, height=128, remap=0x00)

    lcd.clear(0);                                                           // Clear framebuffer, (gray 0..15)
    for x in 0..128 {
        for y in 8..24 {
            lcd.set_pixel(x, y, (x >> 3) as u8);                            // Set pixel, (x 0..127, y 0..127, gray 0..15)
        }
        lcd.set_pixel(x, 0, 15);                                            // Set pixel, (x 0..127, y 0..127, gray 0..15)
        lcd.set_pixel(x, 127, 15);                                          // Set pixel, (x 0..127, y 0..127, gray 0..15)
        lcd.set_pixel(x, x, 10);                                            // Set pixel, (x 0..127, y 0..127, gray 0..15)
    }
    for y in 0..128 {
        lcd.set_pixel(0, y, 15);                                            // Set pixel, (x 0..127, y 0..127, gray 0..15)
        lcd.set_pixel(127, y, 15);                                          // Set pixel, (x 0..127, y 0..127, gray 0..15)
    }
    lcd.show().expect("show");                                              // Send framebuffer to the display, () → ()
}
