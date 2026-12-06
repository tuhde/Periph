use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::gyroscope::{
    FXAS21002CFull, FXAS21002C_AXIS_X, FXAS21002C_AXIS_Y, FXAS21002C_AXIS_Z, FXAS21002C_FIFO_CIRCULAR,
    FXAS21002C_FIFO_OFF, FXAS21002C_SOURCE_RATE_THRESHOLD,
};
use periph::connection::Connection;
use std::time::{Duration, Instant};

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x20);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    // Create FXAS21002C driver, (connection, addr=0x20, delay) → Result
    let mut gyro = FXAS21002CFull::new(Connection::new(dev), addr, Delay).expect("init FXAS21002C");

    // --- Configure for a yaw integrator at 200 Hz, ±500 dps ---
    // 200 Hz gives a 5 ms integration step; ±500 dps leaves headroom for brisk
    // hand rotation; LPF code 0 keeps the widest bandwidth.
    // Configure, (odr Hz, full_scale dps, bandwidth 0-2, double_range) → Result<bool>
    gyro.configure(200.0, 500, 0, false).expect("configure");

    // --- Calibrate the zero-rate offset (keep the device still) ---
    // Averaging 200 samples (1 s) gives the per-axis bias to subtract later.
    println!("Calibrating, keep the device stationary...");
    let (mut sx, mut sy, mut sz) = (0.0f32, 0.0f32, 0.0f32);
    for _ in 0..200 {
        // Check data ready, () → Result<bool>
        while !gyro.data_ready().expect("data_ready") {}
        // Read angular rate, () → Result<(f32, f32, f32)> rad/s
        let (x, y, z) = gyro.gyro().expect("gyro");
        sx += x;
        sy += y;
        sz += z;
    }
    let (off_x, off_y, off_z) = (sx / 200.0, sy / 200.0, sz / 200.0);
    println!("offsets: x={:.5} y={:.5} z={:.5} rad/s", off_x, off_y, off_z);

    // --- Integrate yaw for 10 s, flag shakes ---
    // Accumulate the offset-corrected z rate over the measured step time and
    // print the angle once per second. A vector magnitude above 3 rad/s prints SHAKE.
    let start = Instant::now();
    let mut last = start;
    let mut next_print = 1.0f32;
    let mut yaw = 0.0f32;
    while start.elapsed() < Duration::from_secs(10) {
        if gyro.data_ready().expect("data_ready") {
            let (x, y, z) = gyro.gyro().expect("gyro");
            let now = Instant::now();
            yaw += (z - off_z) * now.duration_since(last).as_secs_f32();
            last = now;
            if (x * x + y * y + z * z).sqrt() > 3.0 {
                println!("SHAKE");
            }
            if start.elapsed().as_secs_f32() >= next_print {
                println!("yaw = {:.3} rad", yaw);
                next_print += 1.0;
            }
        }
    }

    // --- Rate-threshold events ---
    // Trigger at 100 dps on all axes with a 5-sample debounce and report the
    // events through poll_interrupt for 5 s.
    // Set rate threshold, (threshold_dps, axes mask, count, latch, clear_on_below) → Result<bool>
    gyro.set_rate_threshold(100.0, FXAS21002C_AXIS_X | FXAS21002C_AXIS_Y | FXAS21002C_AXIS_Z, 5, true, false)
        .expect("set_rate_threshold");
    // Enable interrupt source, (source, pin 1/2) → Result<bool>
    gyro.enable_interrupt(FXAS21002C_SOURCE_RATE_THRESHOLD, 1).expect("enable_interrupt");
    let until = Instant::now() + Duration::from_secs(5);
    while Instant::now() < until {
        // Read interrupt sources, () → Result<u8>
        if gyro.poll_interrupt().expect("poll_interrupt") & FXAS21002C_SOURCE_RATE_THRESHOLD != 0 {
            // Read RT_SRC (clears latch), () → Result<u8>
            println!("rate threshold event: RT_SRC=0x{:02X}", gyro.read_rate_threshold().expect("rt"));
        }
        std::thread::sleep(Duration::from_millis(50));
    }
    // Disable interrupt source, (source) → Result<bool>
    gyro.disable_interrupt(FXAS21002C_SOURCE_RATE_THRESHOLD).expect("disable_interrupt");

    // --- Temperature and self-test ---
    // The temperature sensor is 1 degC/LSB; the self-test needs a stationary device.
    // Read temperature, () → Result<i8> °C
    println!("temperature: {} degC", gyro.temperature().expect("temperature"));
    // Run self-test, () → Result<(i32, i32, i32)> count deltas
    let (dx, dy, dz) = gyro.self_test().expect("self_test");
    println!("self-test deltas: x={} y={} z={}", dx, dy, dz);

    // --- Drain the FIFO in circular mode ---
    // Let the FIFO fill for 100 ms, then read everything it holds.
    // Configure FIFO, (mode, watermark 0-32) → Result<bool>
    gyro.set_fifo(FXAS21002C_FIFO_CIRCULAR, 0).expect("set_fifo");
    std::thread::sleep(Duration::from_millis(100));
    // Read FIFO sample count, () → Result<u8>
    println!("FIFO holds {} samples", gyro.fifo_count().expect("fifo_count"));
    // Drain the FIFO, () → Result<Vec<(f32, f32, f32)>> rad/s
    println!("drained {} samples", gyro.read_fifo().expect("read_fifo").len());
    gyro.set_fifo(FXAS21002C_FIFO_OFF, 0).expect("set_fifo");
}
