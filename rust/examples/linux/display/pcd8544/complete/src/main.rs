//! PCD8544 complete example: 84 x 48 Nokia 5110 LCD module on a Raspberry Pi (Linux host).
//!
//! Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CE=GPIO8 (CE0), DC=GPIO25, RST=GPIO17.
//! Complete: every Full method - drawing, contrast, modes, power-down.
use std::thread::sleep;
use std::time::Duration;

use embedded_hal_bus::spi::ExclusiveDevice;
use gpio_cdev::{Chip, LineRequestFlags};
use linux_embedded_hal::{CdevPin, Delay, SpidevBus};
use periph::chips::display::pcd8544::{Config, Pcd8544Full};
use periph::connection::display::{DisplayConnection, NoPin, WireMode};
use spidev::{SpiModeFlags, Spidev, SpidevOptions};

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
    let dc = CdevPin::new(chip.get_line(25).unwrap().request(LineRequestFlags::OUTPUT, 0, "pcd8544").unwrap()).unwrap(); // Create D/C# pin, (line=25) → CdevPin
    let res = CdevPin::new(chip.get_line(17).unwrap().request(LineRequestFlags::OUTPUT, 1, "pcd8544").unwrap()).unwrap(); // Create RES# pin, (line=17) → CdevPin
    let mut spi = Spidev::open("/dev/spidev0.0").expect("open spidev");
    spi.configure(&SpidevOptions::new().max_speed_hz(4_000_000).mode(SpiModeFlags::SPI_MODE_0).build()).unwrap();
    let device = ExclusiveDevice::new_no_delay(SpidevBus(spi), NullCs).unwrap();
    let connection = DisplayConnection::new(device, dc, Some(res), None::<NoPin>, Delay, WireMode::Simplex) // Create display connection, (spi, dc, res, busy=None, delay, wire_mode)
        .unwrap();

    let mut lcd = Pcd8544Full::new(connection, Config::default()).unwrap(); // Create PCD8544 driver, (connection, config) → Pcd8544Full
                                                                            // contrast 60 (0..90), bias 3 (0..7), temp_coefficient 0 (0..3)

    // Contrast troubleshooting: blank screen → VOP too low, solid black → too high; adjust
    // contrast first, then bias (many Nokia modules use bias 4).

    // Framebuffer drawing: everything is composed in RAM and sent with show().
    lcd.clear(); // Clear framebuffer, ()
    // the panel is unchanged until show()
    lcd.fill(true); // Fill framebuffer, (on)
    lcd.fill(false); // Fill framebuffer, (on)
    lcd.draw_rect(0, 0, 84, 48, true, false); // Draw rectangle, (x, y, w, h, on, fill)
    lcd.draw_line(0, 0, 83, 47, true); // Draw line, (x0, y0, x1, y1, on)
    lcd.draw_rect(6, 6, 20, 14, true, true); // Draw rectangle, (x, y, w, h, on, fill)
    lcd.set_pixel(42, 24, true); // Set pixel, (x, y, on)
    let lit = lcd.get_pixel(42, 24); // Read framebuffer pixel, (x, y) → bool
    // reads the framebuffer, not the panel
    let icon = [0x3C, 0x42, 0x81, 0xA5, 0x81, 0xA5, 0x99, 0x42];
    lcd.blit(60, 16, &icon, 1).unwrap(); // Copy bitmap, (x, y multiple of 8, columns, height_pages) → Result
    lcd.show().unwrap(); // Send framebuffer to the display, () → Result
    sleep(Duration::from_millis(2000));
    lcd.show_page(2).unwrap(); // Send one framebuffer bank, (page 0..5) → Result
    // cheaper partial update of 8 rows

    // LCD drive: contrast (VOP) first, bias second.
    lcd.set_contrast(70).unwrap(); // Set LCD voltage VOP, (value 0..90) → Result
    // VLCD = 3.06 V + VOP * 0.06 V; 0 switches the generator off
    sleep(Duration::from_millis(1000));
    lcd.set_contrast(60).unwrap(); // Set LCD voltage VOP, (value 0..90) → Result
    lcd.set_bias(4).unwrap(); // Set bias system, (bias 0..7) → Result
    // 1/(11 - bias)
    sleep(Duration::from_millis(1000));
    lcd.set_bias(3).unwrap(); // Set bias system, (bias 0..7) → Result
    lcd.set_temp_coefficient(2).unwrap(); // Set VLCD temperature coefficient, (tc 0..3) → Result
    // about 1, 9, 17, 24 mV/K
    lcd.set_temp_coefficient(0).unwrap(); // Set VLCD temperature coefficient, (tc 0..3) → Result

    // Display modes.
    lcd.set_invert(true).unwrap(); // Invert display, (on) → Result
    // RAM is unchanged
    sleep(Duration::from_millis(1000));
    lcd.set_invert(false).unwrap(); // Invert display, (on) → Result
    lcd.set_all_on(true).unwrap(); // Force all segments on, (on) → Result
    // RAM is kept
    sleep(Duration::from_millis(1000));
    lcd.set_all_on(false).unwrap(); // Force all segments on, (on) → Result
    lcd.set_display(false).unwrap(); // Display on/off, (on) → Result
    // off blanks the panel; RAM and settings are kept
    sleep(Duration::from_millis(1000));
    lcd.set_display(true).unwrap(); // Display on/off, (on) → Result

    // Power, maintenance and raw commands.
    lcd.sleep().unwrap(); // Enter power-down, () → Result
    // blanks and zeroes the display RAM, keeps the framebuffer
    sleep(Duration::from_millis(1000));
    lcd.wake().unwrap(); // Leave power-down, () → Result
    // rewrites the RAM from the framebuffer
    lcd.refresh().unwrap(); // Reset and restore the controller, () → Result
    // hardware reset, every cached setting, the picture
    lcd.send_command(&[0x00]).unwrap(); // Send raw command bytes, (bytes) → Result
    // NOP; leave the basic instruction set selected
    println!("pixel read back: {}", lit);
}
