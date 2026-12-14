//! PCD8544 minimal example: 84 x 48 Nokia 5110 LCD module on a Raspberry Pi (Linux host).
//!
//! Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CE=GPIO8 (CE0), DC=GPIO25, RST=GPIO17.
//! Minimal use: a border and a diagonal on the 84 x 48 panel.
use embedded_hal_bus::spi::ExclusiveDevice;
use gpio_cdev::{Chip, LineRequestFlags};
use linux_embedded_hal::{CdevPin, Delay, SpidevBus};
use periph::chips::display::pcd8544::{Config, Pcd8544Minimal};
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

    let mut lcd = Pcd8544Minimal::new(connection, Config::default()).unwrap(); // Create PCD8544 driver, (connection, config) → Pcd8544Minimal
                                                                            // contrast 60 (0..90), bias 3 (0..7), temp_coefficient 0 (0..3)

    lcd.clear(); // Clear framebuffer, ()
    for x in 0..84 {
        lcd.set_pixel(x, 0, true); // Set pixel, (x 0..83, y 0..47, on)
        lcd.set_pixel(x, 47, true); // Set pixel, (x 0..83, y 0..47, on)
        lcd.set_pixel(x, x / 2, true); // Set pixel, (x 0..83, y 0..47, on)
    }
    for y in 0..48 {
        lcd.set_pixel(0, y, true); // Set pixel, (x 0..83, y 0..47, on)
        lcd.set_pixel(83, y, true); // Set pixel, (x 0..83, y 0..47, on)
    }
    lcd.show().unwrap(); // Send framebuffer to the display, () → Result
}
