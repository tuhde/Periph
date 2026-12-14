//! ILI9488 minimal example: 320 x 480 TFT module on a Raspberry Pi (Linux host).
//!
//! Wiring: SDA=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RES=GPIO17, BL=GPIO24.
use embedded_hal_bus::spi::ExclusiveDevice;
use gpio_cdev::{Chip, LineRequestFlags};
use linux_embedded_hal::{CdevPin, Delay, SpidevBus};
use periph::chips::display::ili9488::{color565, Ili9488Minimal, BLUE, RED, WHITE};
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
    let dc = CdevPin::new(chip.get_line(25).unwrap().request(LineRequestFlags::OUTPUT, 0, "ili9488").unwrap()).unwrap(); // Create D/C# pin, (line=25) → CdevPin
    let res = CdevPin::new(chip.get_line(17).unwrap().request(LineRequestFlags::OUTPUT, 1, "ili9488").unwrap()).unwrap(); // Create RES# pin, (line=17) → CdevPin
    let bl = CdevPin::new(chip.get_line(24).unwrap().request(LineRequestFlags::OUTPUT, 0, "ili9488").unwrap()).unwrap(); // Create backlight pin, (line=24) → CdevPin
    let mut spi = Spidev::open("/dev/spidev0.0").expect("open spidev");
    spi.configure(&SpidevOptions::new().max_speed_hz(20_000_000).mode(SpiModeFlags::SPI_MODE_0).build()).unwrap();
    let device = ExclusiveDevice::new_no_delay(SpidevBus(spi), NullCs).unwrap();
    let connection = DisplayConnection::new(device, dc, Some(res), None::<NoPin>, Delay, WireMode::Simplex) // Create display connection, (spi, dc, res, busy=None, delay, wire_mode)
        .unwrap()
        .with_backlight(bl) // Attach backlight, (pin) → DisplayConnection
        .unwrap();

    let mut tft = Ili9488Minimal::new(connection, 0, true, false, true).unwrap(); // Create ILI9488 driver, (bus, rotation, mirror_x, invert, bgr) → Ili9488Minimal

    tft.fill(BLUE).unwrap(); // Fill screen, (color) → Result
    tft.fill_rect(40, 40, 160, 100, RED).unwrap(); // Fill rectangle, (x, y, w, h, color) → Result
    tft.draw_pixel(160, 240, WHITE).unwrap(); // Set one pixel, (x, y, color) → Result
    for n in (0..=255u8).step_by(8) {
        let color = color565(n, 255 - n, 128); // Pack RGB888, (r, g, b) → u16 RGB565
        tft.fill_rect(40, 180, 240, 60, color).unwrap(); // Fill rectangle, (x, y, w, h, color) → Result
        std::thread::sleep(std::time::Duration::from_millis(50));
    }
}
