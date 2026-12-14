//! UC1701 minimal example: 102 x 64 monochrome LCD (EA DOGS102) on a Raspberry Pi (Linux host).
//!
//! Wiring: SDA=GPIO10 (SPI0 MOSI), SCK=GPIO11, CS0=GPIO8 (CE0), CD=GPIO25, RST=GPIO17.
//! Minimal use: a border and a diagonal on the 102 x 64 panel.
use embedded_hal_bus::spi::ExclusiveDevice;
use gpio_cdev::{Chip, LineRequestFlags};
use linux_embedded_hal::{CdevPin, Delay, SpidevBus};
use periph::chips::display::uc1701::{Config, Uc1701Minimal};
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
    let dc = CdevPin::new(chip.get_line(25).unwrap().request(LineRequestFlags::OUTPUT, 0, "uc1701").unwrap()).unwrap(); // Create D/C# pin, (line=25) → CdevPin
    let res = CdevPin::new(chip.get_line(17).unwrap().request(LineRequestFlags::OUTPUT, 1, "uc1701").unwrap()).unwrap(); // Create RES# pin, (line=17) → CdevPin
    let mut spi = Spidev::open("/dev/spidev0.0").expect("open spidev");
    spi.configure(&SpidevOptions::new().max_speed_hz(4_000_000).mode(SpiModeFlags::SPI_MODE_0).build()).unwrap();
    let device = ExclusiveDevice::new_no_delay(SpidevBus(spi), NullCs).unwrap();
    let connection = DisplayConnection::new(device, dc, Some(res), None::<NoPin>, Delay, WireMode::Simplex) // Create display connection, (spi, dc, res, busy=None, delay, wire_mode)
        .unwrap();

    let mut lcd = Uc1701Minimal::new_spi(connection, Config::uc1701()).unwrap(); // Create UC1701 driver, (connection, config) → Uc1701Minimal
                                                                              // width 102, height 64, column_offset 30, bias 9, ratio 7, contrast 16

    lcd.clear(); // Clear framebuffer, ()
    for x in 0..102 {
        lcd.set_pixel(x, 0, true); // Set pixel, (x 0..101, y 0..63, on)
        lcd.set_pixel(x, 63, true); // Set pixel, (x 0..101, y 0..63, on)
        lcd.set_pixel(x, x / 2, true); // Set pixel, (x 0..101, y 0..63, on)
    }
    for y in 0..64 {
        lcd.set_pixel(0, y, true); // Set pixel, (x 0..101, y 0..63, on)
        lcd.set_pixel(101, y, true); // Set pixel, (x 0..101, y 0..63, on)
    }
    lcd.show().unwrap(); // Send framebuffer to the display, () → Result
}
