//! GC9A01 demo — analogue gauge on a round 240 x 240 panel (Linux host).
//!
//! Three colour bands, tick marks every 6 degrees and a needle that sweeps over 270
//! degrees, erasing only its old line. The L mark belongs left of the top centre (on the
//! right means a wrong mirror_x). The face is redrawn in all four rotations.
//!
//! Wiring: SDA=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RES=GPIO17, BL=GPIO24.
use embedded_hal_bus::spi::ExclusiveDevice;
use gpio_cdev::{Chip, LineRequestFlags};
use linux_embedded_hal::{CdevPin, Delay, SpidevBus};
use periph::chips::display::gc9a01::{
    Gc9a01Full, MipiTftFullOps, BLACK, CYAN, GREEN, RED, WHITE, YELLOW,
};
use periph::connection::display::{DisplayConnection, NoPin, WireMode};
use spidev::{SpiModeFlags, Spidev, SpidevOptions};
use periph::connection::display::DisplayBus;
use std::thread::sleep;
use std::time::{Duration, Instant};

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

/// sin(0), sin(3), ... sin(90 degrees), scaled by 1000.
const SIN: [i32; 31] = [
    0, 52, 105, 156, 208, 259, 309, 358, 407, 454, 500, 545, 588, 629, 669, 707, 743, 777, 809, 839, 866, 891, 914,
    934, 951, 966, 978, 988, 995, 999, 1000,
];

/// 1000 * sin(deg) for multiples of 3 degrees.
fn sin1000(deg: i32) -> i32 {
    let mut d = deg % 360;
    let mut sign = 1;
    if d >= 180 {
        d -= 180;
        sign = -1;
    }
    if d > 90 {
        d = 180 - d;
    }
    sign * SIN[(d / 3) as usize]
}

/// Screen position `radius` pixels from the centre, clockwise from 12 o'clock.
fn point(deg: i32, radius: i32) -> (i32, i32) {
    (120 + radius * sin1000(deg) / 1000, 120 - radius * sin1000(deg + 90) / 1000)
}

/// Filled circle around the centre, one rectangle per row.
fn disc<B: DisplayBus>(tft: &mut Gc9a01Full<B>, radius: i32, color: u16)
where
    B::Error: core::fmt::Debug,
{
    let mut x = radius;
    for dy in 0..=radius {
        while x * x + dy * dy > radius * radius {
            x -= 1;
        }
        tft.fill_rect(120 - x, 120 - dy, 2 * x + 1, 1, color).unwrap(); // Fill rectangle, (x, y, w, h, color) → Result
        tft.fill_rect(120 - x, 120 + dy, 2 * x + 1, 1, color).unwrap(); // Fill rectangle, (x, y, w, h, color) → Result
    }
}

/// Colour bands, ticks and the L mark.
fn face<B: DisplayBus>(tft: &mut Gc9a01Full<B>)
where
    B::Error: core::fmt::Debug,
{
    disc(tft, 119, RED);
    disc(tft, 112, YELLOW);
    disc(tft, 105, GREEN);
    disc(tft, 98, BLACK);
    for deg in (0..360).step_by(6) {
        let (x0, y0) = point(deg, if deg % 30 == 0 { 82 } else { 90 });
        let (x1, y1) = point(deg, 96);
        tft.draw_line(x0, y0, x1, y1, WHITE).unwrap(); // Line, (x0, y0, x1, y1, color) → Result
    }
    tft.fill_rect(92, 44, 4, 20, CYAN).unwrap(); // Fill rectangle, (x, y, w, h, color) → Result
    tft.fill_rect(92, 60, 12, 4, CYAN).unwrap(); // Fill rectangle, (x, y, w, h, color) → Result
}

fn main() {
    let mut chip = Chip::new("/dev/gpiochip0").expect("open gpio chip");
    let dc = CdevPin::new(chip.get_line(25).unwrap().request(LineRequestFlags::OUTPUT, 0, "gc9a01").unwrap()).unwrap(); // Create D/C# pin, (line=25) → CdevPin
    let res = CdevPin::new(chip.get_line(17).unwrap().request(LineRequestFlags::OUTPUT, 1, "gc9a01").unwrap()).unwrap(); // Create RES# pin, (line=17) → CdevPin
    let bl = CdevPin::new(chip.get_line(24).unwrap().request(LineRequestFlags::OUTPUT, 0, "gc9a01").unwrap()).unwrap(); // Create backlight pin, (line=24) → CdevPin
    let mut spi = Spidev::open("/dev/spidev0.0").expect("open spidev");
    spi.configure(&SpidevOptions::new().max_speed_hz(10_000_000).mode(SpiModeFlags::SPI_MODE_0).build()).unwrap();
    let device = ExclusiveDevice::new_no_delay(SpidevBus(spi), NullCs).unwrap();
    let connection = DisplayConnection::new(device, dc, Some(res), None::<NoPin>, Delay, WireMode::Simplex) // Create display connection, (spi, dc, res, busy=None, delay, wire_mode)
        .unwrap()
        .with_backlight(bl) // Attach backlight, (pin) → DisplayConnection
        .unwrap();

    let mut tft = Gc9a01Full::new(connection, 0, true, true, true).unwrap(); // Create GC9A01 driver, (bus, rotation, mirror_x, invert, bgr) → Gc9a01Full
    let start = Instant::now();
    tft.fill(BLACK).unwrap(); // Fill screen, (color) → Result
    println!("full-screen fill: {} ms", start.elapsed().as_millis());

    for rotation in 0..4 {
        tft.set_rotation(rotation).unwrap(); // Orientation, (rotation 0..3) → Result
        face(&mut tft);
        let mut old = (120, 120);
        // 0 % is at -135 degrees from 12 o'clock, 100 % at +135 degrees
        for i in 0..=180 {
            let step = if i <= 90 { i } else { 180 - i };
            let (x, y) = point(225 + 3 * step, 54);
            tft.draw_line(120, 120, old.0, old.1, BLACK).unwrap(); // Line, (x0, y0, x1, y1, color) → Result
            tft.draw_line(120, 120, x, y, WHITE).unwrap(); // Line, (x0, y0, x1, y1, color) → Result
            old = (x, y);
            disc(&mut tft, 6, RED);
            sleep(Duration::from_millis(10));
        }
        sleep(Duration::from_secs(1));
    }

    tft.sleep().unwrap(); // Sleep, () → Result
}
