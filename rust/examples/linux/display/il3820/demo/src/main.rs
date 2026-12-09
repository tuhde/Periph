//! IL3820 demo example: IL3820 e-paper panel (128 x 296, believed) on a Raspberry Pi (Linux host).
//!
//! Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17, BUSY=GPIO24.
//! CS# is framed by the kernel spidev driver, so it is released between a command and its data.
//! Each refresh blocks for several seconds.
use embedded_hal_bus::spi::ExclusiveDevice;
use gpio_cdev::{Chip, LineRequestFlags};
use linux_embedded_hal::{CdevPin, Delay, SpidevBus};
use periph::chips::display::il3820::{Il3820Full, BLACK, WHITE};
use periph::connection::display::{DisplayConnection, WireMode};
use spidev::{SpiModeFlags, Spidev, SpidevOptions};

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
    let dc = CdevPin::new(chip.get_line(25).unwrap().request(LineRequestFlags::OUTPUT, 0, "il3820").unwrap()).unwrap(); // Create D/C# pin, (line=25) → CdevPin
    let res = CdevPin::new(chip.get_line(17).unwrap().request(LineRequestFlags::OUTPUT, 1, "il3820").unwrap()).unwrap(); // Create RES# pin, (line=17) → CdevPin
    let busy = CdevPin::new(chip.get_line(24).unwrap().request(LineRequestFlags::INPUT, 0, "il3820").unwrap()).unwrap(); // Create BUSY pin, (line=24) → CdevPin
    let mut spi = Spidev::open("/dev/spidev0.0").expect("open spidev");
    spi.configure(&SpidevOptions::new().max_speed_hz(4_000_000).mode(SpiModeFlags::SPI_MODE_0).build()).unwrap();
    let device = ExclusiveDevice::new_no_delay(SpidevBus(spi), NullCs).unwrap();
    let connection = DisplayConnection::new(device, dc, Some(res), Some(busy), Delay, WireMode::Simplex)
        .unwrap()
        .with_reset_timing(10_000, 10); // Create display connection, (spi, dc, res, busy, delay, wire_mode), reset (pulse_us, settle_ms)

    let mut fb = [0u8; 4736];
    let mut epd = Il3820Full::new(connection, &mut fb, 128, 296, Some(30_000)).unwrap(); // Create IL3820 driver, (connection, fb, width, height, busy_timeout_ms ms) → Il3820Full

    // --- Compose the status card in the framebuffer ---
    // White page with a one-pixel black border and a black header bar across the top 30 rows.
    epd.clear(WHITE);                                                                // Fill framebuffer, (color)
    epd.draw_rect(0, 0, 128, 296, BLACK, false);                                     // Draw rectangle, (x, y, w, h, color, fill)
    epd.draw_rect(0, 0, 128, 30, BLACK, true);                                       // Draw rectangle, (x, y, w, h, color, fill)

    // --- Bar chart of six values ---
    // Axes first, then one filled bar per value.
    epd.draw_line(12, 240, 124, 240, BLACK);                                         // Draw line, (x0, y0, x1, y1, color)
    epd.draw_line(12, 50, 12, 240, BLACK);                                           // Draw line, (x0, y0, x1, y1, color)
    for (i, v) in [60, 110, 80, 170, 140, 95].iter().enumerate() {
        epd.draw_rect(18 + i as i32 * 18, 240 - v, 10, *v, BLACK, true);             // Draw rectangle, (x, y, w, h, color, fill)
    }

    // --- First full update ---
    // show() writes the RAM and blocks until BUSY goes low again.
    let mut start = std::time::Instant::now();
    epd.show().unwrap();                                                             // Refresh panel, () → Result
    println!("show took {:?}", start.elapsed());

    // --- Change one bar and rewrite only its columns ---
    // show_region() sends only that window to RAM; the waveform is still a full one,
    // so the whole panel flashes.
    epd.draw_rect(54, 50, 10, 190, WHITE, true);                                     // Draw rectangle, (x, y, w, h, color, fill)
    epd.draw_rect(54, 200, 10, 40, BLACK, true);                                     // Draw rectangle, (x, y, w, h, color, fill)
    start = std::time::Instant::now();
    epd.show_region(54, 50, 10, 190).unwrap();                                       // Write a RAM window and refresh, (x, y, w, h) → Result
    println!("show_region took {:?}", start.elapsed());
    start = std::time::Instant::now();
    epd.wait_busy(Some(30_000)).unwrap();                                            // Wait for BUSY low, (timeout_ms ms) → Result
    println!("BUSY wait took {:?}", start.elapsed());

    // --- Keep the image, power down ---
    // The picture stays without power; deep sleep stops the controller drawing current.
    epd.sleep().unwrap();                                                            // Enter deep sleep (RAM lost), () → Result
}
