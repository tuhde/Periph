//! IL91874 complete example: 320 x 300 B/W e-paper panel on a Raspberry Pi (Linux host).
//!
//! Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17, BUSY=GPIO24.
//! The read_* calls need DOUT: join DIN and DOUT through a ~1 kOhm resistor to MISO (GPIO9).
//! Each refresh blocks for tens of seconds.
use embedded_hal_bus::spi::ExclusiveDevice;
use gpio_cdev::{Chip, LineRequestFlags};
use linux_embedded_hal::{CdevPin, Delay, SpidevBus};
use periph::chips::display::il91874::{Il91874Full, BLACK, WHITE, MODE_KW};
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
    let dc = CdevPin::new(chip.get_line(25).unwrap().request(LineRequestFlags::OUTPUT, 0, "il91874").unwrap()).unwrap(); // Create D/C# pin, (line=25) → CdevPin
    let res = CdevPin::new(chip.get_line(17).unwrap().request(LineRequestFlags::OUTPUT, 1, "il91874").unwrap()).unwrap(); // Create RES# pin, (line=17) → CdevPin
    let busy = CdevPin::new(chip.get_line(24).unwrap().request(LineRequestFlags::INPUT, 0, "il91874").unwrap()).unwrap(); // Create BUSY_N pin, (line=24) → CdevPin
    let mut spi = Spidev::open("/dev/spidev0.0").expect("open spidev");
    spi.configure(&SpidevOptions::new().max_speed_hz(1_000_000).mode(SpiModeFlags::SPI_MODE_0).build()).unwrap();
    let device = ExclusiveDevice::new_no_delay(SpidevBus(spi), NullCs).unwrap();
    let connection = DisplayConnection::new(device, dc, Some(res), Some(busy), Delay, WireMode::HalfDuplexPin).unwrap(); // Create display connection, (spi, dc, res, busy, delay, wire_mode)

    let mut bw = [0u8; 12000];
    let mut epd = Il91874Full::new(connection, &mut bw, None, 320, 300, Some(30_000)).unwrap(); // Create IL91874 driver, (connection, bw, red=None, width, height, busy_timeout_ms) → Il91874Full
    epd.clear(WHITE);                                                                // Fill framebuffer, (color)
                                                                                         // framebuffer set to white
    epd.set_pixel(5, 5, BLACK);                                                      // Set one pixel, (x, y, color)
                                                                                         // clears the framebuffer bit for that pixel
    epd.draw_rect(20, 20, 100, 60, BLACK, true);                                     // Draw rectangle, (x, y, w, h, color, fill)
                                                                                         // filled black block
    epd.draw_line(0, 0, 319, 299, BLACK);                                            // Draw line, (x0, y0, x1, y1, color)
                                                                                         // Bresenham diagonal
    epd.blit(150, 20, &[0xFF, 0x81, 0x81, 0xFF], 8, 4, BLACK);                       // Copy 1-bpp bitmap, (x, y, data, w, h, color)
                                                                                         // 8 x 4 box, MSB first
    let colour = epd.get_pixel(30, 30);                                              // Read framebuffer pixel, (x, y) → u8 colour
                                                                                         // BLACK here
    epd.set_mode(MODE_KW).unwrap();                                                  // Select pixel mode, (mode)
                                                                                         // PSR.BWR set: black/white (MODE_KWR needs a red buffer)
    epd.set_flip(false, false).unwrap();                                             // Mirror output, (horizontal, vertical)
                                                                                         // PSR.SHL / UD at power-on values
    epd.set_power(10.0, 10.0, 3.0, 16.0).unwrap();                                   // Set source/gate power, (vsh V, vsl V, vshr V, vgh V)
                                                                                         // PWR: +-10 V sources, +-16 V gates
    epd.set_osc(0, 60).unwrap();                                                 // Set oscillator, (sel_div 0–3, sel_f 0–63)
                                                                                         // power-on value 0x3C = 76.29 Hz
    epd.set_soft_start(0x17, 0x17, 0x17).unwrap();                                   // Set booster soft start, (a, b, c)
                                                                                         // vendor BTST phases
    epd.set_power_off_delays(5, 10, 40).unwrap();                                   // Set power-off delays, (vsh_ms, vsl_ms, vshr_ms: 5/10/20/40)
                                                                                         // PFS: VSH 5 ms, VSL 10 ms, VSHR 40 ms
    epd.set_interval(7, 2, 1).unwrap();                                              // Set VCOM/data interval, (cdi 0–15, border, polarity)
                                                                                         // keeps DDX = 01 so the framebuffer mapping holds
    epd.set_temperature_sensor(false, 0).unwrap();                                   // Select temperature sensor, (external, offset -7..7 °C)
                                                                                         // internal sensor, no offset
    let status = epd.read_status().unwrap();                                         // Read FLG, () → u8 bitfield
                                                                                         // needs DOUT wired (half-duplex)
    let temperature = epd.read_temperature().unwrap();                               // Read sensor, () → i8 °C
                                                                                         // signed internal temperature
    let revision = epd.read_revision().unwrap();                                // Read REV, () → u8
                                                                                         // LUT_REV
    epd.show().unwrap();                                                             // Refresh panel, () → Result
                                                                                         // DTM1 (OLD), DTM2 (NEW), PON, DRF, POF; takes tens of seconds
    epd.draw_rect(40, 100, 80, 40, BLACK, true);                                     // Draw rectangle, (x, y, w, h, color, fill)
    epd.show_region(40, 100, 80, 40, false).unwrap();                                       // Refresh a window, (x, y, w, h, data_follow_vcom)
                                                                                         // PDTM1/PDTM2 + PDRF: only the window is written and refreshed
    let ready = epd.wait_busy(Some(1000)).unwrap();                                  // Wait for BUSY_N high, (timeout_ms) → bool
                                                                                         // true when the controller is idle
    epd.send_command(0x50, &[0x97]).unwrap();                                        // Send raw command, (command, data)
                                                                                         // rewrites CDI with its B/W value
    epd.sleep().unwrap();                                                            // Enter deep sleep, () → Result
    epd.wake().unwrap();                                                             // Reset and re-initialise, () → Result
                                                                                         // framebuffer is kept
    println!("colour={} status={} temperature={} revision={:?} ready={}", colour, status, temperature, revision, ready);
    println!("===DONE: 0 passed, 0 failed===");
}
