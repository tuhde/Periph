//! SSD1351 complete example: every Full method on a Waveshare 1.5inch RGB OLED (Linux host).
//!
//! Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17 (no BUSY line).
use embedded_hal_bus::spi::ExclusiveDevice;
use gpio_cdev::{Chip, LineRequestFlags};
use linux_embedded_hal::{CdevPin, Delay, SpidevBus};
use periph::chips::display::ssd1351::{Ssd1351Full, DisplayMode, BUFFER_SIZE, BLACK, BLUE, CYAN, GREEN, MAGENTA, RED, WHITE, YELLOW};
use periph::connection::display::{DisplayConnection, NoPin, WireMode};
use spidev::{SpiModeFlags, Spidev, SpidevOptions};
use std::{thread::sleep, time::Duration};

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

    oled.clear(BLACK);                                                                  // Fill framebuffer, (color)
    oled.fill(BLUE);                                                                    // Fill framebuffer, (color)
    oled.draw_rect(0, 0, 128, 128, WHITE, false);                                       // Draw rectangle, (x, y, w, h, color, fill)
    oled.draw_rect(8, 8, 40, 30, RED, true);                                            // Draw rectangle, (x, y, w, h, color, fill)
    oled.draw_line(0, 0, 127, 127, GREEN);                                              // Software line, (x0, y0, x1, y1, color)
    oled.draw_line(0, 127, 127, 0, CYAN);                                               // Software line, (x0, y0, x1, y1, color)
    let mut sprite = [0u8; 128];
    for i in 0..64usize {
        let c = if ((i / 8) + (i % 8)) & 1 == 1 { YELLOW } else { MAGENTA };
        sprite[2 * i] = (c >> 8) as u8;
        sprite[2 * i + 1] = c as u8;
    }
    oled.blit(90, 10, &sprite, 8, 8);                                                   // Copy RGB565 bitmap, (x, y, data, w, h)
    oled.set_pixel(64, 64, WHITE);                                                      // Set one pixel, (x, y, color)
    println!("{:#06x}", oled.get_pixel(64, 64));                                        // Read framebuffer pixel, (x, y) → u16
    oled.show().unwrap();                                                               // Send framebuffer, () → Result
    sleep(Duration::from_secs(2));

    oled.fill(BLACK);                                                                   // Fill framebuffer, (color)
    oled.draw_rect(40, 40, 48, 48, WHITE, true);                                        // Draw rectangle, (x, y, w, h, color, fill)
    oled.show_region(32, 32, 64, 64).unwrap();                                          // Send region, (x, y, w, h) → Result
    sleep(Duration::from_secs(2));

    oled.set_display_mode(DisplayMode::Inverse).unwrap();                               // Display mode, (mode)
    sleep(Duration::from_millis(1500));
    oled.set_display_mode(DisplayMode::On).unwrap();                                    // Display mode, (mode)
    sleep(Duration::from_secs(1));
    oled.set_display_mode(DisplayMode::Off).unwrap();                                   // Display mode, (mode)
    sleep(Duration::from_secs(1));
    oled.set_display_mode(DisplayMode::Normal).unwrap();                                // Display mode, (mode)

    oled.set_contrast(0x30, 0x30, 0x30).unwrap();                                       // Channel contrast, (a, b, c) 0..=255
    sleep(Duration::from_secs(1));
    oled.set_contrast(0x8A, 0x51, 0x8A).unwrap();                                       // Channel contrast, (a, b, c) 0..=255
    oled.set_master_contrast(4).unwrap();                                               // Master contrast, (n 1..=16) n/16
    sleep(Duration::from_secs(1));
    oled.set_master_contrast(16).unwrap();                                              // Master contrast, (n 1..=16) n/16

    oled.set_flip(true, false).unwrap();                                                // Mirror, (horizontal, vertical)
    oled.show().unwrap();                                                               // Send framebuffer, () → Result
    sleep(Duration::from_millis(1500));
    oled.set_flip(false, false).unwrap();                                               // Mirror, (horizontal, vertical)
    oled.set_color_order(false).unwrap();                                               // Colour sequence, (bgr)
    oled.show().unwrap();                                                               // Send framebuffer, () → Result
    sleep(Duration::from_millis(1500));
    oled.set_color_order(true).unwrap();                                                // Colour sequence, (bgr)
    oled.set_start_line(32).unwrap();                                                   // RAM row shown at COM0, (line 0..=127)
    sleep(Duration::from_secs(1));
    oled.set_start_line(0).unwrap();                                                    // RAM row shown at COM0, (line 0..=127)
    oled.set_display_offset(0).unwrap();                                                // Vertical COM shift, (offset 0..=127)
    oled.set_multiplex(128).unwrap();                                                   // Multiplex ratio, (ratio 16..=128)
    oled.set_clock(0, 15).unwrap();                                                     // Clock, (divide_code 0..=10, osc 0..=15)
    oled.set_phase_length(2, 8).unwrap();                                               // Phase lengths, (phase1, phase2)
    oled.set_second_precharge(8).unwrap();                                              // Second pre-charge, (period 1..=15)
    oled.set_precharge_voltage(0x17).unwrap();                                          // Pre-charge voltage, (value 0..=31)
    oled.set_vcomh(5).unwrap();                                                         // VCOMH, (value 0..=7)
    oled.set_gray_linear().unwrap();                                                    // Linear gray table, ()
    oled.set_vsl(false).unwrap();                                                       // VSL source, (internal)
    oled.set_vdd_regulator(true).unwrap();                                              // VDD regulator, (internal)
    oled.set_gpio(0, 0).unwrap();                                                       // GPIO modes, (gpio0, gpio1)
    oled.set_command_lock(false).unwrap();                                              // Command lock, (lock)

    oled.scroll_horizontal(true, 1, 0, 128, 1).unwrap();                                // Scroll setup, (right, columns, start_row, rows, interval 1..=3)
    oled.scroll_start().unwrap();                                                       // Start scrolling, ()
    sleep(Duration::from_secs(4));
    oled.scroll_stop().unwrap();                                                        // Stop scrolling and redraw RAM, ()

    oled.sleep(false).unwrap();                                                         // Sleep, (deep)
    sleep(Duration::from_secs(1));
    oled.wake().unwrap();                                                               // Wake, ()
    oled.send_command(0xA6, &[]).unwrap();                                              // Raw command, (command, params)
    oled.display_off().unwrap();                                                        // Display off, ()
}
