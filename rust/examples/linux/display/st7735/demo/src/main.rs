//! ST7735 demo — test card and motion on a 1.8" 128 x 160 panel (Linux host).
//!
//! Colour bars, ramps and a one-pixel frame with both diagonals show whether colours and
//! the panel preset is right; then partial redraw, hardware scrolling and all four rotations.
//!
//! Wiring: SDA=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RES=GPIO17, BL=GPIO24.
use embedded_hal_bus::spi::ExclusiveDevice;
use gpio_cdev::{Chip, LineRequestFlags};
use linux_embedded_hal::{CdevPin, Delay, SpidevBus};
use periph::chips::display::st7735::{
    color565, MipiTftFullOps, Panel, St7735Full, BLACK, BLUE, CYAN, GREEN, MAGENTA, RED, WHITE, YELLOW,
};
use periph::connection::display::{DisplayConnection, NoPin, WireMode};
use spidev::{SpiModeFlags, Spidev, SpidevOptions};
use periph::connection::display::DisplayBus;
use std::thread::sleep;
use std::time::{Duration, Instant};

const PANEL: Panel = Panel::Green128x160; // other presets work unchanged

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

/// White one-pixel frame and both diagonals; a shifted picture means the wrong preset.
fn frame<B: DisplayBus>(tft: &mut St7735Full<B>)
where
    B::Error: core::fmt::Debug,
{
    let (w, h) = (tft.width() as i32, tft.height() as i32);
    tft.draw_rect(0, 0, w, h, WHITE, false).unwrap(); // Rectangle outline, (x, y, w, h, color, fill) → Result
    tft.draw_line(0, 0, w - 1, h - 1, WHITE).unwrap(); // Line, (x0, y0, x1, y1, color) → Result
    tft.draw_line(0, h - 1, w - 1, 0, WHITE).unwrap(); // Line, (x0, y0, x1, y1, color) → Result
}

fn main() {
    let mut chip = Chip::new("/dev/gpiochip0").expect("open gpio chip");
    let dc = CdevPin::new(chip.get_line(25).unwrap().request(LineRequestFlags::OUTPUT, 0, "st7735").unwrap()).unwrap(); // Create D/C# pin, (line=25) → CdevPin
    let res = CdevPin::new(chip.get_line(17).unwrap().request(LineRequestFlags::OUTPUT, 1, "st7735").unwrap()).unwrap(); // Create RES# pin, (line=17) → CdevPin
    let bl = CdevPin::new(chip.get_line(24).unwrap().request(LineRequestFlags::OUTPUT, 0, "st7735").unwrap()).unwrap(); // Create backlight pin, (line=24) → CdevPin
    let mut spi = Spidev::open("/dev/spidev0.0").expect("open spidev");
    spi.configure(&SpidevOptions::new().max_speed_hz(15_000_000).mode(SpiModeFlags::SPI_MODE_0).build()).unwrap();
    let device = ExclusiveDevice::new_no_delay(SpidevBus(spi), NullCs).unwrap();
    let connection = DisplayConnection::new(device, dc, Some(res), None::<NoPin>, Delay, WireMode::Simplex) // Create display connection, (spi, dc, res, busy=None, delay, wire_mode)
        .unwrap()
        .with_backlight(bl) // Attach backlight, (pin) → DisplayConnection
        .unwrap();

    let mut tft = St7735Full::new(connection, PANEL, 0, None, None, None, None, None).unwrap(); // Create ST7735 driver, (bus, panel, rotation, size, x_offset, y_offset, invert, bgr) → St7735Full
    let (width, height) = (tft.width() as i32, tft.height() as i32);

    let start = Instant::now();
    tft.fill(BLACK).unwrap(); // Fill screen, (color) → Result
    println!("full-screen fill: {} ms", start.elapsed().as_millis());

    // Eight vertical colour bars in the top half
    let bar = width / 8;
    for (i, color) in [WHITE, YELLOW, CYAN, GREEN, MAGENTA, RED, BLUE, BLACK].into_iter().enumerate() {
        tft.fill_rect(i as i32 * bar, 0, bar, height / 2, color).unwrap(); // Fill rectangle, (x, y, w, h, color) → Result
    }

    // Red, green, blue and gray ramps in the bottom half, streamed from a one-row buffer
    let ramp_height = height / 8;
    let mut row = vec![0u16; width as usize];
    for (band, mask) in [[1u8, 0, 0], [0, 1, 0], [0, 0, 1], [1, 1, 1]].into_iter().enumerate() {
        for (x, p) in row.iter_mut().enumerate() {
            let level = (x as u32 * 255 / (width as u32 - 1)) as u8;
            *p = color565(level * mask[0], level * mask[1], level * mask[2]);
        }
        tft.begin_pixels(0, height / 2 + band as i32 * ramp_height, width, ramp_height).unwrap(); // Open memory write, (x, y, w, h) → Result
        for _ in 0..ramp_height {
            tft.write_pixels_u16(&row).unwrap(); // Append pixels, (pixels) → Result
        }
        tft.end_pixels().unwrap(); // Close memory write, () → Result
    }
    frame(&mut tft);
    sleep(Duration::from_secs(2));

    // Bouncing 24 x 24 square: only its old position is erased
    let size = 24;
    let (mut x, mut y, mut dx, mut dy) = (1, 1, 3, 2);
    for _ in 0..200 {
        let (old_x, old_y) = (x, y);
        if x + dx < 0 || x + dx > width - size {
            dx = -dx;
        }
        if y + dy < 0 || y + dy > height - size {
            dy = -dy;
        }
        x += dx;
        y += dy;
        tft.fill_rect(old_x, old_y, size, size, BLACK).unwrap(); // Fill rectangle, (x, y, w, h, color) → Result
        tft.fill_rect(x, y, size, size, YELLOW).unwrap(); // Fill rectangle, (x, y, w, h, color) → Result
        sleep(Duration::from_millis(10));
    }

    // Scroll the whole picture once around in hardware
    tft.set_scroll_area(0, 0).unwrap(); // Scroll areas, (top, bottom) → Result
    for offset in 0..=height {
        tft.scroll(offset).unwrap(); // Scroll, (offset) → Result
        sleep(Duration::from_millis(8));
    }
    tft.scroll_off().unwrap(); // Leave scroll mode, () → Result

    // All four orientations, each with the frame and a corner mark at the logical origin
    for rotation in 0..4 {
        tft.set_rotation(rotation).unwrap(); // Orientation, (rotation 0..3) → Result
        tft.fill(BLACK).unwrap(); // Fill screen, (color) → Result
        frame(&mut tft);
        tft.fill_rect(4, 4, 24, 12, RED).unwrap(); // Fill rectangle, (x, y, w, h, color) → Result
        sleep(Duration::from_millis(1500));
    }

    tft.sleep().unwrap(); // Sleep, () → Result
}
