//! UC8179 complete example: 800 x 600 B/W/R e-paper panel on a Raspberry Pi (Linux host).
//!
//! Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17, BUSY=GPIO24.
//! The read_* calls need DOUT: join DIN and DOUT through a ~1 kOhm resistor to MISO (GPIO9).
//! Each refresh blocks for tens of seconds.
use embedded_hal_bus::spi::ExclusiveDevice;
use gpio_cdev::{Chip, LineRequestFlags};
use linux_embedded_hal::{CdevPin, Delay, SpidevBus};
use periph::chips::display::uc8179::{Uc8179Full, BLACK, WHITE, RED, MODE_KWR};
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
    spi.configure(&SpidevOptions::new().max_speed_hz(1_000_000).mode(SpiModeFlags::SPI_MODE_0).build()).unwrap();
    let device = ExclusiveDevice::new_no_delay(SpidevBus(spi), NullCs).unwrap();
    let connection = DisplayConnection::new(device, dc, Some(res), Some(busy), Delay, WireMode::HalfDuplexPin).unwrap(); // Create display connection, (spi, dc, res, busy, delay, wire_mode)

    let mut bw = [0u8; 60000];
    let mut red = [0u8; 60000];
    let mut epd = Uc8179Full::new(connection, &mut bw, Some(&mut red), 800, 600, Some(60_000)).unwrap(); // Create UC8179 driver, (connection, bw, red, width, height, busy_timeout_ms) → Uc8179Full
    epd.clear(WHITE);                                                                // Fill framebuffer, (color)
                                                                                         // both planes set to white
    epd.set_pixel(5, 5, BLACK);                                                      // Set one pixel, (x, y, color)
                                                                                         // clears the B/W bit for that pixel
    epd.draw_rect(20, 20, 100, 60, RED, true);                                       // Draw rectangle, (x, y, w, h, color, fill)
                                                                                         // filled red block
    epd.draw_line(0, 0, 799, 599, BLACK);                                            // Draw line, (x0, y0, x1, y1, color)
                                                                                         // Bresenham diagonal
    epd.blit(150, 20, &[0xFF, 0x81, 0x81, 0xFF], 8, 4, BLACK);                       // Copy 1-bpp bitmap, (x, y, data, w, h, color)
                                                                                         // 8 x 4 box, MSB first
    let colour = epd.get_pixel(30, 30);                                              // Read framebuffer pixel, (x, y) → u8 colour
                                                                                         // RED here
    epd.set_mode(MODE_KWR).unwrap();                                                 // Select pixel mode, (mode)
                                                                                         // PSR.KW/R cleared: black/white/red
    epd.set_flip(false, false).unwrap();                                             // Mirror output, (horizontal, vertical)
                                                                                         // PSR.SHL / UD at power-on values
    epd.set_power(10.0, 10.0, 10.0, 20.0).unwrap();                                  // Set source/gate power, (vdh V, vdl V, vdhr V, vgh V)
                                                                                         // PWR: +-10 V sources, +-20 V gates
    epd.set_frame_rate(50).unwrap();                                                 // Set frame rate, (hz 5–200)
                                                                                         // nearest FRS entry (50 Hz)
    epd.set_soft_start(0x17, 0x17, 0x17, 0x17).unwrap();                                   // Set booster soft start, (a, b, c1, c2)
                                                                                         // vendor BTST phases
    epd.set_interval(7, 3, 1).unwrap();                                              // Set VCOM/data interval, (cdi 0–15, border, polarity)
                                                                                         // keeps DDX = 01 so the framebuffer mapping holds
    epd.set_temperature_sensor(false, 0).unwrap();                                   // Select temperature sensor, (external, offset -8..7 °C)
                                                                                         // internal sensor, no offset
    let status = epd.read_status().unwrap();                                         // Read FLG, () → u8 bitfield
                                                                                         // needs DOUT wired (half-duplex)
    let temperature = epd.read_temperature().unwrap();                               // Read sensor, () → i8 °C
                                                                                         // signed internal temperature
    let revision = epd.read_revision().unwrap();                                // Read REV, () → (u32, u32, u8)
                                                                                         // (prod_rev, lut_rev, chip_rev) as integers
    epd.show().unwrap();                                                             // Refresh panel, () → Result
                                                                                         // DTM1, DTM2, PON, DRF, POF; takes tens of seconds
    epd.draw_rect(40, 100, 80, 40, BLACK, true);                                     // Draw rectangle, (x, y, w, h, color, fill)
    epd.show_region(40, 100, 80, 40).unwrap();                                       // Refresh a window, (x, y, w, h)
                                                                                         // sends only the window's rows (RAM saving)
    let ready = epd.wait_busy(Some(1000)).unwrap();                                  // Wait for BUSY_N high, (timeout_ms) → bool
                                                                                         // true when the controller is idle
    epd.send_command(0x50, &[0x31, 0x07]).unwrap();                                        // Send raw command, (command, data)
                                                                                         // rewrites CDI with its default
    epd.sleep().unwrap();                                                            // Enter deep sleep, () → Result
    epd.wake().unwrap();                                                             // Reset and re-initialise, () → Result
                                                                                         // framebuffer is kept
    println!("colour={} status={} temperature={} revision={:?} ready={}", colour, status, temperature, revision, ready);
    println!("===DONE: 0 passed, 0 failed===");
}
