//! IL3820 complete example: IL3820 e-paper panel (128 x 296, believed) on a Raspberry Pi (Linux host).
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

    epd.clear(WHITE);                                                                // Fill framebuffer, (color)
                                                                                     // whole framebuffer white
    epd.set_pixel(5, 5, BLACK);                                                      // Set one pixel, (x, y, color)
                                                                                     // clears the bit for that pixel
    epd.draw_rect(20, 20, 80, 60, BLACK, true);                                      // Draw rectangle, (x, y, w, h, color, fill)
                                                                                     // filled black block
    epd.draw_line(0, 0, 127, 295, BLACK);                                            // Draw line, (x0, y0, x1, y1, color)
                                                                                     // Bresenham diagonal
    epd.blit(100, 20, &[0xFF, 0x81, 0x81, 0xFF], 8, 4, BLACK);                       // Copy 1-bpp bitmap, (x, y, data, w, h, color)
                                                                                     // 8 x 4 box, MSB first
    let colour = epd.get_pixel(30, 30);                                              // Read framebuffer pixel, (x, y) → u8
                                                                                     // BLACK here
    epd.set_flip(false, false).unwrap();                                             // Mirror output, (horizontal, vertical) → Result
                                                                                     // data entry X+/Y+, the default orientation
    epd.set_temperature(25.0);                                                       // Set OTP waveform temperature, (celsius °C)
                                                                                     // host value, written to the temperature register (0x1A) before each update
    epd.show().unwrap();                                                             // Refresh panel, () → Result
                                                                                     // writes the RAM, updates, waits for BUSY, syncs the history buffer
    epd.draw_rect(40, 40, 80, 40, BLACK, true);                                      // Draw rectangle, (x, y, w, h, color, fill)
                                                                                     // changes the framebuffer only
    epd.show_region(40, 40, 80, 40).unwrap();                                        // Write a RAM window and refresh, (x, y, w, h) → Result
                                                                                     // less SPI traffic, same refresh time
    epd.refresh().unwrap();                                                          // Update from RAM, () → Result
                                                                                     // re-runs the update without writing RAM
    epd.wait_busy(Some(1000)).unwrap();                                              // Wait for BUSY low, (timeout_ms ms) → Result
                                                                                     // error when BUSY stays high

    // The settings below are not followed by a refresh: voltages and waveforms are
    // panel specific, and wake() restores the initialisation values.
    epd.set_gate_scan(false, false, false, 0).unwrap();                                 // Set gate scan order, (gd, sm, tb, start) → Result
                                                                                     // driver output control B[2:0] = 0
    epd.set_gate_voltage(22.0, -20.0).unwrap();                                      // Set VGH and VGL, (vgh 15–22 V, vgl -15 – -20 V) → Result
                                                                                     // the power-on values, 0.5 V steps
    epd.set_source_voltage(15.0).unwrap();                                           // Set VSH = -VSL, (volts 10–17 V) → Result
                                                                                     // the power-on values
    epd.set_vcom(0x55).unwrap();                                                     // Set VCOM, (code) → Result
                                                                                     // raw register value, the datasheet has no code table
    epd.set_border(0x33).unwrap();                                                   // Set border waveform, (value) → Result
                                                                                     // border stays in the white state
    epd.set_soft_start(0xCF, 0xCE, 0x8D).unwrap();                                   // Set booster soft start, (a, b, c) → Result
                                                                                     // the power-on values
    epd.use_external_sensor(false);                                                  // Select temperature source, (enabled)
                                                                                     // false: host temperature; true: I2C sensor on TSCL/TSDA (0x1D)
    epd.set_initial_display(true);                                                   // Include the initial display stage, (enabled)
                                                                                     // true: full-screen flash first (0xFF); false: differential update (0xF7)
    epd.set_initial_update(1, false, 0).unwrap();                                    // Display update control 1, (option 0–3, bypass, bypass_value) → Result
                                                                                     // power-on value: GS0 -> GS1
    epd.set_frame_timing(2, 8).unwrap();                                             // Set frame timing, (dummy_lines, gate_width) → Result
                                                                                     // power-on values
    epd.set_non_overlap(10).unwrap();                                                // Set gate/source non-overlap, (clocks 4–28) → Result
                                                                                     // power-on value
    epd.use_otp_waveform();                                                          // Use the OTP waveform, ()
                                                                                     // back to the waveform selected by the temperature
    epd.write_lut(&[0u8; 30]).unwrap();                                             // Load a user waveform, (lut 30 bytes) → Result
                                                                                     // placeholder: use the panel maker's table
    epd.send_command(0xFF, &[]).unwrap();                                            // Send raw command, (command, data) → Result
                                                                                     // NOP
    epd.sleep().unwrap();                                                            // Enter deep sleep (RAM lost), () → Result
                                                                                     // RAM content is lost
    epd.wake().unwrap();                                                             // Reset and re-initialise, () → Result
                                                                                     // framebuffer kept, OTP waveform restored
    epd.sleep().unwrap();                                                            // Enter deep sleep (RAM lost), () → Result
                                                                                     // leave the controller powered down
    println!("colour {}, size {} x {}", colour, epd.width(), epd.height());
}
