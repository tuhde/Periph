use linux_embedded_hal::I2cdev;
use periph::chips::rtc::{Bq32000DateTime, Bq32000Full, CalibrationOutput};

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut rtc = Bq32000Full::new(dev, 0x68).expect("init BQ32000"); // Create BQ32000 Full driver, (i2c, addr=0x68)
                                                        // reads the clock registers once, no writes

    rtc.set_datetime(Bq32000DateTime {
        year: 2026, month: 11, day: 28, weekday: 6, hour: 14, minute: 30, second: 0,
    }).expect("set_datetime");                          // Set the calendar clock, (datetime, year 2000–2099, weekday 0=Sun) → ()
                                                        // one 7-byte write; STOP = 0, OF = 0, century off
    let dt = rtc.get_datetime().expect("get_datetime"); // Read the calendar clock, () → DateTime
                                                        // decodes the seven BCD registers 0x00–0x06
    let failed = rtc.oscillator_failed().expect("oscillator_failed"); // Query oscillator-fail flag, () → bool
                                                        // true after the first power-up or a crystal dropout
    rtc.clear_oscillator_fail().expect("clear_oscillator_fail"); // Clear oscillator-fail flag, () → ()
                                                        // read-modify-write of MINUTES bit 7
    rtc.stop_oscillator().expect("stop_oscillator");    // Stop the oscillator, () → ()
                                                        // STOP = 1, the clock no longer advances
    rtc.start_oscillator().expect("start_oscillator");  // Start the oscillator, () → ()
                                                        // STOP = 0; 1 then 0 force-starts a fresh chip

    rtc.set_century(true, 0).expect("set_century");     // Write century bits, (enable, century) → ()
                                                        // CENT toggles when the year rolls 99 → 00
    let century = rtc.get_century().expect("get_century"); // Read century bits, () → (enabled, century_bit)

    rtc.set_calibration(12.2).expect("set_calibration"); // Set calibration, (ppm −126.5…+63.5) → ()
                                                        // nearest step: CAL = 6, S = 0 → +12.21 ppm (slows the RTC)
    let ppm = rtc.get_calibration().expect("get_calibration"); // Read calibration, () → f32 ppm

    rtc.set_calibration_output(CalibrationOutput::Hz1)  // Output test signal on IRQ, (Off|Hz512|Hz1) → ()
        .expect("set_calibration_output");              // 1 Hz includes the ppm adjustment (SF key sequence for FTF)
    rtc.set_calibration_output(CalibrationOutput::Off)  // Turn the test signal off, (Off) → ()
        .expect("set_calibration_output");
    rtc.set_irq(true).expect("set_irq");                // Drive IRQ as a level, (level) → ()
                                                        // FT = 0, OUT = 1: open drain released (pull-up to VCC)

    rtc.enable_trickle_charge(false).expect("enable_trickle_charge"); // Enable trickle charger, (fet_bypass) → ()
                                                        // supercap only — never with a primary coin cell
    rtc.disable_trickle_charge().expect("disable_trickle_charge"); // Disable trickle charger, () → ()
                                                        // TCHE = 0xA, TCH2 = 0, TCFE = 0

    let cfg1 = rtc.read_register(0x07).expect("read_register"); // Read raw register, (reg 0x00–0x09) → u8
    rtc.write_register(0x07, cfg1).expect("write_register"); // Write raw register, (reg 0x00–0x09, value) → ()
                                                        // reserved bits of 0x08/0x09 are preserved

    println!("{:?} oscillator_failed={}", dt, failed);
    println!("century {:?} calibration {:.2} ppm CAL_CFG1=0x{:02X}", century, ppm, cfg1);
}
