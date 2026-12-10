#![no_std]
#![no_main]

use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use embedded_hal::delay::DelayNs;
use esp_hal::delay::Delay;
use esp_hal::i2c::master::{Config, I2c};
use esp_println::println;
use periph::chips::imu::lsm6dsl::{Lsm6dslFull, SOURCE_DATA_READY_XL};

esp_app_desc!();

const ADDR: u8 = 0x6A;

#[esp_hal::main]
fn main() -> ! {
    let peripherals = esp_hal::init(esp_hal::Config::default());

    let i2c = I2c::new(peripherals.I2C0, Config::default())
        .unwrap()
        .with_sda(peripherals.GPIO1)
        .with_scl(peripherals.GPIO2);
    let mut delay = Delay::new();

    // Create LSM6DSL driver, (i2c, ADDR, delay) → Result
    let mut imu = Lsm6dslFull::new(i2c, ADDR, &mut delay).expect("init LSM6DSL");

    // Read 3-axis acceleration, () → Result<(f32, f32, f32)> m/s²
    // converts raw counts at 0.061 mg/LSB (±2 g)
    let (ax, ay, az) = imu.accel().expect("accel");
    // Read 3-axis angular rate, () → Result<(f32, f32, f32)> rad/s
    // converts raw counts at 8.75 mdps/LSB (±250 dps)
    let (gx, gy, gz) = imu.gyro().expect("gyro");
    // Read raw accel counts, () → Result<(i16, i16, i16)>
    // one 6-byte burst, signed 16-bit
    let (rax, ray, raz) = imu.accel_raw().expect("accel raw");
    // Read raw gyro counts, () → Result<(i16, i16, i16)>
    // one 6-byte burst, signed 16-bit
    let (rgx, rgy, rgz) = imu.gyro_raw().expect("gyro raw");
    // Read one coherent sample, () → Result<((f32, f32, f32), (f32, f32, f32), f32)> m/s², rad/s, °C
    // one 14-byte burst of registers 0x20…0x2D
    let (accel, gyro, temp) = imu.read_all().expect("read_all");
    // Read die temperature, () → Result<f32> °C
    // 25 + raw / 256
    let t = imu.temperature().expect("temperature");
    // Check for new data, () → Result<(bool, bool, bool)>
    // STATUS_REG XLDA / GDA / TDA
    let (xl_ready, g_ready, t_ready) = imu.data_ready().expect("data ready");

    // Configure accelerometer, (full_scale, odr, low_power) → Result
    // 0=±2, 1=±4, 2=±8, 3=±16 g; odr code 5 = 208 Hz
    imu.configure_accel(1, 5, false).expect("configure accel");
    // Configure gyroscope, (full_scale, odr, low_power) → Result
    // 0=±125, 1=±250, 2=±500, 3=±1000, 4=±2000 dps
    imu.configure_gyro(2, 5, false).expect("configure gyro");
    // Configure accel filters, (lpf1_odr_div4, analog_bw_400hz, lpf2, cutoff, high_pass, low_noise) → Result
    // LPF2 with HPCF 1 = ODR/100
    imu.configure_accel_filters(false, false, true, 1, false, false).expect("accel filters");
    // Configure gyro filters, (lpf1, bandwidth, high_pass, hp_cutoff) → Result
    // LPF1 with FTYPE 1
    imu.configure_gyro_filters(true, 1, false, 0).expect("gyro filters");
    // Set gyro sleep, (enabled) → Result
    // CTRL4_C.SLEEP
    imu.set_gyro_sleep(false).expect("gyro sleep");

    // Enable timestamp, (enabled, high_resolution) → Result
    // 6.4 ms per LSB
    imu.enable_timestamp(true, false).expect("enable timestamp");
    delay.delay_ms(200);
    // Read timestamp, () → Result<u32>
    // 24-bit counter
    let ts = imu.timestamp().expect("timestamp");
    // Reset timestamp, () → Result
    // writes 0xAA to TIMESTAMP2_REG
    imu.reset_timestamp().expect("reset timestamp");
    // Set accel offsets, (x, y, z) m/s² → Result
    // fine weight 2^-10 g per LSB
    imu.set_accel_offset(0.0, 0.0, 0.0).expect("accel offset");

    // Configure FIFO, (mode, odr, gyro_decimation, accel_decimation, watermark, stop_on_threshold, temperature) → Result
    // continuous mode, 104 Hz, watermark 60 words
    imu.configure_fifo(6, 4, 1, 1, 60, false, false).expect("configure fifo");
    delay.delay_ms(500);
    // Read FIFO flags, () → Result<u8>
    // raw FIFO_STATUS2 byte
    let fifo_flags = imu.fifo_status().expect("fifo status");
    // Read FIFO fill, () → Result<u16> words
    // DIFF_FIFO[10:0]
    let fifo_words = imu.fifo_count().expect("fifo count");
    // Read FIFO pattern, () → Result<u16>
    // index of the next word
    let pattern = imu.fifo_pattern().expect("fifo pattern");
    let mut fifo = [0u8; 96];
    // Drain the FIFO, (buf) → Result<usize> words
    // one word per transaction
    let got = imu.read_fifo(&mut fifo).expect("read fifo");
    // Reset the FIFO, () → Result
    // bypass, then the configured mode
    imu.reset_fifo().expect("reset fifo");
    // Back to bypass, (mode, …) → Result
    // FIFO off
    imu.configure_fifo(0, 4, 1, 1, 0, false, false).expect("bypass");

    // Configure wake-up, (threshold_g, duration, slope_filter) → Result
    // threshold resolution full scale / 64
    imu.configure_wake_up(0.5, 0, true).expect("wake-up");
    // Configure free fall, (threshold_mg, duration) → Result
    // nearest of 156…500 mg
    imu.configure_free_fall(312, 3).expect("free fall");
    // Configure tap, (threshold_g, axes, shock, quiet, duration, double_tap) → Result
    // single and double tap on all axes
    imu.configure_tap(1.0, 0b111, 2, 2, 3, true).expect("tap");
    // Read tap event, () → Result<(u8, u8, bool)>
    // TAP_SRC
    let (taps, axes, negative) = imu.tap_status().expect("tap status");
    // Configure orientation, (threshold_deg, four_d) → Result
    // 6D at 80 degrees
    imu.configure_orientation(80, false).expect("orientation");
    // Read orientation, () → Result<u8>
    // raw D6D_SRC
    let orient = imu.orientation().expect("orientation read");
    // Configure inactivity, (mode, sleep_duration) → Result
    // accelerometer to 12.5 Hz when inactive
    imu.configure_inactivity(1, 1).expect("inactivity");
    // Enable basic interrupts, (enabled) → Result
    // TAP_CFG.INTERRUPTS_ENABLE
    imu.enable_basic_interrupts(true).expect("basic interrupts");

    // Configure pedometer, (threshold, use_4g, debounce_time, debounce_steps, delay) → Result
    // bank A, sensors powered down meanwhile
    imu.configure_pedometer(16, false, 13, 6, &mut delay).expect("pedometer");
    // Enable pedometer, (enabled) → Result
    // CTRL10_C PEDO_EN + FUNC_EN
    imu.enable_pedometer(true).expect("enable pedometer");
    // Read step count, () → Result<u16>
    // 16-bit counter
    let steps = imu.step_count().expect("step count");
    // Reset step count, () → Result
    // pulses PEDO_RST_STEP
    imu.reset_step_count().expect("reset step count");
    // Enable tilt detection, (enabled) → Result
    // CTRL10_C TILT_EN
    imu.enable_tilt(true).expect("enable tilt");
    // Configure significant motion, (threshold, delay) → Result
    // bank A SM_THS
    imu.configure_significant_motion(6, &mut delay).expect("significant motion");
    // Enable significant motion, (enabled) → Result
    // CTRL10_C SIGN_MOTION_EN
    imu.enable_significant_motion(true).expect("enable significant motion");
    imu.enable_pedometer(false).expect("disable pedometer");
    imu.enable_tilt(false).expect("disable tilt");
    imu.enable_significant_motion(false).expect("disable significant motion");

    // Configure interrupt pads, (active_low, open_drain, latched, pulsed_data_ready, all_on_int1) → Result
    // active-high push-pull
    imu.configure_interrupt_pins(false, false, false, false, false).expect("interrupt pins");
    // Route a source, (source, pin) → Result
    // accelerometer data ready on INT1
    imu.enable_interrupt(SOURCE_DATA_READY_XL, 1).expect("enable interrupt");
    // Poll interrupt status, () → Result<u16>
    // SOURCE_* bit layout
    let status = imu.poll_interrupt().expect("poll interrupt");
    // Remove a source, (source, pin) → Result
    // clears the routing bit
    imu.disable_interrupt(SOURCE_DATA_READY_XL, 1).expect("disable interrupt");

    // Run accel self-test, (delay) → Result<(bool, [f32; 3])> m/s²
    // keep the device still
    let (accel_ok, accel_delta) = imu.self_test_accel(&mut delay).expect("accel self-test");
    // Run gyro self-test, (delay) → Result<(bool, [f32; 3])> rad/s
    // keep the device still
    let (gyro_ok, gyro_delta) = imu.self_test_gyro(&mut delay).expect("gyro self-test");
    // Soft reset, (delay) → Result
    // run init again by creating a new driver
    imu.reset(&mut delay).expect("reset");
    println!("{:?} {:?} {:?} {} {} {} {} {} {}", accel, gyro, temp, t, ts, xl_ready, ax + ay + az, gx + gy + gz, got);
    println!("{} {} {} {} {} {} {} {} {} {} {} {} {} {} {:?} {:?}", rax + ray + raz, rgx + rgy + rgz, fifo_flags, fifo_words, pattern, taps, axes, negative, steps, g_ready, t_ready, orient, status, accel_ok && gyro_ok, accel_delta, gyro_delta);
    println!("Complete example done");

    loop {
        delay.delay_ms(1000);
    }
}
