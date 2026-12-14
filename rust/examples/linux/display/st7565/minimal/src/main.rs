//! ST7565 minimal example: 128 x 64 monochrome LCD (EA DOGM128 or similar) on a Raspberry Pi (Linux host).
//!
//! Wiring: SI=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS1B=GPIO8 (CE0), A0=GPIO25, RSTB=GPIO17.
//! Minimal use: a border and a diagonal on the 128 x 64 panel.
use embedded_hal_bus::spi::ExclusiveDevice;
use gpio_cdev::{Chip, LineRequestFlags};
use linux_embedded_hal::{CdevPin, Delay, SpidevBus};
use periph::chips::display::st7565::{Config, St7565Minimal};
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
    let dc = CdevPin::new(chip.get_line(25).unwrap().request(LineRequestFlags::OUTPUT, 0, "st7565").unwrap()).unwrap(); // Create D/C# pin, (line=25) → CdevPin
    let res = CdevPin::new(chip.get_line(17).unwrap().request(LineRequestFlags::OUTPUT, 1, "st7565").unwrap()).unwrap(); // Create RES# pin, (line=17) → CdevPin
    let mut spi = Spidev::open("/dev/spidev0.0").expect("open spidev");
    spi.configure(&SpidevOptions::new().max_speed_hz(4_000_000).mode(SpiModeFlags::SPI_MODE_0).build()).unwrap();
    let device = ExclusiveDevice::new_no_delay(SpidevBus(spi), NullCs).unwrap();
    let connection = DisplayConnection::new(device, dc, Some(res), None::<NoPin>, Delay, WireMode::Simplex) // Create display connection, (spi, dc, res, busy=None, delay, wire_mode)
        .unwrap();

    let mut lcd = St7565Minimal::new_spi(connection, Config::st7565()).unwrap(); // Create ST7565 driver, (connection, config) → St7565Minimal
                                                                              // width 128, height 64, column_offset 4, bias 9, ratio 6.5, contrast 22

    lcd.clear(); // Clear framebuffer, ()
    for x in 0..128 {
        lcd.set_pixel(x, 0, true); // Set pixel, (x 0..127, y 0..63, on)
        lcd.set_pixel(x, 63, true); // Set pixel, (x 0..127, y 0..63, on)
        lcd.set_pixel(x, x / 2, true); // Set pixel, (x 0..127, y 0..63, on)
    }
    for y in 0..64 {
        lcd.set_pixel(0, y, true); // Set pixel, (x 0..127, y 0..63, on)
        lcd.set_pixel(127, y, true); // Set pixel, (x 0..127, y 0..63, on)
    }
    lcd.show().unwrap(); // Send framebuffer to the display, () → Result
}
