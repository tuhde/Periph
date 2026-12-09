//! UC8179 demo example: 800 x 600 B/W/R e-paper panel on a Raspberry Pi (Linux host).
//!
//! Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17, BUSY=GPIO24.
//! Each refresh blocks for tens of seconds.
use embedded_hal_bus::spi::ExclusiveDevice;
use gpio_cdev::{Chip, LineRequestFlags};
use linux_embedded_hal::{CdevPin, Delay, SpidevBus};
use periph::chips::display::uc8179::{Uc8179Full, BLACK, WHITE, RED};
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
    let dc = CdevPin::new(chip.get_line(25).unwrap().request(LineRequestFlags::OUTPUT, 0, "uc8179").unwrap()).unwrap(); // Create D/C# pin, (line=25) → CdevPin
    let res = CdevPin::new(chip.get_line(17).unwrap().request(LineRequestFlags::OUTPUT, 1, "uc8179").unwrap()).unwrap(); // Create RES# pin, (line=17) → CdevPin
    let busy = CdevPin::new(chip.get_line(24).unwrap().request(LineRequestFlags::INPUT, 0, "uc8179").unwrap()).unwrap(); // Create BUSY_N pin, (line=24) → CdevPin
    let mut spi = Spidev::open("/dev/spidev0.0").expect("open spidev");
    spi.configure(&SpidevOptions::new().max_speed_hz(4_000_000).mode(SpiModeFlags::SPI_MODE_0).build()).unwrap();
    let device = ExclusiveDevice::new_no_delay(SpidevBus(spi), NullCs).unwrap();
    let connection = DisplayConnection::new(device, dc, Some(res), Some(busy), Delay, WireMode::Simplex).unwrap(); // Create display connection, (spi, dc, res, busy, delay, wire_mode)

    let mut bw = [0u8; 60000];
    let mut red = [0u8; 60000];
    let mut epd = Uc8179Full::new(connection, &mut bw, Some(&mut red), 800, 600, Some(60_000)).unwrap(); // Create UC8179 driver, (connection, bw, red, width, height, busy_timeout_ms) → Uc8179Full

    // --- Compose the status card in the framebuffer ---
    // White page, a one-pixel black border inset by 4 px (a frame on the very edge is
    // hidden by the panel bezel) and a red header bar across the top 80 rows.
    epd.clear(WHITE);                                                                // Fill framebuffer, (color)
    epd.draw_rect(4, 4, 792, 592, BLACK, false);                                     // Draw rectangle, (x, y, w, h, color, fill)
    epd.draw_rect(5, 5, 790, 80, RED, true);                                         // Draw rectangle, (x, y, w, h, color, fill)

    // --- Bar chart of eight readings ---
    // Axes first, then one filled bar per value; the tallest bar is red to flag the peak.
    epd.draw_line(60, 540, 740, 540, BLACK);                                         // Draw line, (x0, y0, x1, y1, color)
    epd.draw_line(60, 140, 60, 540, BLACK);                                           // Draw line, (x0, y0, x1, y1, color)
    let values = [60, 110, 160, 90, 240, 180, 120, 200];
    let peak = *values.iter().max().unwrap();
    for (i, v) in values.iter().enumerate() {
        let color = if *v == peak { RED } else { BLACK };
        epd.draw_rect(45 + i as i32 * 40, 540 - v, 28, *v, color, true);             // Draw rectangle, (x, y, w, h, color, fill)
    }

    // --- Refresh and time it ---
    // show() blocks for the whole DTM1/DTM2/PON/DRF/POF sequence.
    let start = std::time::Instant::now();
    epd.show().unwrap();                                                             // Refresh panel, () → Result
    println!("refresh took {:?}", start.elapsed());

    // --- Save the image and power down ---
    // The panel keeps the picture without power; deep sleep stops the controller drawing current.
    epd.sleep().unwrap();                                                            // Enter deep sleep, () → Result
}
