//! PCD8544 demo example: 84 x 48 Nokia 5110 LCD module on a Raspberry Pi (Linux host).
//!
//! Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CE=GPIO8 (CE0), DC=GPIO25, RST=GPIO17.
//! Demo: bouncing ball, contrast sweep, inversion and power-down.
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

    // --- Bounce a ball inside a border for 10 s at about 5 frames per second ---
    // This LCD responds slowly, so a higher frame rate would only smear the ball.
    lcd.clear(); // Clear framebuffer, ()
    lcd.draw_rect(0, 0, 84, 48, true, false); // Draw rectangle, (x, y, w, h, on, fill)
    let (mut bx, mut by, mut dx, mut dy) = (10, 8, 3, 2);
    for _ in 0..50 {
        lcd.draw_rect(bx, by, 4, 4, false, true); // Draw rectangle, (x, y, w, h, on, fill)
        if !(1..=79).contains(&(bx + dx)) {
            dx = -dx;
        }
        if !(1..=43).contains(&(by + dy)) {
            dy = -dy;
        }
        bx += dx;
        by += dy;
        lcd.draw_rect(bx, by, 4, 4, true, true); // Draw rectangle, (x, y, w, h, on, fill)
        lcd.show().unwrap(); // Send framebuffer to the display, () → Result
        sleep(Duration::from_millis(200));
    }

    // --- Sweep the contrast 10 steps below to 10 steps above the start value and back ---
    let start = 60i32;
    for i in 0..=40i32 {
        let offset = if i <= 10 { -i } else if i <= 30 { i - 20 } else { 40 - i };
        lcd.set_contrast((start + offset).clamp(0, 90) as u8).unwrap(); // Set LCD voltage VOP, (value 0..90) → Result
        sleep(Duration::from_millis(150));
    }

    // --- Invert twice, then power down with a blank RAM ---
    for _ in 0..2 {
        lcd.set_invert(true).unwrap(); // Invert display, (on) → Result
        sleep(Duration::from_millis(400));
        lcd.set_invert(false).unwrap(); // Invert display, (on) → Result
        sleep(Duration::from_millis(400));
    }
    lcd.sleep().unwrap(); // Enter power-down, () → Result
}
