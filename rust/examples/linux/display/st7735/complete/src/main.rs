//! ST7735 complete example: every Full method on a 1.8" 128 x 160 TFT module (Linux host).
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
use std::thread::sleep;
use std::time::Duration;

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

    let mut tft = St7735Full::new(connection, Panel::Green128x160, 0, None, None, None, None, None).unwrap(); // Create ST7735 driver, (bus, panel, rotation, size, x_offset, y_offset, invert, bgr) → St7735Full

    println!("{} x {}", tft.width(), tft.height()); // Logical size, () → u16
    tft.fill(BLACK).unwrap(); // Fill screen, (color) → Result
    tft.fill_rect(10, 10, 50, 30, RED).unwrap(); // Fill rectangle, (x, y, w, h, color) → Result
                                                 // clipped to the screen; fully off screen sends nothing
    tft.draw_pixel(5, 5, WHITE).unwrap(); // Set one pixel, (x, y, color) → Result
    tft.draw_hline(0, 45, 128, YELLOW).unwrap(); // Horizontal line, (x, y, length, color) → Result
    tft.draw_vline(64, 0, 160, CYAN).unwrap(); // Vertical line, (x, y, length, color) → Result
    tft.draw_line(0, 0, 127, 159, GREEN).unwrap(); // Line, (x0, y0, x1, y1, color) → Result
                                                   // Bresenham, straight runs are sent as one window
    tft.draw_rect(40, 55, 48, 36, MAGENTA, false).unwrap(); // Rectangle, (x, y, w, h, color, fill) → Result
    tft.draw_rect(48, 62, 32, 22, color565(255, 128, 0), true).unwrap(); // Filled rectangle, (x, y, w, h, color, fill) → Result
                                                                       // color565 packs (r, g, b) → u16 RGB565
    let mut sprite = [0u16; 256];
    for (i, p) in sprite.iter_mut().enumerate() {
        *p = if (i / 16 + i % 16) & 1 != 0 { WHITE } else { BLUE };
    }
    tft.blit_u16(10, 100, 16, 16, &sprite).unwrap(); // Copy bitmap, (x, y, w, h, pixels) → Result
                                                     // blit() takes big-endian bytes
    tft.blit(30, 100, 2, 2, &[0xF8, 0x00, 0x07, 0xE0, 0x00, 0x1F, 0xFF, 0xFF]).unwrap(); // Copy bitmap, (x, y, w, h, data) → Result

    let mut row = [0u16; 100];
    for (x, p) in row.iter_mut().enumerate() {
        *p = color565(x as u8 * 2, x as u8 * 2, x as u8 * 2);
    }
    tft.begin_pixels(14, 130, 100, 16).unwrap(); // Open memory write, (x, y, w, h) → Result
                                                 // window must lie inside the screen
    for _ in 0..15 {
        tft.write_pixels_u16(&row).unwrap(); // Append pixels, (pixels) → Result
    }
    tft.write_pixels(&[0u8; 200]).unwrap(); // Append pixels, (data) → Result
    tft.end_pixels().unwrap(); // Close memory write, () → Result
    sleep(Duration::from_secs(2));

    tft.set_rotation(1).unwrap(); // Orientation, (rotation 0..3) → Result
                                  // MADCTL; the screen is not redrawn
    tft.fill_rect(0, 0, 40, 20, RED).unwrap(); // Fill rectangle, (x, y, w, h, color) → Result
    tft.set_rotation(0).unwrap(); // Orientation, (rotation 0..3) → Result
    tft.set_color_order(false).unwrap(); // Colour order, (bgr) → Result
    sleep(Duration::from_secs(1));
    tft.set_color_order(true).unwrap(); // Colour order, (bgr) → Result
    tft.set_inversion(true).unwrap(); // Inversion, (on) → Result
    sleep(Duration::from_secs(1));
    tft.set_inversion(false).unwrap(); // Inversion, (on) → Result

    tft.set_scroll_area(20, 20).unwrap(); // Scroll areas, (top, bottom) → Result
                                          // fixed rows at top and bottom; rotation 0 only
    for offset in (0..=120).step_by(2) {
        tft.scroll(offset).unwrap(); // Scroll, (offset) → Result
        sleep(Duration::from_millis(10));
    }
    tft.scroll_off().unwrap(); // Leave scroll mode, () → Result

    tft.set_partial_area(40, 119).unwrap(); // Partial area, (first_row, last_row) → Result
    sleep(Duration::from_secs(1));
    tft.partial_off().unwrap(); // Normal mode, () → Result
    tft.set_idle(true).unwrap(); // Idle mode (8 colours), (on) → Result
    sleep(Duration::from_secs(1));
    tft.set_idle(false).unwrap(); // Idle mode (8 colours), (on) → Result
    tft.set_tearing(true, false).unwrap(); // TE output, (on, hblank) → Result
    tft.set_tearing(false, false).unwrap(); // TE output, (on, hblank) → Result
    tft.set_gamma_curve(2).unwrap(); // Gamma curve, (curve 1..4) → Result
    tft.set_gamma_curve(1).unwrap(); // Gamma curve, (curve 1..4) → Result

    tft.set_frame_rate(1, 44, 45).unwrap(); // Frame rate, (rtna 0..15, front, back) → Result
                                            // 1 = about 80 Hz at 160 lines
    tft.set_inversion_control(true, true, true).unwrap(); // Inversion type, (normal, idle, partial) → Result
                                                          // true = column inversion, false = dot inversion
    tft.set_power_control(5, 2, 2).unwrap(); // Analog supply, (avdd 0..7, vrhp 0..31, vrhn 0..31) → Result
    tft.set_gate_voltage(3, 1, 1).unwrap(); // Gate voltages, (vgh25 0..3, vgl 0..3, vgh 0..2) → Result
    tft.set_vcom(14).unwrap(); // VCOM, (code 0..63) → Result
    let positive = [0x02, 0x1C, 0x07, 0x12, 0x37, 0x32, 0x29, 0x2D, 0x29, 0x25, 0x2B, 0x39, 0x00, 0x01, 0x03, 0x10];
    let negative = [0x03, 0x1D, 0x07, 0x06, 0x2E, 0x2C, 0x29, 0x2D, 0x2E, 0x2E, 0x37, 0x3F, 0x00, 0x00, 0x02, 0x10];
    tft.set_gamma_table(&positive, &negative).unwrap(); // Gamma tables, (positive 16 B, negative 16 B) → Result

    match tft.read_id() {
        Ok(id) => println!("ID {id:02X?}"), // Read ID bytes, () → Result<[u8; 3]>
        Err(e) => println!("read_id needs a half-duplex wire mode: {e:?}"),
    }

    tft.display_off().unwrap(); // Blank display, () → Result
    tft.display_on().unwrap(); // Show display, () → Result
    tft.set_backlight(false).unwrap(); // Backlight, (on) → Result
    tft.set_backlight(true).unwrap(); // Backlight, (on) → Result
    tft.send_command(0x13, &[]).unwrap(); // Raw command, (cmd, params) → Result
    tft.sleep().unwrap(); // Sleep, () → Result
    sleep(Duration::from_secs(1));
    tft.wake().unwrap(); // Wake, () → Result
}
