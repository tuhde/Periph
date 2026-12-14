//! ST7565 demo example: 128 x 64 monochrome LCD (EA DOGM128 or similar) on a Raspberry Pi (Linux host).
//!
//! Wiring: SI=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS1B=GPIO8 (CE0), A0=GPIO25, RSTB=GPIO17.
//! Demo: bouncing ball, contrast sweep, inversion, rotation, scroll and power save.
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

    // --- Bounce a ball inside a border for 10 s at about 10 frames per second ---
    // LCDs respond slowly, so a higher frame rate would only smear the ball.
    lcd.clear(); // Clear framebuffer, ()
    lcd.draw_rect(0, 0, 128, 64, true, false); // Draw rectangle, (x, y, w, h, on, fill)
    let (mut bx, mut by, mut dx, mut dy) = (20, 12, 3, 2);
    for _ in 0..100 {
        lcd.draw_rect(bx, by, 6, 6, false, true); // Draw rectangle, (x, y, w, h, on, fill)
        if !(1..=121).contains(&(bx + dx)) {
            dx = -dx;
        }
        if !(1..=57).contains(&(by + dy)) {
            dy = -dy;
        }
        bx += dx;
        by += dy;
        lcd.draw_rect(bx, by, 6, 6, true, true); // Draw rectangle, (x, y, w, h, on, fill)
        lcd.show().unwrap(); // Send framebuffer to the display, () → Result
        sleep(Duration::from_millis(100));
    }

    // --- Sweep the contrast 16 steps below and above the start value and back ---
    let start: i32 = 22;
    for i in 0..=64 {
        let offset = if i <= 16 { -i } else if i <= 48 { i - 32 } else { 64 - i };
        lcd.set_contrast((start + offset).clamp(0, 63) as u8).unwrap(); // Set electronic volume, (value 0..63) → Result
        sleep(Duration::from_millis(80));
    }

    // --- Invert twice, rotate by 180° and back ---
    for _ in 0..2 {
        lcd.set_invert(true).unwrap(); // Invert display, (on) → Result
        sleep(Duration::from_millis(400));
        lcd.set_invert(false).unwrap(); // Invert display, (on) → Result
        sleep(Duration::from_millis(400));
    }
    lcd.set_flip(true, true).unwrap(); // Mirror display, (horizontal, vertical) → Result
    sleep(Duration::from_millis(1500));
    lcd.set_flip(false, false).unwrap(); // Mirror display, (horizontal, vertical) → Result
    sleep(Duration::from_millis(1500));

    // --- Hardware scroll, then power save ---
    // The start line moves the picture inside the controller, no data is sent again.
    for line in (0..64).chain((0..64).rev()) {
        lcd.set_start_line(line).unwrap(); // Scroll the image up, (line 0..63) → Result
        sleep(Duration::from_millis(30));
    }
    lcd.sleep().unwrap(); // Enter power save, () → Result
}
