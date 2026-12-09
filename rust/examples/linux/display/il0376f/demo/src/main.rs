//! IL0376F demo example: 200 x 300 B/W/R e-paper panel on a Raspberry Pi (Linux host).
//!
//! Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17, BUSY=GPIO24.
//! Each refresh blocks for tens of seconds.
use embedded_hal_bus::spi::ExclusiveDevice;
use gpio_cdev::{Chip, LineRequestFlags};
use linux_embedded_hal::{CdevPin, Delay, SpidevBus};
use periph::chips::display::il0376f::{Il0376fFull, BLACK, WHITE};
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
    let dc = CdevPin::new(chip.get_line(25).unwrap().request(LineRequestFlags::OUTPUT, 0, "il0376f").unwrap()).unwrap(); // Create D/C# pin, (line=25) → CdevPin
    let res = CdevPin::new(chip.get_line(17).unwrap().request(LineRequestFlags::OUTPUT, 1, "il0376f").unwrap()).unwrap(); // Create RES# pin, (line=17) → CdevPin
    let busy = CdevPin::new(chip.get_line(24).unwrap().request(LineRequestFlags::INPUT, 0, "il0376f").unwrap()).unwrap(); // Create BUSY_N pin, (line=24) → CdevPin
    let mut spi = Spidev::open("/dev/spidev0.0").expect("open spidev");
    spi.configure(&SpidevOptions::new().max_speed_hz(4_000_000).mode(SpiModeFlags::SPI_MODE_0).build()).unwrap();
    let device = ExclusiveDevice::new_no_delay(SpidevBus(spi), NullCs).unwrap();
    let connection = DisplayConnection::new(device, dc, Some(res), Some(busy), Delay, WireMode::Simplex).unwrap(); // Create display connection, (spi, dc, res, busy, delay, wire_mode)

    // Placeholder waveform (120 bytes = eight 15-byte LUTs, commands 0x20..0x27): all zero
    // does not drive the panel. Replace it with the LUTs of your module vendor.
    let waveform = [0u8; 120];
    let mut bw = [0u8; 15000];
    let mut epd = Il0376fFull::new(connection, &waveform, &mut bw, None, 200, 300, Some(30_000)).unwrap(); // Create IL0376F driver, (connection, waveform, bw, red=None, width, height, busy_timeout_ms) → Il0376fFull

    // --- Compose the status card in the framebuffer ---
    // White page, a one-pixel black border inset by 4 px (a frame on the very edge is
    // hidden by the panel bezel) and a filled black header bar across the top 40 rows.
    epd.clear(WHITE);                                                                // Fill framebuffer, (color)
    epd.draw_rect(4, 4, 192, 292, BLACK, false);                                     // Draw rectangle, (x, y, w, h, color, fill)
    epd.draw_rect(5, 5, 190, 40, BLACK, true);                                      // Draw rectangle, (x, y, w, h, color, fill)

    // --- Bar chart of eight readings ---
    // Axes first, then one filled bar per value; the tallest bar is an outline to flag the peak.
    epd.draw_line(20, 270, 190, 270, BLACK);                                         // Draw line, (x0, y0, x1, y1, color)
    epd.draw_line(20, 70, 20, 270, BLACK);                                           // Draw line, (x0, y0, x1, y1, color)
    let values = [30, 55, 80, 45, 120, 90, 60, 100];
    let peak = *values.iter().max().unwrap();
    for (i, v) in values.iter().enumerate() {
        epd.draw_rect(28 + i as i32 * 20, 270 - v, 14, *v, BLACK, *v != peak);             // Draw rectangle, (x, y, w, h, color, fill)
    }

    // --- Refresh and time it ---
    // show() blocks for the whole DTM1/DTM2/PON/DRF/POF sequence.
    let start = std::time::Instant::now();
    epd.show().unwrap();                                                             // Refresh panel, () → Result
    println!("refresh took {:?}", start.elapsed());

    // --- Save the image and power down ---
    // The panel keeps the picture without power; powering off stops the controller drawing current.
    epd.sleep().unwrap();                                                            // Power off the controller, () → Result
}
