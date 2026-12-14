//! ST7796S complete example: every Full method on a 320 x 480 TFT module (Linux host).
//!
//! Wiring: SDA=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RES=GPIO17, BL=GPIO24.
use embedded_hal_bus::spi::ExclusiveDevice;
use gpio_cdev::{Chip, LineRequestFlags};
use linux_embedded_hal::{CdevPin, Delay, SpidevBus};
use periph::chips::display::st7796s::{
    color565, MipiTftFullOps, St7796sFull, BLACK, BLUE, CYAN, GREEN, MAGENTA, RED, WHITE, YELLOW,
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
    let dc = CdevPin::new(chip.get_line(25).unwrap().request(LineRequestFlags::OUTPUT, 0, "st7796s").unwrap()).unwrap(); // Create D/C# pin, (line=25) → CdevPin
    let res = CdevPin::new(chip.get_line(17).unwrap().request(LineRequestFlags::OUTPUT, 1, "st7796s").unwrap()).unwrap(); // Create RES# pin, (line=17) → CdevPin
    let bl = CdevPin::new(chip.get_line(24).unwrap().request(LineRequestFlags::OUTPUT, 0, "st7796s").unwrap()).unwrap(); // Create backlight pin, (line=24) → CdevPin
    let mut spi = Spidev::open("/dev/spidev0.0").expect("open spidev");
    spi.configure(&SpidevOptions::new().max_speed_hz(15_000_000).mode(SpiModeFlags::SPI_MODE_0).build()).unwrap();
    let device = ExclusiveDevice::new_no_delay(SpidevBus(spi), NullCs).unwrap();
    let connection = DisplayConnection::new(device, dc, Some(res), None::<NoPin>, Delay, WireMode::Simplex) // Create display connection, (spi, dc, res, busy=None, delay, wire_mode)
        .unwrap()
        .with_backlight(bl) // Attach backlight, (pin) → DisplayConnection
        .unwrap();

    let mut tft = St7796sFull::new(connection, 0, true, false, true).unwrap(); // Create ST7796S driver, (bus, rotation, mirror_x, invert, bgr) → St7796sFull

    println!("{} x {}", tft.width(), tft.height()); // Logical size, () → u16
    tft.fill(BLACK).unwrap(); // Fill screen, (color) → Result
    tft.fill_rect(10, 10, 60, 40, RED).unwrap(); // Fill rectangle, (x, y, w, h, color) → Result
                                                 // clipped to the screen; fully off screen sends nothing
    tft.draw_pixel(5, 5, WHITE).unwrap(); // Set one pixel, (x, y, color) → Result
    tft.draw_hline(0, 60, 320, YELLOW).unwrap(); // Horizontal line, (x, y, length, color) → Result
    tft.draw_vline(160, 0, 480, CYAN).unwrap(); // Vertical line, (x, y, length, color) → Result
    tft.draw_line(0, 0, 319, 479, GREEN).unwrap(); // Line, (x0, y0, x1, y1, color) → Result
                                                   // Bresenham, straight runs are sent as one window
    tft.draw_rect(80, 80, 80, 60, MAGENTA, false).unwrap(); // Rectangle, (x, y, w, h, color, fill) → Result
    tft.draw_rect(90, 90, 60, 40, color565(255, 128, 0), true).unwrap(); // Filled rectangle, (x, y, w, h, color, fill) → Result
                                                                       // color565 packs (r, g, b) → u16 RGB565
    let mut sprite = [0u16; 256];
    for (i, p) in sprite.iter_mut().enumerate() {
        *p = if (i / 16 + i % 16) & 1 != 0 { WHITE } else { BLUE };
    }
    tft.blit_u16(20, 200, 16, 16, &sprite).unwrap(); // Copy bitmap, (x, y, w, h, pixels) → Result
                                                     // blit() takes big-endian bytes
    tft.blit(40, 200, 2, 2, &[0xF8, 0x00, 0x07, 0xE0, 0x00, 0x1F, 0xFF, 0xFF]).unwrap(); // Copy bitmap, (x, y, w, h, data) → Result

    let mut row = [0u16; 120];
    for (x, p) in row.iter_mut().enumerate() {
        *p = color565(x as u8 * 2, x as u8 * 2, x as u8 * 2);
    }
    tft.begin_pixels(60, 240, 120, 16).unwrap(); // Open memory write, (x, y, w, h) → Result
                                                 // window must lie inside the screen
    for _ in 0..15 {
        tft.write_pixels_u16(&row).unwrap(); // Append pixels, (pixels) → Result
    }
    tft.write_pixels(&[0u8; 240]).unwrap(); // Append pixels, (data) → Result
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
    for offset in (0..=440).step_by(4) {
        tft.scroll(offset).unwrap(); // Scroll, (offset) → Result
        sleep(Duration::from_millis(10));
    }
    tft.scroll_off().unwrap(); // Leave scroll mode, () → Result

    tft.set_partial_area(120, 359).unwrap(); // Partial area, (first_row, last_row) → Result
    sleep(Duration::from_secs(1));
    tft.partial_off().unwrap(); // Normal mode, () → Result
    tft.set_idle(true).unwrap(); // Idle mode (8 colours), (on) → Result
    sleep(Duration::from_secs(1));
    tft.set_idle(false).unwrap(); // Idle mode (8 colours), (on) → Result
    tft.set_tearing(true, false).unwrap(); // TE output, (on, hblank) → Result
    tft.set_tearing(false, false).unwrap(); // TE output, (on, hblank) → Result
    if let Err(e) = tft.set_gamma_curve(1) {
        println!("set_gamma_curve: {e:?}"); // Gamma curve, (curve) → Result
    } // not supported: the ST7796S has no gamma curves

    tft.set_brightness(128).unwrap(); // Display brightness, (value 0..255) → Result
                                      // only visible if the backlight is driven from the PWM output
    tft.set_content_adaptive(1).unwrap(); // Adaptive brightness, (mode 0..3) → Result
    tft.set_frame_rate(10, 16, 0).unwrap(); // Frame rate, (frs 0..15, rtna 0..31, diva) → Result
                                            // 60 Hz; unlocks and locks the command set
    tft.set_dot_inversion(1).unwrap(); // Drive inversion, (dots 0, 1, 2) → Result
    tft.set_power_control(6).unwrap(); // Grayscale voltage, (vrh 0..39) → Result
    tft.set_gate_voltages(2, 5).unwrap(); // Gate voltages, (vghs 0..7, vgls 0..7) → Result
    tft.set_vcom(24).unwrap(); // VCOM level, (vcmp 0..63) → Result
    tft.set_vcom_offset(0).unwrap(); // VCOM offset, (offset -32..31) → Result
    let positive = [0xF0, 0x09, 0x0B, 0x06, 0x04, 0x15, 0x2F, 0x54, 0x42, 0x3C, 0x17, 0x14, 0x18, 0x1B];
    let negative = [0xE0, 0x09, 0x0B, 0x06, 0x04, 0x03, 0x2B, 0x43, 0x42, 0x3B, 0x16, 0x14, 0x17, 0x1B];
    tft.set_gamma_table(&positive, &negative).unwrap(); // Gamma tables, (positive 14 B, negative 14 B) → Result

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
