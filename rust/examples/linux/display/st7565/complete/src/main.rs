//! ST7565 complete example: 128 x 64 monochrome LCD (EA DOGM128 or similar) on a Raspberry Pi (Linux host).
//!
//! Wiring: SI=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS1B=GPIO8 (CE0), A0=GPIO25, RSTB=GPIO17.
//! Complete: every Full method (set_n_line / set_high_power exist only on the ST7567 types).
use embedded_hal_bus::spi::ExclusiveDevice;
use gpio_cdev::{Chip, LineRequestFlags};
use linux_embedded_hal::{CdevPin, Delay, SpidevBus};
use periph::chips::display::st7565::{Config, St7565Full};
use periph::connection::display::{DisplayConnection, NoPin, WireMode};
use spidev::{SpiModeFlags, Spidev, SpidevOptions};
use std::thread::sleep;
use std::time::Duration;
// Dummy CS: spidev manages CS# in the kernel.
struct NullCs;
impl embedded_hal::digital::ErrorType for NullCs {
    type Error = core::convert::Infallible;
}
impl embedded_hal::digital::OutputPin for NullCs {
    fn set_low(&mut self) -> Result<(), Self::Error> {
        Ok(())
    }
    fn set_high(&mut self) -> Result<(), Self::Error> {
        Ok(())
    }
}

fn main() {
    let mut chip = Chip::new("/dev/gpiochip0").expect("open gpio chip");
    let dc = CdevPin::new(chip.get_line(25).unwrap().request(LineRequestFlags::OUTPUT, 0, "st7565").unwrap()).unwrap(); // Create D/C# pin, (line=25) → CdevPin
    let res = CdevPin::new(chip.get_line(17).unwrap().request(LineRequestFlags::OUTPUT, 1, "st7565").unwrap()).unwrap(); // Create RES# pin, (line=17) → CdevPin
    let mut spi = Spidev::open("/dev/spidev0.0").expect("open spidev");
    spi.configure(&SpidevOptions::new().max_speed_hz(4_000_000).mode(SpiModeFlags::SPI_MODE_0).build()).unwrap();
    let device = ExclusiveDevice::new_no_delay(SpidevBus(spi), NullCs).unwrap();
    let connection = DisplayConnection::new(device, dc, Some(res), None::<NoPin>, Delay, WireMode::Simplex) // Create display connection, (spi, dc, res, busy=None, delay, wire_mode)
        .unwrap();

    let mut lcd = St7565Full::new_spi(connection, Config::st7565()).unwrap(); // Create ST7565 driver, (connection, config) → St7565Full
                                                                              // width 128, height 64, column_offset 4, bias 9, ratio 6.5, contrast 22

    lcd.clear(); // Clear framebuffer, ()
                 // the panel is unchanged until show()
    lcd.fill(true); // Fill framebuffer, (on)
    lcd.fill(false); // Fill framebuffer, (on)
    lcd.draw_rect(0, 0, 128, 64, true, false); // Draw rectangle, (x, y, w, h, on, fill)
    lcd.draw_line(0, 0, 127, 63, true); // Draw line, (x0, y0, x1, y1, on)
    lcd.draw_rect(10, 10, 30, 20, true, true); // Draw rectangle, (x, y, w, h, on, fill)
    lcd.set_pixel(64, 32, true); // Set pixel, (x, y, on)
    let lit = lcd.get_pixel(64, 32); // Read framebuffer pixel, (x, y) → bool
                                     // reads the framebuffer, not the panel
    lcd.blit(100, 16, &[0x3C, 0x42, 0x81, 0xA5, 0x81, 0xA5, 0x99, 0x42], 1).unwrap(); // Copy bitmap, (x, y multiple of 8, columns, height_pages) → Result
    lcd.show().unwrap(); // Send framebuffer to the display, () → Result
    sleep(Duration::from_secs(2));
    lcd.show_page(2).unwrap(); // Send one framebuffer page, (page 0..7) → Result
    lcd.write_icons(&[0u8; 128]).unwrap(); // Write the icon line, (width bytes, bit 0 used) → Result

    // Contrast: the ratio is the coarse control, the electronic volume the fine one.
    lcd.set_contrast(30).unwrap(); // Set electronic volume, (value 0..63) → Result
    lcd.set_regulation_ratio(6.0).unwrap(); // Set regulator resistor ratio, (ratio 3.0..6.5 step 0.5) → Result
    lcd.set_bias(7).unwrap(); // Set LCD bias, (7 or 9) → Result
    sleep(Duration::from_secs(1));
    lcd.set_bias(9).unwrap(); // Set LCD bias, (7 or 9) → Result
    lcd.set_regulation_ratio(6.5).unwrap(); // Set regulator resistor ratio, (ratio 3.0..6.5 step 0.5) → Result
    lcd.set_contrast(22).unwrap(); // Set electronic volume, (value 0..63) → Result
    lcd.set_booster(4).unwrap(); // Set booster level, (4, 5 or 6) → Result
                                 // on the ST7565R it must match the capacitor wiring
    lcd.set_power(true, true, true).unwrap(); // Power control, (booster, regulator, follower) → Result

    // Display modes and orientation.
    lcd.set_invert(true).unwrap(); // Invert display, (on) → Result
    sleep(Duration::from_secs(1));
    lcd.set_invert(false).unwrap(); // Invert display, (on) → Result
    lcd.set_all_on(true).unwrap(); // Force all pixels on, (on) → Result
    sleep(Duration::from_secs(1));
    lcd.set_all_on(false).unwrap(); // Force all pixels on, (on) → Result
    lcd.set_flip(true, true).unwrap(); // Mirror display, (horizontal, vertical) → Result
                                       // relative to the configured orientation
    sleep(Duration::from_millis(1500));
    lcd.set_flip(false, false).unwrap(); // Mirror display, (horizontal, vertical) → Result
    for line in (0..64).step_by(2) {
        lcd.set_start_line(line).unwrap(); // Scroll the image up, (line 0..63) → Result
        sleep(Duration::from_millis(50));
    }
    lcd.set_start_line(0).unwrap(); // Scroll the image up, (line 0..63) → Result

    // Power, maintenance and raw commands.
    lcd.set_display(false).unwrap(); // Display on/off, (on) → Result
    sleep(Duration::from_secs(1));
    lcd.set_display(true).unwrap(); // Display on/off, (on) → Result
    lcd.sleep().unwrap(); // Enter power save, () → Result
                          // allow 250 ms before removing power
    sleep(Duration::from_secs(1));
    lcd.wake().unwrap(); // Leave power save, () → Result
    lcd.refresh().unwrap(); // Refresh the controller, () → Result
                            // software reset, every cached setting again, then the picture
    lcd.send_command(&[0xE3]).unwrap(); // Send raw command stream, (bytes) → Result
                                        // NOP
    // lcd.set_n_line(13)?;       // N-line inversion, (lines 0..32) — ST7567A types only
    // lcd.set_high_power(true)?; // High-power mode, (on) — ST7567A types only
    println!("pixel read back: {lit}");
}
