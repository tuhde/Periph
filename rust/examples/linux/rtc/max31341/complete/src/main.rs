use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::rtc::{
    Max31341Alarm, Max31341DateTime, Max31341Full, Max31341SquareWave, Max31341Threshold, Max31341TimerFrequency,
    MAX31341_SOURCE_ALARM1, MAX31341_SOURCE_TIMER,
};

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut rtc = Max31341Full::new(dev, Delay, 0x69).expect("init MAX31341"); // Create MAX31341 Full driver, (i2c, delay, addr=0x69)
                                                                               // checks REVID, leaves reset and starts the oscillator if needed

    let start = Max31341DateTime { year: 2027, month: 1, day: 1, weekday: 5, hour: 12, minute: 0, second: 0 };
    rtc.set_datetime(start).expect("set_datetime");             // Write date/time, (DateTime) → ()
                                                                // one burst, then Set_RTC pulse (10 ms); runs one second later
    let dt = rtc.get_datetime().expect("get_datetime");         // Read date/time, () → DateTime
    let rev = rtc.revision().expect("revision");                // Read REVID, () → u8

    let stopped = rtc.oscillator_stopped().expect("osf");       // Read and consume OSF, () → bool
                                                                // Int_status_reg clears on read; other flags are kept
    rtc.stop_oscillator().expect("stop");                       // OSCONZ = 1, () → ()
    rtc.start_oscillator().expect("start");                     // OSCONZ = 0, () → ()
    rtc.soft_reset().expect("soft_reset");                      // SWRSTN 0 → 1, () → ()

    rtc.set_alarm(1, Max31341Alarm { second: Some(30), minute: Some(0), hour: Some(12), day: None, date: None })
        .expect("set_alarm");                                   // Program alarm, (index, Alarm) → ()
                                                                // None fields are masked; also sets A1IE/A2IE
    rtc.set_alarm(2, Max31341Alarm { second: None, minute: Some(0), hour: Some(7), day: Some(1), date: None })
        .expect("set_alarm");                                   // Alarm 2 has no seconds; day = weekday match, date = day of month
    let alarm1 = rtc.get_alarm(1).expect("get_alarm");          // Decode alarm, (index) → Alarm
    let flag = rtc.alarm_flag(1).expect("alarm_flag");          // Read and consume A1F/A2F, (index) → bool
    rtc.disable_alarm(2).expect("disable_alarm");               // A2IE = 0, (index) → ()
    let flags = rtc.clear_flags().expect("clear_flags");        // Read all flags and drop them, () → u8

    rtc.set_timer(32, Max31341TimerFrequency::Hz16, true).expect("set_timer"); // Countdown, (count: 1..255, TimerFrequency, repeat) → ()
                                                                // TIF every 32 / 16 Hz = 2 s
    rtc.pause_timer().expect("pause");                          // TPAUSE = 1, () → ()
    let count = rtc.read_timer().expect("read_timer");          // Read Timer_Count, () → u8
    rtc.resume_timer().expect("resume");                        // TPAUSE = 0, () → ()
    rtc.stop_timer().expect("stop_timer");                      // TE = 0, () → ()

    rtc.set_square_wave(Some(Max31341SquareWave::Hz1)).expect("sqw"); // Square wave on INTB/CLKOUT, (Option<SquareWave>) → ()
                                                                // None = INTCN 1 (INTB carries interrupts)
    rtc.set_external_clock(None).expect("ext clock");           // Sync input on INTA/CLKIN, (Option<ExternalClock>) → ()
                                                                // None = internal oscillator

    rtc.set_comparator(Max31341Threshold::V2_0, false).expect("comparator"); // AIN comparator, (Threshold, rising) → ()
    rtc.set_power_management(None).expect("power");             // AIN = backup supply, (manual_backup: Option<bool>) → ()
                                                                // None = automatic switch-over; analog flag = power fail
    rtc.set_trickle_charger(None, false).expect("trickle");     // Trickle charger, (Option<TrickleResistor>, diode) → ()
                                                                // None = off; only enable with a rechargeable cell on AIN
    rtc.set_digital_interrupt_polarity(true).expect("eip1");    // D1 edge, (rising) → ()
    rtc.set_timeout(true).expect("timeout");                    // I²C bus timeout, (enabled) → ()

    rtc.enter_data_retention().expect("enter");                 // DATA_RETEN = 1, OSCONZ = 1, () → ()
                                                                // 5 nA; clock stops, RAM and registers are kept
    rtc.exit_data_retention().expect("exit");                   // DATA_RETEN = 0, OSCONZ = 0, () → ()

    rtc.write_ram(0, b"Periph").expect("write_ram");            // Write RAM, (address: 0..63, data) → ()
    let mut ram = [0u8; 6];
    rtc.read_ram(0, &mut ram).expect("read_ram");               // Read RAM, (address, &mut buf) → ()

    rtc.enable_interrupt(MAX31341_SOURCE_ALARM1 | MAX31341_SOURCE_TIMER).expect("enable"); // Int_en bits + INTCN = 1, (source) → ()
    let status = rtc.poll_interrupt().expect("poll");           // Read and clear flags, () → u8
                                                                // Rust has no callback API: poll in your own loop
    rtc.disable_interrupt(MAX31341_SOURCE_ALARM1 | MAX31341_SOURCE_TIMER).expect("disable"); // Clear Int_en bits, (source) → ()

    println!("{dt:?} revision {rev} osf {stopped} alarm1 {alarm1:?} flag {flag} flags 0x{flags:02X}");
    println!("timer {count} ram {:?} status 0x{status:02X}", core::str::from_utf8(&ram));
}
