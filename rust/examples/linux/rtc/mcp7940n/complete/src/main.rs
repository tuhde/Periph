use linux_embedded_hal::I2cdev;
use periph::chips::rtc::{
    Mcp7940nAlarm, Mcp7940nAlarmMatch, Mcp7940nDateTime, Mcp7940nFull, Mcp7940nSquareWave,
    MCP7940N_SOURCE_ALARM0, MCP7940N_SOURCE_ALARM1,
};

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut rtc = Mcp7940nFull::new(dev, 0x6F).expect("init MCP7940N"); // Create MCP7940N Full driver, (i2c, addr=0x6F)
                                                                // reads RTCSEC/RTCWKDAY; no writes

    let failed = rtc.power_failed().expect("power_failed");     // Read PWRFAIL, () → bool
    let (down, up) = rtc.read_power_fail_times().expect("stamps"); // Read time-stamps, () → (PowerFailTime, PowerFailTime)
                                                                // month, day, hour, minute; zero when PWRFAIL is clear
    rtc.clear_power_fail().expect("clear_power_fail");          // PWRFAIL = 0, () → ()
                                                                // also resets the time-stamps

    let start = Mcp7940nDateTime { year: 2027, month: 1, day: 1, weekday: 5, hour: 12, minute: 0, second: 0 };
    rtc.set_datetime(start).expect("set_datetime");             // Write date/time, (DateTime) → ()
                                                                // 24-hour mode, ST = 1; weekday 0 = Sunday; clears PWRFAIL
    let dt = rtc.get_datetime().expect("get_datetime");         // Read date/time, () → DateTime
    let leap = rtc.is_leap_year().expect("leap");               // Read LPYR, () → bool

    rtc.enable_battery(true).expect("battery");                 // VBATEN, (on) → ()
                                                                // without it the clock stops when VCC fails
    rtc.stop_oscillator().expect("stop");                       // ST = 0, () → ()
    rtc.start_oscillator().expect("start");                     // ST = 1, () → ()
    let running = rtc.oscillator_running().expect("oscrun");    // Read OSCRUN, () → bool

    rtc.set_alarm(0, Mcp7940nAlarm {                            // Program alarm, (index, Alarm) → ()
        second: 30, minute: 0, hour: 12, weekday: 5, date: 1, month: 1,
        matching: Mcp7940nAlarmMatch::All, active_high: false,  // clears ALMxIF and sets ALMxEN; matching selects the compared fields
    }).expect("set_alarm");
    rtc.set_alarm(1, Mcp7940nAlarm {
        second: 0, minute: 15, hour: 0, weekday: 0, date: 1, month: 1,
        matching: Mcp7940nAlarmMatch::Minutes, active_high: true, // ALMPOL is shared by both alarms
    }).expect("set_alarm");
    let alarm0 = rtc.get_alarm(0).expect("get_alarm");          // Decode alarm, (index) → AlarmStatus
    let flag = rtc.alarm_flag(0).expect("alarm_flag");          // Read ALMxIF, (index) → bool
    rtc.clear_alarm_flag(0).expect("clear_alarm_flag");         // ALMxIF = 0, (index) → ()
    rtc.disable_alarm(1).expect("disable_alarm");               // ALMxEN = 0, (index) → ()

    rtc.set_square_wave(Some(Mcp7940nSquareWave::Hz1)).expect("sqw"); // MFP square wave, (Option<SquareWave>) → ()
                                                                // clears both alarm enables; Hz64 = coarse-trim output
    rtc.set_square_wave(None).expect("sqw off");                // SQWEN = 0
    rtc.disable_alarm(0).expect("disable_alarm");
    rtc.set_output(true).expect("output");                      // MFP general-purpose output, (level) → ()
                                                                // only with SQWEN = 0 and both alarms off

    rtc.set_trim(10.0, false).expect("set_trim");               // Digital trim, (ppm, coarse) → ()
                                                                // ≈ 1.017 ppm per step, ±129 ppm; positive = add clocks
    let trim = rtc.get_trim().expect("get_trim");               // Read trim, () → f32 ppm
    rtc.use_external_clock(false).expect("extosc");             // EXTOSC, (on) → ()

    rtc.write_sram(0, b"Periph").expect("write_sram");          // Write SRAM, (address: 0..63, &[u8]) → ()
    let mut sram = [0u8; 6];
    rtc.read_sram(0, &mut sram).expect("read_sram");            // Read SRAM, (address, &mut [u8]) → ()

    let both = MCP7940N_SOURCE_ALARM0 | MCP7940N_SOURCE_ALARM1;
    rtc.enable_interrupt(both).expect("enable_interrupt");      // ALMxEN = 1, SQWEN = 0, (source) → ()
                                                                // Rust has no callback API: poll the flags
    let flags = rtc.poll_interrupt().expect("poll");            // Read and clear alarm flags, () → u8
    rtc.disable_interrupt(both).expect("disable_interrupt");    // ALMxEN = 0, (source) → ()

    println!("power failed {} down {:?} up {:?}", failed, down, up);
    println!("datetime {:?} leap {} running {} alarm0 {:?} flag {}", dt, leap, running, alarm0, flag);
    println!("trim {:.2} ppm sram {:?} flags 0x{:02X}", trim, core::str::from_utf8(&sram), flags);
}
