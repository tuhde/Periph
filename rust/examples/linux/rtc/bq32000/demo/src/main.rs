//! Backup clock: checks the oscillator-fail flag and seeds the clock from the
//! host time (UTC) on first use, prints the time for 10 s, trims the
//! oscillator by +12.2 ppm, outputs the 1 Hz calibration signal on IRQ for
//! 5 s, and invites you to pull VCC to watch the clock keep running from the
//! backup supply. Pass `--supercap` to enable the trickle charger (only with
//! a supercap on VBACK).

use std::thread::sleep;
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use linux_embedded_hal::I2cdev;
use periph::chips::rtc::{Bq32000DateTime, Bq32000Full, CalibrationOutput};

/// Host time in UTC as a `DateTime` (days-to-civil conversion, no extra crates).
fn host_time() -> Bq32000DateTime {
    let secs = SystemTime::now().duration_since(UNIX_EPOCH).expect("clock").as_secs() as i64;
    let days = secs.div_euclid(86_400);
    let tod = secs.rem_euclid(86_400);
    let z = days + 719_468;
    let era = z.div_euclid(146_097);
    let doe = z - era * 146_097;
    let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let day = doy - (153 * mp + 2) / 5 + 1;
    let month = if mp < 10 { mp + 3 } else { mp - 9 };
    let year = yoe + era * 400 + if month <= 2 { 1 } else { 0 };
    Bq32000DateTime {
        year: year as u16,
        month: month as u8,
        day: day as u8,
        weekday: (days + 4).rem_euclid(7) as u8, // 1970-01-01 was a Thursday
        hour: (tod / 3600) as u8,
        minute: (tod / 60 % 60) as u8,
        second: (tod % 60) as u8,
    }
}

fn show(rtc: &mut Bq32000Full<I2cdev>) {
    let dt = rtc.get_datetime().expect("get_datetime"); // Read the calendar clock, () → DateTime
    println!("{:04}-{:02}-{:02} {:02}:{:02}:{:02}", dt.year, dt.month, dt.day, dt.hour, dt.minute, dt.second);
}

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let supercap = std::env::args().any(|a| a == "--supercap");

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut rtc = Bq32000Full::new(dev, 0x68).expect("init BQ32000"); // Create BQ32000 Full driver, (i2c, addr=0x68)

    // --- Is the stored time valid? ---
    // OF is always set after the very first power-up and after any
    // oscillator dropout. Then the oscillator is force-started (STOP 1 → 0)
    // and the clock seeded from the host time; set_datetime also clears OF.
    let failed = rtc.oscillator_failed().expect("oscillator_failed"); // Query oscillator-fail flag, () → bool
    println!("oscillator_failed: {}", failed);
    if failed {
        rtc.stop_oscillator().expect("stop_oscillator"); // Stop the oscillator, () → ()
        rtc.start_oscillator().expect("start_oscillator"); // Start the oscillator, () → ()
        rtc.set_datetime(host_time()).expect("set_datetime"); // Set the calendar clock, (datetime) → ()
        println!("clock seeded from host time (UTC)");
    }

    // --- Watch it tick ---
    for _ in 0..10 {
        show(&mut rtc);
        sleep(Duration::from_secs(1));
    }

    // --- Trim the crystal ---
    // +12.2 ppm slows the clock by the nearest step (6 × 2.03 ppm =
    // +12.21 ppm). Verify the direction with a frequency counter on the 1 Hz
    // output.
    rtc.set_calibration(12.2).expect("set_calibration"); // Set calibration, (ppm −126.5…+63.5) → ()
    let ppm = rtc.get_calibration().expect("get_calibration"); // Read calibration, () → f32 ppm
    println!("calibration: {:.2} ppm", ppm);

    // --- 1 Hz calibration signal on IRQ for 5 s ---
    // Connect a frequency counter or scope to IRQ (pull-up to VCC). The 1 Hz
    // output includes the ppm adjustment; 512 Hz would not.
    rtc.set_calibration_output(CalibrationOutput::Hz1)  // Output test signal on IRQ, (Off|Hz512|Hz1) → ()
        .expect("set_calibration_output");
    sleep(Duration::from_secs(5));
    rtc.set_calibration_output(CalibrationOutput::Off)  // Turn the test signal off, (Off) → ()
        .expect("set_calibration_output");

    // --- Optional: charge a supercap ---
    if supercap {
        rtc.enable_trickle_charge(false).expect("enable_trickle_charge"); // Enable trickle charger, (fet_bypass) → ()
        println!("trickle charger enabled (supercap)");
    }

    // --- Backup switchover ---
    // Manual step: disconnect VCC for a few seconds while VBACK (coin cell or
    // supercap) stays connected, then reconnect it. The clock keeps running;
    // wait > 1 s after VCC returns before trusting the registers.
    println!("disconnect VCC briefly now, then reconnect it ...");
    sleep(Duration::from_millis(16_100));
    show(&mut rtc);
}
