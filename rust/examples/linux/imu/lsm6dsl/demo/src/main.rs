//! Demo for the LSM6DSL — motion monitor with step counting, tap, free-fall and orientation detection.
//!
//! Self-tests, then ±4 g / ±500 dps at 416 Hz with the pedometer, tap, free-fall and orientation
//! detectors and a streaming FIFO. Every 100 ms print roll, pitch, gyro magnitude, temperature and
//! the step count; print TAP / FREE FALL / orientation when `poll_interrupt` reports them; once per
//! second drain the FIFO. Runs 60 s.

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::imu::lsm6dsl::{Lsm6dslFull, SOURCE_SINGLE_TAP, SOURCE_DOUBLE_TAP, SOURCE_FREE_FALL, SOURCE_ORIENTATION};

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x6A);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut delay = Delay;
    // Create LSM6DSL driver, (i2c, addr=0x6A, delay) → Result
    let mut imu = Lsm6dslFull::new(dev, addr, &mut delay).expect("init");

    // --- Built-in self-tests ---
    // The self-tests need the board lying still; the sensors return to their
    // previous configuration afterwards.
    // Run accel self-test, (delay) → Result<(bool, [f32; 3])> m/s²
    let (accel_ok, _) = imu.self_test_accel(&mut delay).expect("accel self-test");
    println!("accel self-test: {}", if accel_ok { "PASS" } else { "FAIL" });
    // Run gyro self-test, (delay) → Result<(bool, [f32; 3])> rad/s
    let (gyro_ok, _) = imu.self_test_gyro(&mut delay).expect("gyro self-test");
    println!("gyro self-test: {}", if gyro_ok { "PASS" } else { "FAIL" });

    // --- Configure ±4 g / ±500 dps at 416 Hz ---
    // 416 Hz suits tap detection; the gyroscope LPF1 keeps the noise
    // bandwidth down and the timestamp counts in 6.4 ms steps.
    // Configure accelerometer, (full_scale, odr, low_power) → Result
    imu.configure_accel(1, 6, false).expect("configure accel");
    // Configure gyroscope, (full_scale, odr, low_power) → Result
    imu.configure_gyro(2, 6, false).expect("configure gyro");
    // Configure gyro filters, (lpf1, bandwidth, high_pass, hp_cutoff) → Result
    imu.configure_gyro_filters(true, 1, false, 0).expect("gyro filters");
    // Enable timestamp, (enabled, high_resolution) → Result
    imu.enable_timestamp(true, false).expect("enable timestamp");

    // --- Motion events ---
    // Steps, single/double taps, free fall and orientation changes are all
    // read back through poll_interrupt(); the latched flags clear on read.
    // Configure pedometer, (threshold, use_4g, debounce_time, debounce_steps, delay) → Result
    imu.configure_pedometer(16, false, 13, 6, &mut delay).expect("pedometer");
    // Enable pedometer, (enabled) → Result
    imu.enable_pedometer(true).expect("enable pedometer");
    // Configure tap, (threshold_g, axes, shock, quiet, duration, double_tap) → Result
    imu.configure_tap(1.0, 0b111, 2, 2, 3, true).expect("tap");
    // Configure free fall, (threshold_mg, duration) → Result
    imu.configure_free_fall(312, 3).expect("free fall");
    // Configure orientation, (threshold_deg, four_d) → Result
    imu.configure_orientation(80, false).expect("orientation");
    // Configure interrupt pads, (active_low, open_drain, latched, pulsed_data_ready, all_on_int1) → Result
    imu.configure_interrupt_pins(false, false, true, false, false).expect("interrupt pins");

    // --- Stream into the FIFO ---
    // Continuous mode with a watermark of 60 words is drained once per second;
    // with both sensors undecimated every sample is a 6-word set (gyro XYZ, accel XYZ).
    // Configure FIFO, (mode, odr, gyro_decimation, accel_decimation, watermark, stop_on_threshold, temperature) → Result
    imu.configure_fifo(6, 4, 1, 1, 60, false, false).expect("configure fifo");
    std::thread::sleep(std::time::Duration::from_millis(200));

    for iteration in 0..600 {
        // --- Sample, tilt and step count ---
        // Check for new data, () → Result<(bool, bool, bool)>
        let (xl_ready, g_ready, _) = imu.data_ready().expect("data ready");
        if xl_ready && g_ready {
            // Read one coherent sample, () → Result<((f32, f32, f32), (f32, f32, f32), f32)> m/s², rad/s, °C
            let ((ax, ay, az), (gx, gy, gz), temp) = imu.read_all().expect("read_all");
            let roll = ay.atan2(az).to_degrees();
            let pitch = (-ax).atan2((ay * ay + az * az).sqrt()).to_degrees();
            let gmag = (gx * gx + gy * gy + gz * gz).sqrt();
            // Read step count, () → Result<u16>
            let steps = imu.step_count().expect("step count");
            println!("roll {:.1} pitch {:.1} |gyro| {:.3} rad/s  {:.1} C  steps {}", roll, pitch, gmag, temp, steps);
        }

        // --- Report taps, free fall and orientation ---
        // Poll interrupt status, () → Result<u16>
        let status = imu.poll_interrupt().expect("poll interrupt");
        if status & (SOURCE_SINGLE_TAP | SOURCE_DOUBLE_TAP) != 0 {
            // Read tap event, () → Result<(u8, u8, bool)>
            let (_taps, axes, _negative) = imu.tap_status().expect("tap status");
            println!("TAP {} on axis mask {}", if status & SOURCE_DOUBLE_TAP != 0 { "double" } else { "single" }, axes);
        }
        if status & SOURCE_FREE_FALL != 0 {
            println!("FREE FALL");
        }
        if status & SOURCE_ORIENTATION != 0 {
            // Read orientation, () → Result<u8>
            let orient = imu.orientation().expect("orientation read");
            println!("orientation 0x{:02X}", orient);
        }

        // --- Drain the FIFO once per second ---
        if iteration % 10 == 9 {
            let mut fifo = [0u8; 240];
            // Read FIFO pattern, () → Result<u16>
            let pattern = imu.fifo_pattern().expect("fifo pattern");
            // Read FIFO fill, () → Result<u16> words
            let n = imu.fifo_count().expect("fifo count");
            // Drain the FIFO, (buf) → Result<usize> words
            let got = imu.read_fifo(&mut fifo).expect("read fifo");
            // Read timestamp, () → Result<u32>
            let ts = imu.timestamp().expect("timestamp");
            println!("FIFO: {} words ({}), pattern {}, {} sets, t={}", n, got, pattern, got / 6, ts);
        }
        std::thread::sleep(std::time::Duration::from_millis(100));
    }
}
