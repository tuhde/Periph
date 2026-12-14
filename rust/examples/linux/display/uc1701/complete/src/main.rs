//! UC1701 complete example: 102 x 64 monochrome LCD (EA DOGS102) on a Raspberry Pi (Linux host).
//!
//! Wiring: SDA=GPIO10 (SPI0 MOSI), SCK=GPIO11, CS0=GPIO8 (CE0), CD=GPIO25, RST=GPIO17.
//! Complete: every Full method (the Nt7534 types swap set_temp_compensation for set_n_line).
use embedded_hal_bus::spi::ExclusiveDevice;
use gpio_cdev::{Chip, LineRequestFlags};
use linux_embedded_hal::{CdevPin, Delay, SpidevBus};
use periph::chips::display::uc1701::{Config, Uc1701Full};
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
    let dc = CdevPin::new(chip.get_line(25).unwrap().request(LineRequestFlags::OUTPUT, 0, "uc1701").unwrap()).unwrap(); // Create D/C# pin, (line=25) → CdevPin
    let res = CdevPin::new(chip.get_line(17).unwrap().request(LineRequestFlags::OUTPUT, 1, "uc1701").unwrap()).unwrap(); // Create RES# pin, (line=17) → CdevPin
    let mut spi = Spidev::open("/dev/spidev0.0").expect("open spidev");
    spi.configure(&SpidevOptions::new().max_speed_hz(4_000_000).mode(SpiModeFlags::SPI_MODE_0).build()).unwrap();
    let device = ExclusiveDevice::new_no_delay(SpidevBus(spi), NullCs).unwrap();
    let connection = DisplayConnection::new(device, dc, Some(res), None::<NoPin>, Delay, WireMode::Simplex) // Create display connection, (spi, dc, res, busy=None, delay, wire_mode)
        .unwrap();

    let mut lcd = Uc1701Full::new_spi(connection, Config::uc1701()).unwrap(); // Create UC1701 driver, (connection, config) → Uc1701Full
                                                                              // width 102, height 64, column_offset 30, bias 9, ratio 7, contrast 16

    lcd.clear(); // Clear framebuffer, ()
                 // the panel is unchanged until show()
    lcd.fill(true); // Fill framebuffer, (on)
    lcd.fill(false); // Fill framebuffer, (on)
    lcd.draw_rect(0, 0, 102, 64, true, false); // Draw rectangle, (x, y, w, h, on, fill)
    lcd.draw_line(0, 0, 101, 63, true); // Draw line, (x0, y0, x1, y1, on)
    lcd.draw_rect(10, 10, 30, 20, true, true); // Draw rectangle, (x, y, w, h, on, fill)
    lcd.set_pixel(51, 32, true); // Set pixel, (x, y, on)
    let lit = lcd.get_pixel(51, 32); // Read framebuffer pixel, (x, y) → bool
                                     // reads the framebuffer, not the panel
    lcd.blit(80, 16, &[0x3C, 0x42, 0x81, 0xA5, 0x81, 0xA5, 0x99, 0x42], 1).unwrap(); // Copy bitmap, (x, y multiple of 8, columns, height_pages) → Result
    lcd.show().unwrap(); // Send framebuffer to the display, () → Result
    sleep(Duration::from_secs(2));
    lcd.show_page(2).unwrap(); // Send one framebuffer page, (page 0..7) → Result
    lcd.write_icons(&[0u8; 102]).unwrap(); // Write the icon line, (width bytes, bit 0 used) → Result

    // Contrast: the ratio is the coarse control, the electronic volume the fine one.
    lcd.set_contrast(24).unwrap(); // Set electronic volume, (value 0..63) → Result
                                    // at ratios 5..7 limited to 62, 48 and 37 (VLCD below 11.5 V)
    lcd.set_resistor_ratio(6).unwrap(); // Set regulator resistor ratio, (ratio code 0..7) → Result
    lcd.set_bias(7).unwrap(); // Set LCD bias, (7 or 9) → Result
    sleep(Duration::from_secs(1));
    lcd.set_bias(9).unwrap(); // Set LCD bias, (7 or 9) → Result
    lcd.set_resistor_ratio(7).unwrap(); // Set regulator resistor ratio, (ratio code 0..7) → Result
    lcd.set_contrast(16).unwrap(); // Set electronic volume, (value 0..63) → Result
    lcd.set_temp_compensation(-0.05).unwrap(); // Set temperature compensation, (-0.05 or -0.11 %/°C) → Result
                                                 // UC1701 only
    lcd.set_temp_compensation(-0.11).unwrap(); // Set temperature compensation, (-0.05 or -0.11 %/°C) → Result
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
                          // display off, all pixels on
    sleep(Duration::from_secs(1));
    lcd.wake().unwrap(); // Leave power save, () → Result
    lcd.refresh().unwrap(); // Refresh the controller, () → Result
                            // software reset, every cached setting again, then the picture
    lcd.send_command(&[0xE3]).unwrap(); // Send raw command stream, (bytes) → Result
                                        // NOP
    // lcd.set_n_line(13)?;          // N-line inversion, (lines 0..32) — Nt7534Full only, in place of set_temp_compensation
    // lcd.send_command(&[0xE2])?;   // before cutting power: discharges the LCD capacitors
    println!("pixel read back: {lit}");
}
