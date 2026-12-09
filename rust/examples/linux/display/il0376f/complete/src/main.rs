//! IL0376F complete example: 200 x 300 B/W/R e-paper panel on a Raspberry Pi (Linux host).
//!
//! Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17, BUSY=GPIO24.
//! The read_* calls need DOUT: join DIN and DOUT through a ~1 kOhm resistor to MISO (GPIO9).
//! Each refresh blocks for tens of seconds.
use embedded_hal_bus::spi::ExclusiveDevice;
use gpio_cdev::{Chip, LineRequestFlags};
use linux_embedded_hal::{CdevPin, Delay, SpidevBus};
use periph::chips::display::il0376f::{Il0376fFull, BLACK, GRAY1, MODE_KWR, RED, WHITE};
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
    spi.configure(&SpidevOptions::new().max_speed_hz(1_000_000).mode(SpiModeFlags::SPI_MODE_0).build()).unwrap();
    let device = ExclusiveDevice::new_no_delay(SpidevBus(spi), NullCs).unwrap();
    let connection = DisplayConnection::new(device, dc, Some(res), Some(busy), Delay, WireMode::HalfDuplexPin).unwrap(); // Create display connection, (spi, dc, res, busy, delay, wire_mode)

    // Placeholder waveform (120 bytes = eight 15-byte LUTs, commands 0x20..0x27): all zero
    // does not drive the panel. Replace it with the LUTs of your module vendor.
    let waveform = [0u8; 120];
    let mut bw = [0u8; 15000];
    let mut red = [0u8; 7500];
    let mut epd = Il0376fFull::new(connection, &waveform, &mut bw, Some(&mut red), 200, 300, Some(30_000)).unwrap(); // Create IL0376F driver, (connection, waveform, bw, red, width, height, busy_timeout_ms) → Il0376fFull
    epd.clear(WHITE);                                                                // Fill framebuffer, (color)
                                                                                         // framebuffer set to white
    epd.set_pixel(5, 5, BLACK);                                                      // Set one pixel, (x, y, color)
                                                                                         // clears the framebuffer bit for that pixel
    epd.draw_rect(20, 20, 100, 60, BLACK, true);                                     // Draw rectangle, (x, y, w, h, color, fill)
                                                                                         // filled black block
    epd.draw_line(0, 0, 199, 299, BLACK);                                            // Draw line, (x0, y0, x1, y1, color)
                                                                                         // Bresenham diagonal
    epd.blit(150, 20, &[0xFF, 0x81, 0x81, 0xFF], 8, 4, BLACK);                       // Copy 1-bpp bitmap, (x, y, data, w, h, color)
                                                                                         // 8 x 4 box, MSB first
    epd.set_mode(MODE_KWR).unwrap();                                                 // Select pixel mode, (mode)
                                                                                         // PSR.KWR cleared: RED becomes available (needs the red buffer)
    epd.draw_rect(20, 100, 60, 40, RED, true);                                       // Draw rectangle, (x, y, w, h, color, fill)
                                                                                         // red block (white in the B/W plane + red bit)
    epd.draw_rect(100, 100, 40, 40, GRAY1, true);                                    // Draw rectangle, (x, y, w, h, color, fill)
                                                                                         // light-gray block (DDX = 1: 01)
    let colour = epd.get_pixel(30, 30);                                              // Read framebuffer pixel, (x, y) → u8 colour
                                                                                         // BLACK here
    epd.set_flip(false, false).unwrap();                                             // Mirror output, (horizontal, vertical)
                                                                                         // PSR.SHL / UD at power-on values
    epd.set_power(3, 20.0, 4.0, -4.0).unwrap();                                      // Set power, (rvshls 0-3, vgh V, vdps V, vdns V)
                                                                                         // PWR: +-15 V sources, 20 V gate, +-4 V red levels
    epd.set_vcom_dc(-1.0).unwrap();                                                  // Set VCOM_DC, (volts 0 .. -6.3)
                                                                                         // VDCS = 0x0A
    epd.set_frame_rate(50).unwrap();                                                 // Set frame rate, (hz 3..137)
                                                                                         // PLL = 0x2A (power-on value)
    epd.set_soft_start(0x17, 0x17, 0x17).unwrap();                                   // Set booster soft start, (a, b, c)
                                                                                         // vendor BTST phases
    epd.set_interval(7, false, 1).unwrap();                                          // Set VCOM/data interval, (cdi 0-15, border_floating, ddx)
                                                                                         // keeps DDX = 1 so the framebuffer mapping holds
    epd.set_temperature_sensor(true).unwrap();                                       // Select temperature sensor, (external)
                                                                                         // external LM75 (initialisation default)
    epd.set_waveform(&waveform).unwrap();                                            // Rewrite the eight LUTs, (waveform: 120 bytes)
                                                                                         // use the vendor's LUTs here
    let status = epd.read_status().unwrap();                                         // Read FLG, () → u8 bitfield
                                                                                         // needs DOUT wired (half-duplex)
    let temperature = epd.read_temperature().unwrap();                               // Read sensor, () → i8 °C
                                                                                         // external: D[10:0] / 8, signed
    let revision = epd.read_revision().unwrap();                                     // Read REV, () → u8
    let vcom = epd.read_vcom().unwrap();                                             // Read measured VCOM, () → f32 V
                                                                                         // -0.1 V x VV[5:0]
    let low_power = epd.read_low_power().unwrap();                                   // Read LPD, () → bool
                                                                                         // true when VDD < 2.5 V
    epd.show().unwrap();                                                             // Refresh panel, () → Result
                                                                                         // DTM1, DTM2, PON, DRF, POF; takes tens of seconds
    let ready = epd.wait_busy(Some(1000)).unwrap();                                  // Wait for BUSY_N high, (timeout_ms) → bool
                                                                                         // true when the controller is idle
    epd.send_command(0x50, &[0x17]).unwrap();                                        // Send raw command, (command, data)
                                                                                         // rewrites CDI with its power-on value
    epd.sleep().unwrap();                                                            // Power off the controller, () → Result
    epd.wake().unwrap();                                                             // Reset and re-initialise (LUTs rewritten), () → Result
                                                                                         // framebuffer is kept
    println!("colour={} status={} temperature={} revision={:?} vcom={} low_power={} ready={}", colour, status, temperature, revision, vcom, low_power, ready);
    println!("===DONE: 0 passed, 0 failed===");
}
