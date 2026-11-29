use linux_embedded_hal::I2cdev;
use periph::chips::rtc::{Ds1371DateTime, Ds1371Full, Ds1371SquareWave, DS1371_SOURCE_ALARM};

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut rtc = Ds1371Full::new(dev, 0x68).expect("init DS1371");         // Create DS1371 Full driver, (i2c, addr=0x68)

    rtc.set_seconds(1_798_761_600).expect("set_seconds");                   // Write 32-bit counter, (seconds) → ()
                                                                             // one 4-byte write; resets the divider chain and clears OSF
    let seconds = rtc.get_seconds().expect("get_seconds");                  // Read 32-bit counter, () → u32 s
    let target = Ds1371DateTime { year: 2027, month: 1, day: 1, weekday: 5, hour: 12, minute: 0, second: 0 };
    rtc.set_datetime(target).expect("set_datetime");                        // Write UTC date/time, (DateTime) → Result<(), Ds1371Error>
                                                                             // converted to Unix seconds; weekday is only range-checked
    let dt = rtc.get_datetime().expect("get_datetime");                     // Read UTC date/time, () → DateTime

    let stopped = rtc.oscillator_stopped().expect("oscillator_stopped");    // Read oscillator stop flag, () → bool
    rtc.clear_oscillator_flag().expect("clear_oscillator_flag");            // Clear OSF, () → ()
    rtc.stop_oscillator().expect("stop_oscillator");                        // Stop oscillator (EOSC = 1), () → ()
                                                                             // low-power standby; the counter halts and OSF is set
    rtc.start_oscillator().expect("start_oscillator");                      // Start oscillator (EOSC = 0), () → ()
    let control = rtc.get_control().expect("get_control");                  // Read CONTROL, () → u8

    rtc.set_square_wave(Some(Ds1371SquareWave::Hz1)).expect("square wave"); // Square wave on SQW/INT, (Option<SquareWave>) → ()
                                                                             // INTCN = 0; None selects interrupt mode with AIE = 0 (pin idle)

    rtc.disable_alarm().expect("disable_alarm");                            // Disable counter (WACE = AIE = 0), () → ()
    rtc.write_ram(&[0x12, 0x34, 0x56]).expect("write_ram");                 // Write the 3 counter bytes as RAM, (&[u8; 3]) → ()
    let ram = rtc.read_ram().expect("read_ram");                            // Read the 3 counter bytes as RAM, () → [u8; 3]

    rtc.set_alarm(5, true).expect("set_alarm");                             // Periodic alarm, (seconds: 1..16777215, enable_interrupt) → Result<(), Ds1371Error>
                                                                             // AF is set every 5 s; SQW/INT low until AF is cleared
    let flag = rtc.alarm_flag().expect("alarm_flag");                       // Read AF, () → bool
    rtc.clear_alarm_flag().expect("clear_alarm_flag");                      // Clear AF, () → ()

    rtc.set_watchdog(2048).expect("set_watchdog");                          // Arm watchdog, (ticks: 1..16777215) → Result<(), Ds1371Error>
                                                                             // timeout = ticks / 4096 s = 0.5 s; WDS must be low
    rtc.feed_watchdog().expect("feed_watchdog");                            // Reload watchdog, () → ()
    let ticks = rtc.get_watchdog().expect("get_watchdog");                  // Read counter seed, () → u32
                                                                             // reading the counter also reloads the watchdog

    rtc.enable_interrupt(DS1371_SOURCE_ALARM).expect("enable_interrupt");   // Alarm/watchdog mode + INTCN/AIE/WACE, (source) → Result<(), Ds1371Error>
                                                                             // Rust has no callback subscription; poll instead
    let status = rtc.poll_interrupt().expect("poll_interrupt");             // Read STATUS and clear AF, () → u8
    rtc.disable_interrupt(DS1371_SOURCE_ALARM).expect("disable_interrupt"); // Clear AIE, WACE and INTCN, (source) → Result<(), Ds1371Error>

    println!("seconds {} datetime {:?} osf {} control 0x{:02X}", seconds, dt, stopped, control);
    println!("ram {:02X?} af {} watchdog {} status 0x{:02X}", ram, flag, ticks, status);
}
