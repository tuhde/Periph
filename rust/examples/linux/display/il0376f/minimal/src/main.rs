//! IL0376F minimal example: 200 x 300 B/W/R e-paper panel on a Raspberry Pi (Linux host).
//!
//! Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17, BUSY=GPIO24.
//! Each refresh blocks for tens of seconds.
use embedded_hal_bus::spi::ExclusiveDevice;
use gpio_cdev::{Chip, LineRequestFlags};
use linux_embedded_hal::{CdevPin, Delay, SpidevBus};
use periph::chips::display::il0376f::{Il0376fMinimal, BLACK, WHITE};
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
    let mut epd = Il0376fMinimal::new(connection, &waveform, &mut bw, None, 200, 300, Some(30_000)).unwrap(); // Create IL0376F driver, (connection, waveform, bw, red=None, width, height, busy_timeout_ms) → Il0376fMinimal
    epd.clear(WHITE);                                                                // Fill framebuffer, (color)
    epd.set_pixel(10, 10, BLACK);                                                    // Set one pixel, (x, y, color)
    for x in 20..120 {
        epd.set_pixel(x, 40, BLACK);                                                   // Set one pixel, (x, y, color)
    }
    epd.show().unwrap();                                                             // Refresh panel (tens of seconds), () → Result
    epd.sleep().unwrap();                                                            // Power off the controller, () → Result
}
