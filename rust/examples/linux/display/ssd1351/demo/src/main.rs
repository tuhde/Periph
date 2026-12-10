//! SSD1351 demo example: a colour test card on a Waveshare 1.5inch RGB OLED (Linux host).
//!
//! Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17 (no BUSY line).
use embedded_hal_bus::spi::ExclusiveDevice;
use gpio_cdev::{Chip, LineRequestFlags};
use linux_embedded_hal::{CdevPin, Delay, SpidevBus};
use periph::chips::display::ssd1351::{Ssd1351Full, DisplayMode, rgb, BUFFER_SIZE, BLACK, BLUE, CYAN, GREEN, MAGENTA, RED, WHITE, YELLOW};
use periph::connection::display::{DisplayConnection, NoPin, WireMode};
use spidev::{SpiModeFlags, Spidev, SpidevOptions};
use std::{thread::sleep, time::{Duration, Instant}};

// Dummy CS: spidev manages CS# in the kernel.
struct NullCs;
impl embedded_hal::digital::ErrorType for NullCs {
    type Error = core::convert::Infallible;
}
impl embedded_hal::digital::OutputPin for NullCs {
    fn set_low(&mut self) -> Result<(), Self::Error> { Ok(()) }
    fn set_high(&mut self) -> Result<(), Self::Error> { Ok(()) }
}

fn main() {
    let mut chip = Chip::new("/dev/gpiochip0").expect("open gpio chip");
    let dc = CdevPin::new(chip.get_line(25).unwrap().request(LineRequestFlags::OUTPUT, 0, "ssd1351").unwrap()).unwrap(); // Create D/C# pin, (line=25) → CdevPin
    let res = CdevPin::new(chip.get_line(17).unwrap().request(LineRequestFlags::OUTPUT, 1, "ssd1351").unwrap()).unwrap(); // Create RES# pin, (line=17) → CdevPin
    let mut spi = Spidev::open("/dev/spidev0.0").expect("open spidev");
    spi.configure(&SpidevOptions::new().max_speed_hz(8_000_000).mode(SpiModeFlags::SPI_MODE_0).build()).unwrap();
    let device = ExclusiveDevice::new_no_delay(SpidevBus(spi), NullCs).unwrap();
    let connection = DisplayConnection::new(device, dc, Some(res), None::<NoPin>, Delay, WireMode::Simplex).unwrap(); // Create display connection, (spi, dc, res, busy=None, delay, wire_mode)

    let mut fb = [0u8; BUFFER_SIZE];
    let mut oled = Ssd1351Full::new(connection, &mut fb, 128, 128, 0x44).unwrap(); // Create SSD1351 driver, (connection, buffer, width, height, remap) → Ssd1351Full

    // --- Draw the test card into the framebuffer ---
    // Eight 16-pixel colour bars in the top half, a 128-step gray ramp and a 64-step red/green/blue
    // ramp in the bottom half show that all channels and the 5-6-5 depth work; the one-pixel frame
    // shows that the whole 128 x 128 area is addressed.
    let bars = [WHITE, YELLOW, CYAN, GREEN, MAGENTA, RED, BLUE, BLACK];
    oled.clear(BLACK);                                                                  // Fill framebuffer, (color)
    for x in 0..128i32 {
        oled.draw_rect(x, 1, 1, 62, bars[(x / 16) as usize], true);                     // Draw rectangle, (x, y, w, h, color, fill)
        let g = (x * 255 / 127) as u8;
        oled.draw_rect(x, 66, 1, 20, rgb(g, g, g), true);                               // Draw rectangle, (x, y, w, h, color, fill)
    }
    for x in 0..64i32 {
        let v = (x * 255 / 63) as u8;
        oled.draw_rect(2 * x, 88, 2, 12, rgb(v, 0, 0), true);                           // Draw rectangle, (x, y, w, h, color, fill)
        oled.draw_rect(2 * x, 100, 2, 12, rgb(0, v, 0), true);                          // Draw rectangle, (x, y, w, h, color, fill)
        oled.draw_rect(2 * x, 112, 2, 14, rgb(0, 0, v), true);                          // Draw rectangle, (x, y, w, h, color, fill)
    }
    oled.draw_rect(0, 0, 128, 128, WHITE, false);                                       // Draw rectangle, (x, y, w, h, color, fill)
    oled.draw_line(0, 0, 127, 127, WHITE);                                              // Software line, (x0, y0, x1, y1, color)

    // --- Send it once and time the transfer ---
    let t0 = Instant::now();
    oled.show().unwrap();                                                               // Send framebuffer, () → Result
    println!("show() took {} ms", t0.elapsed().as_millis());
    sleep(Duration::from_secs(2));

    // --- Fade the master contrast down and back up ---
    for n in (1..=16u8).rev().chain(1..=16u8) {
        oled.set_master_contrast(n).unwrap();                                           // Master contrast, (n 1..=16) n/16
        sleep(Duration::from_millis(80));
    }

    // --- Flash the inverse mode twice ---
    for _ in 0..2 {
        oled.set_display_mode(DisplayMode::Inverse).unwrap();                           // Display mode, (mode)
        sleep(Duration::from_millis(400));
        oled.set_display_mode(DisplayMode::Normal).unwrap();                            // Display mode, (mode)
        sleep(Duration::from_millis(400));
    }

    // --- Scroll the test card ---
    // The chip scrolls its own RAM; stopping it rewrites the RAM from the framebuffer.
    oled.scroll_horizontal(true, 1, 0, 128, 1).unwrap();                                // Scroll setup, (right, columns, start_row, rows, interval 1..=3)
    oled.scroll_start().unwrap();                                                       // Start scrolling, ()
    sleep(Duration::from_secs(5));
    oled.scroll_stop().unwrap();                                                        // Stop scrolling and redraw RAM, ()
    sleep(Duration::from_secs(1));

    // --- Power down ---
    oled.sleep(false).unwrap();                                                         // Sleep, (deep)
}
