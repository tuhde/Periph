//! PCF8563 — Real-time clock/calendar (NXP).
//!
//! Fixed I²C address `0x51`. Maintains seconds/minutes/hours/days/weekdays/
//! months/years in BCD registers (24-hour, 2000–2099) driven by a
//! 32.768 kHz crystal. Adds a minute/hour/day/weekday alarm, an 8-bit
//! countdown timer with four source clocks, a programmable `CLKOUT`
//! (separate pin from `INT`) and a voltage-low flag (`VL`) that marks lost
//! clock integrity. There is no battery switch-over circuit.
//!
//! [`Pcf8563Minimal::new`] reads the two control registers as a bus check
//! (no identity register) and writes nothing. The time registers are frozen
//! during an access, so the driver always transfers `0x02`–`0x08` as one
//! burst (it must finish within 1 s). `weekday` is `0`=Sunday … `6`=Saturday;
//! the chip does not derive it from the date. See `specs/rtc/pcf8563.md` for
//! the register map.
//!
//! ## Interrupts
//!
//! Rust exposes only [`Pcf8563Full::poll_interrupt`] (no callback
//! subscription — the caller wires it into an ISR or polling loop) plus
//! [`Pcf8563Full::enable_interrupt`] / [`Pcf8563Full::disable_interrupt`]
//! with the `SOURCE_*` constants.

use embedded_hal::i2c::I2c;

use crate::connection::register;

const REG_CONTROL_STATUS_1: u8 = 0x00;
const REG_CONTROL_STATUS_2: u8 = 0x01;
const REG_VL_SECONDS: u8 = 0x02;
const REG_CENTURY_MONTHS: u8 = 0x07;
const REG_MINUTE_ALARM: u8 = 0x09;
const REG_CLKOUT_CONTROL: u8 = 0x0D;
const REG_TIMER_CONTROL: u8 = 0x0E;
const REG_TIMER: u8 = 0x0F;

const CS1_STOP: u8 = 0x20;
const CS1_TESTC: u8 = 0x08;

const CS2_TI_TP: u8 = 0x10;
const CS2_AF: u8 = 0x08;
const CS2_TF: u8 = 0x04;
const CS2_AIE: u8 = 0x02;
const CS2_TIE: u8 = 0x01;
const CS2_FLAGS: u8 = 0x0C; // AF|TF: write 0 clears, 1 keeps
const CS2_CONFIG: u8 = 0x13; // TI_TP|AIE|TIE

const VL: u8 = 0x80;
const CENTURY: u8 = 0x80;
const ALARM_AE: u8 = 0x80;
const CLKOUT_FE: u8 = 0x80;
const TIMER_TE: u8 = 0x80;
const TIMER_TD_1_60HZ: u8 = 0x03;

/// Fixed 7-bit I²C address.
pub const I2C_ADDRESS: u8 = 0x51;

/// Interrupt source: all enabled alarm fields matched (`AF`).
pub const SOURCE_ALARM: u8 = 0x08;
/// Interrupt source: countdown period ended (`TF`).
pub const SOURCE_TIMER: u8 = 0x04;

/// Error returned by the methods that validate their arguments.
#[derive(Debug, PartialEq, Eq)]
pub enum Pcf8563Error<E> {
    /// The underlying I²C transfer failed.
    Bus(E),
    /// An argument is out of range (year outside 2000–2099, timer value 0,
    /// unsupported CLKOUT frequency).
    InvalidArgument,
}

impl<E> From<E> for Pcf8563Error<E> {
    fn from(e: E) -> Self {
        Pcf8563Error::Bus(e)
    }
}

/// Calendar clock reading/target: BCD-decoded, 24-hour, Sunday=0 weekday.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct DateTime {
    /// Full year, `2000`-`2099`.
    pub year: u16,
    /// Month, `1`-`12`.
    pub month: u8,
    /// Day of month, `1`-`31`.
    pub day: u8,
    /// Day of week, `0`=Sunday … `6`=Saturday.
    pub weekday: u8,
    /// Hour, `0`-`23`.
    pub hour: u8,
    /// Minute, `0`-`59`.
    pub minute: u8,
    /// Second, `0`-`59`.
    pub second: u8,
}

/// Alarm configuration. A `None` field is disabled (ignored in the match);
/// the alarm fires when every enabled field matches (minute resolution).
#[derive(Clone, Copy, PartialEq, Eq, Debug, Default)]
pub struct Alarm {
    /// Minute, `0`-`59`.
    pub minute: Option<u8>,
    /// Hour, `0`-`23`.
    pub hour: Option<u8>,
    /// Day of month, `1`-`31`.
    pub day: Option<u8>,
    /// Day of week, `0`=Sunday … `6`=Saturday.
    pub weekday: Option<u8>,
}

/// Timer source clock (`TD` encoding).
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum SourceClock {
    /// 4.096 kHz — 244 µs … 62.256 ms.
    Hz4096,
    /// 64 Hz — 15.625 ms … 3.984 s.
    Hz64,
    /// 1 Hz — 1 s … 255 s.
    Hz1,
    /// 1/60 Hz — 1 min … 4 h 15 min.
    Hz1_60,
}

impl SourceClock {
    fn bits(self) -> u8 {
        match self {
            SourceClock::Hz4096 => 0x00,
            SourceClock::Hz64 => 0x01,
            SourceClock::Hz1 => 0x02,
            SourceClock::Hz1_60 => 0x03,
        }
    }
}

fn bcd_to_bin(b: u8) -> u8 {
    (b >> 4) * 10 + (b & 0x0F)
}

fn bin_to_bcd(v: u8) -> u8 {
    ((v / 10) << 4) | (v % 10)
}

/// PCF8563 minimal driver — calendar clock, no configuration required
/// beyond the connection.
pub struct Pcf8563Minimal<I2C> {
    i2c: I2C,
    addr: u8,
}

impl<I2C: I2c> Pcf8563Minimal<I2C> {
    /// Create a new `Pcf8563Minimal`: confirm the device answers (reads
    /// `Control_status_1`/`_2` — no identity register). Writes nothing.
    ///
    /// # Arguments
    /// * `i2c` — Configured I²C bus implementing [`embedded_hal::i2c::I2c`].
    /// * `addr` — 7-bit I²C address (fixed [`I2C_ADDRESS`]).
    pub fn new(mut i2c: I2C, addr: u8) -> Result<Self, I2C::Error> {
        let mut buf = [0u8; 2];
        register::read_register(&mut i2c, addr, REG_CONTROL_STATUS_1.into(), 1, &mut buf)?;
        Ok(Self { i2c, addr })
    }

    fn read_reg(&mut self, reg: u8) -> Result<u8, I2C::Error> {
        let mut buf = [0u8; 1];
        register::read_register(&mut self.i2c, self.addr, reg.into(), 1, &mut buf)?;
        Ok(buf[0])
    }

    fn write_reg(&mut self, reg: u8, value: u8) -> Result<(), I2C::Error> {
        register::write_register(&mut self.i2c, self.addr, reg.into(), 1, &[value])
    }

    /// Read the calendar clock (one 7-byte burst from `0x02`).
    ///
    /// # Returns
    /// The current [`DateTime`]; `year` is 2000–2099 (century bit ignored).
    pub fn get_datetime(&mut self) -> Result<DateTime, I2C::Error> {
        let mut buf = [0u8; 7];
        register::read_register(&mut self.i2c, self.addr, REG_VL_SECONDS.into(), 1, &mut buf)?;
        Ok(DateTime {
            second: bcd_to_bin(buf[0] & 0x7F),
            minute: bcd_to_bin(buf[1] & 0x7F),
            hour: bcd_to_bin(buf[2] & 0x3F),
            day: bcd_to_bin(buf[3] & 0x3F),
            weekday: buf[4] & 0x07,
            month: bcd_to_bin(buf[5] & 0x1F),
            year: 2000 + bcd_to_bin(buf[6]) as u16,
        })
    }

    /// Write the calendar clock in one transaction (`0x02`–`0x08`), with
    /// `VL`=0 (clock integrity guaranteed) and the century bit `C`=0.
    ///
    /// # Errors
    /// [`Pcf8563Error::InvalidArgument`] (nothing written) if `dt.year` is
    /// outside 2000–2099.
    pub fn set_datetime(&mut self, dt: DateTime) -> Result<(), Pcf8563Error<I2C::Error>> {
        if !(2000..=2099).contains(&dt.year) {
            return Err(Pcf8563Error::InvalidArgument);
        }
        let buf = [
            bin_to_bcd(dt.second) & 0x7F, // VL = 0
            bin_to_bcd(dt.minute) & 0x7F,
            bin_to_bcd(dt.hour) & 0x3F,
            bin_to_bcd(dt.day) & 0x3F,
            dt.weekday & 0x07,
            bin_to_bcd(dt.month) & 0x1F, // C = 0
            bin_to_bcd((dt.year - 2000) as u8),
        ];
        register::write_register(&mut self.i2c, self.addr, REG_VL_SECONDS.into(), 1, &buf)?;
        Ok(())
    }
}

/// PCF8563 full driver — extends [`Pcf8563Minimal`] with the voltage-low
/// flag, clock stop/start, the alarm, the countdown timer, programmable
/// `CLKOUT`, the century bit, the alarm/timer flags and the interrupt API.
pub struct Pcf8563Full<I2C> {
    inner: Pcf8563Minimal<I2C>,
}

impl<I2C: I2c> Pcf8563Full<I2C> {
    /// Create a new `Pcf8563Full` (same bus check as [`Pcf8563Minimal::new`]).
    ///
    /// # Arguments
    /// * `i2c` — Configured I²C bus implementing [`embedded_hal::i2c::I2c`].
    /// * `addr` — 7-bit I²C address (fixed [`I2C_ADDRESS`]).
    pub fn new(i2c: I2C, addr: u8) -> Result<Self, I2C::Error> {
        Ok(Self { inner: Pcf8563Minimal::new(i2c, addr)? })
    }

    /// Read the calendar clock — see [`Pcf8563Minimal::get_datetime`].
    pub fn get_datetime(&mut self) -> Result<DateTime, I2C::Error> {
        self.inner.get_datetime()
    }

    /// Write the calendar clock — see [`Pcf8563Minimal::set_datetime`].
    pub fn set_datetime(&mut self, dt: DateTime) -> Result<(), Pcf8563Error<I2C::Error>> {
        self.inner.set_datetime(dt)
    }

    fn update_control_1(&mut self, clear_mask: u8, set_bits: u8) -> Result<(), I2C::Error> {
        // Keep STOP and TESTC; TEST1 and the N bits are written 0.
        let reg = self.inner.read_reg(REG_CONTROL_STATUS_1)? & (CS1_STOP | CS1_TESTC);
        self.inner.write_reg(REG_CONTROL_STATUS_1, (reg & !clear_mask) | set_bits)
    }

    fn update_control_2(&mut self, clear_mask: u8, set_bits: u8, clear_flags: u8) -> Result<(), I2C::Error> {
        // AF and TF are written 1 (unchanged) unless listed in clear_flags.
        let reg = self.inner.read_reg(REG_CONTROL_STATUS_2)? & CS2_CONFIG;
        let value = (reg & !clear_mask) | set_bits;
        self.inner.write_reg(REG_CONTROL_STATUS_2, value | (CS2_FLAGS & !clear_flags))
    }

    /// Read the voltage-low flag.
    ///
    /// # Returns
    /// `true` if clock integrity is guaranteed (`VL`=0); `false` after
    /// power-up, a brown-out or an oscillator stop.
    pub fn clock_valid(&mut self) -> Result<bool, I2C::Error> {
        Ok(self.inner.read_reg(REG_VL_SECONDS)? & VL == 0)
    }

    /// Clear `VL` without changing the time (the seconds value is rewritten unchanged).
    pub fn clear_vl(&mut self) -> Result<(), I2C::Error> {
        let sec = self.inner.read_reg(REG_VL_SECONDS)?;
        self.inner.write_reg(REG_VL_SECONDS, sec & 0x7F)
    }

    /// Stop the RTC divider chain (`STOP`=1); `CLKOUT` at 32.768 kHz stays available.
    pub fn stop(&mut self) -> Result<(), I2C::Error> {
        self.update_control_1(0, CS1_STOP)
    }

    /// Release the RTC divider chain (`STOP`=0); the first increment follows
    /// within one 8.192 kHz cycle.
    pub fn start(&mut self) -> Result<(), I2C::Error> {
        self.update_control_1(CS1_STOP, 0)
    }

    /// Write the alarm registers (`0x09`–`0x0C`) and clear `AF`. `None`
    /// fields are disabled (`AE_x`=1).
    pub fn set_alarm(&mut self, alarm: Alarm) -> Result<(), I2C::Error> {
        let enc = |v: Option<u8>, mask: u8| v.map_or(ALARM_AE, |x| bin_to_bcd(x) & mask);
        let buf = [
            enc(alarm.minute, 0x7F),
            enc(alarm.hour, 0x3F),
            enc(alarm.day, 0x3F),
            alarm.weekday.map_or(ALARM_AE, |w| w & 0x07),
        ];
        register::write_register(&mut self.inner.i2c, self.inner.addr, REG_MINUTE_ALARM.into(), 1, &buf)?;
        self.update_control_2(0, 0, CS2_AF)
    }

    /// Decode the alarm registers (`0x09`–`0x0C`).
    ///
    /// # Returns
    /// The [`Alarm`]; disabled fields are `None`.
    pub fn get_alarm(&mut self) -> Result<Alarm, I2C::Error> {
        let mut buf = [0u8; 4];
        register::read_register(&mut self.inner.i2c, self.inner.addr, REG_MINUTE_ALARM.into(), 1, &mut buf)?;
        let bcd = |b: u8, mask: u8| if b & 0x80 != 0 { None } else { Some(bcd_to_bin(b & mask)) };
        Ok(Alarm {
            minute: bcd(buf[0], 0x7F),
            hour: bcd(buf[1], 0x3F),
            day: bcd(buf[2], 0x3F),
            weekday: if buf[3] & 0x80 != 0 { None } else { Some(buf[3] & 0x07) },
        })
    }

    /// Disable all four alarm fields (`AE_x`=1) and the alarm interrupt (`AIE`=0).
    pub fn disable_alarm(&mut self) -> Result<(), I2C::Error> {
        register::write_register(&mut self.inner.i2c, self.inner.addr, REG_MINUTE_ALARM.into(), 1, &[ALARM_AE; 4])?;
        self.update_control_2(CS2_AIE, 0, 0)
    }

    /// Configure and start the countdown timer: stops it, loads the value,
    /// then sets the source clock and `TE`. `TF` is set at the end of every
    /// period (value / source clock). Does not set `TIE` — use
    /// [`Self::enable_interrupt`] with [`SOURCE_TIMER`].
    ///
    /// # Arguments
    /// * `value` — Countdown value, 1–255.
    /// * `source_clock` — Timer tick frequency.
    /// * `pulsed` — `INT` pulses per period (`TI_TP`=1) instead of following `TF`.
    ///
    /// # Errors
    /// [`Pcf8563Error::InvalidArgument`] (nothing written) if `value` is 0.
    pub fn configure_timer(&mut self, value: u8, source_clock: SourceClock, pulsed: bool) -> Result<(), Pcf8563Error<I2C::Error>> {
        if value == 0 {
            return Err(Pcf8563Error::InvalidArgument);
        }
        let td = source_clock.bits();
        self.inner.write_reg(REG_TIMER_CONTROL, td)?;
        self.inner.write_reg(REG_TIMER, value)?;
        self.update_control_2(CS2_TI_TP, if pulsed { CS2_TI_TP } else { 0 }, 0)?;
        self.inner.write_reg(REG_TIMER_CONTROL, TIMER_TE | td)?;
        Ok(())
    }

    /// Stop the timer (`TE`=0) and select the 1/60 Hz source for power saving.
    pub fn disable_timer(&mut self) -> Result<(), I2C::Error> {
        self.inner.write_reg(REG_TIMER_CONTROL, TIMER_TD_1_60HZ)
    }

    /// Read the live countdown value (read until two consecutive reads agree).
    pub fn read_timer(&mut self) -> Result<u8, I2C::Error> {
        let mut prev = self.inner.read_reg(REG_TIMER)?;
        loop {
            let cur = self.inner.read_reg(REG_TIMER)?;
            if cur == prev {
                return Ok(cur);
            }
            prev = cur;
        }
    }

    /// Drive `CLKOUT`, or disable it.
    ///
    /// # Arguments
    /// * `frequency_hz` — `Some(32768 | 1024 | 32 | 1)`, or `None` to
    ///   disable `CLKOUT` (high impedance).
    ///
    /// # Errors
    /// [`Pcf8563Error::InvalidArgument`] (nothing written) for any other frequency.
    pub fn set_clock_output(&mut self, frequency_hz: Option<u32>) -> Result<(), Pcf8563Error<I2C::Error>> {
        let value = match frequency_hz {
            None => 0x00,
            Some(32768) => CLKOUT_FE,
            Some(1024) => CLKOUT_FE | 0x01,
            Some(32) => CLKOUT_FE | 0x02,
            Some(1) => CLKOUT_FE | 0x03,
            Some(_) => return Err(Pcf8563Error::InvalidArgument),
        };
        self.inner.write_reg(REG_CLKOUT_CONTROL, value)?;
        Ok(())
    }

    /// Write the century bit `C` (bit 7 of `Century_months`); the chip
    /// toggles it at the 99 → 00 rollover.
    ///
    /// # Arguments
    /// * `value` — 0 or 1 (any non-zero value sets it).
    pub fn set_century(&mut self, value: u8) -> Result<(), I2C::Error> {
        let reg = self.inner.read_reg(REG_CENTURY_MONTHS)? & 0x1F;
        self.inner.write_reg(REG_CENTURY_MONTHS, reg | if value != 0 { CENTURY } else { 0 })
    }

    /// Read the alarm flag `AF`.
    pub fn alarm_flag(&mut self) -> Result<bool, I2C::Error> {
        Ok(self.inner.read_reg(REG_CONTROL_STATUS_2)? & CS2_AF != 0)
    }

    /// Read the timer flag `TF`.
    pub fn timer_flag(&mut self) -> Result<bool, I2C::Error> {
        Ok(self.inner.read_reg(REG_CONTROL_STATUS_2)? & CS2_TF != 0)
    }

    /// Clear `AF` (written 0; `TF` is written 1 and stays unchanged).
    pub fn clear_alarm_flag(&mut self) -> Result<(), I2C::Error> {
        self.update_control_2(0, 0, CS2_AF)
    }

    /// Clear `TF` (written 0; `AF` is written 1 and stays unchanged).
    pub fn clear_timer_flag(&mut self) -> Result<(), I2C::Error> {
        self.update_control_2(0, 0, CS2_TF)
    }

    /// Read `Control_status_2`, clear the reported `AF`/`TF` flags (`TI_TP`,
    /// `AIE` and `TIE` preserved) and return them.
    ///
    /// # Returns
    /// [`SOURCE_ALARM`] and/or [`SOURCE_TIMER`] (0 if none).
    pub fn poll_interrupt(&mut self) -> Result<u8, I2C::Error> {
        let reg = self.inner.read_reg(REG_CONTROL_STATUS_2)?;
        let flags = reg & CS2_FLAGS;
        if flags != 0 {
            // Write 0 only to the flags seen set, 1 to the other.
            self.inner.write_reg(REG_CONTROL_STATUS_2, (reg & CS2_CONFIG) | (CS2_FLAGS & !flags))?;
        }
        Ok(flags)
    }

    fn enable_bits(source: u8) -> u8 {
        (if source & SOURCE_ALARM != 0 { CS2_AIE } else { 0 }) | (if source & SOURCE_TIMER != 0 { CS2_TIE } else { 0 })
    }

    /// Enable one or more interrupt sources (`AIE` / `TIE`).
    ///
    /// # Arguments
    /// * `source` — Bitwise OR of [`SOURCE_ALARM`] and [`SOURCE_TIMER`].
    pub fn enable_interrupt(&mut self, source: u8) -> Result<(), I2C::Error> {
        self.update_control_2(0, Self::enable_bits(source), 0)
    }

    /// Disable one or more interrupt sources (`AIE` / `TIE`).
    ///
    /// # Arguments
    /// * `source` — Bitwise OR of [`SOURCE_ALARM`] and [`SOURCE_TIMER`].
    pub fn disable_interrupt(&mut self, source: u8) -> Result<(), I2C::Error> {
        self.update_control_2(Self::enable_bits(source), 0, 0)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use embedded_hal_mock::eh1::i2c::{Mock as I2cMock, Transaction as I2cTransaction};

    const ADDR: u8 = 0x51;

    fn rd(reg: u8, data: Vec<u8>) -> I2cTransaction {
        I2cTransaction::write_read(ADDR, vec![reg], data)
    }

    fn wr(data: Vec<u8>) -> I2cTransaction {
        I2cTransaction::write(ADDR, data)
    }

    fn init() -> Vec<I2cTransaction> {
        vec![rd(REG_CONTROL_STATUS_1, vec![0x08, 0x00])]
    }

    #[test]
    fn init_reads_only() {
        let t = init();
        let mut i2c = I2cMock::new(&t);
        Pcf8563Minimal::new(i2c.clone(), ADDR).expect("init");
        i2c.done();
    }

    #[test]
    fn minimal_datetime_single_burst() {
        let mut t = init();
        t.extend([
            wr(vec![REG_VL_SECONDS, 0x58, 0x59, 0x23, 0x31, 0x04, 0x12, 0x26]),
            // VL and C set in the registers are masked off.
            rd(REG_VL_SECONDS, vec![0xD8, 0x59, 0x23, 0x31, 0x04, 0x92, 0x26]),
        ]);
        let mut i2c = I2cMock::new(&t);
        let mut rtc = Pcf8563Minimal::new(i2c.clone(), ADDR).expect("init");
        let dt = DateTime { year: 2026, month: 12, day: 31, weekday: 4, hour: 23, minute: 59, second: 58 };
        rtc.set_datetime(dt).expect("set_datetime");
        assert_eq!(rtc.get_datetime().expect("get_datetime"), dt);
        i2c.done();
    }

    #[test]
    fn set_datetime_rejects_out_of_range_year() {
        let t = init();
        let mut i2c = I2cMock::new(&t);
        let mut rtc = Pcf8563Minimal::new(i2c.clone(), ADDR).expect("init");
        let mut dt = DateTime { year: 2100, month: 1, day: 1, weekday: 5, hour: 0, minute: 0, second: 0 };
        assert!(matches!(rtc.set_datetime(dt), Err(Pcf8563Error::InvalidArgument)));
        dt.year = 1999;
        assert!(matches!(rtc.set_datetime(dt), Err(Pcf8563Error::InvalidArgument)));
        i2c.done();
    }

    #[test]
    fn vl_and_stop() {
        let mut t = init();
        t.extend([
            rd(REG_VL_SECONDS, vec![0xD9]),
            rd(REG_VL_SECONDS, vec![0xD9]),
            wr(vec![REG_VL_SECONDS, 0x59]),
            rd(REG_VL_SECONDS, vec![0x59]),
            // stop: TEST1 cleared, TESTC kept.
            rd(REG_CONTROL_STATUS_1, vec![0x88]),
            wr(vec![REG_CONTROL_STATUS_1, 0x28]),
            rd(REG_CONTROL_STATUS_1, vec![0x28]),
            wr(vec![REG_CONTROL_STATUS_1, 0x08]),
        ]);
        let mut i2c = I2cMock::new(&t);
        let mut rtc = Pcf8563Full::new(i2c.clone(), ADDR).expect("init");
        assert!(!rtc.clock_valid().unwrap());
        rtc.clear_vl().unwrap();
        assert!(rtc.clock_valid().unwrap());
        rtc.stop().unwrap();
        rtc.start().unwrap();
        i2c.done();
    }

    #[test]
    fn alarm_roundtrip_and_disable() {
        let mut t = init();
        t.extend([
            wr(vec![REG_MINUTE_ALARM, 0x45, 0x80, 0x80, 0x06]),
            // AF cleared, TF kept, AIE kept.
            rd(REG_CONTROL_STATUS_2, vec![0x0E]),
            wr(vec![REG_CONTROL_STATUS_2, 0x06]),
            rd(REG_MINUTE_ALARM, vec![0x45, 0x80, 0x80, 0x06]),
            wr(vec![REG_MINUTE_ALARM, 0x80, 0x80, 0x80, 0x80]),
            rd(REG_CONTROL_STATUS_2, vec![0x02]),
            wr(vec![REG_CONTROL_STATUS_2, 0x0C]),
        ]);
        let mut i2c = I2cMock::new(&t);
        let mut rtc = Pcf8563Full::new(i2c.clone(), ADDR).expect("init");
        let alarm = Alarm { minute: Some(45), hour: None, day: None, weekday: Some(6) };
        rtc.set_alarm(alarm).unwrap();
        assert_eq!(rtc.get_alarm().unwrap(), alarm);
        rtc.disable_alarm().unwrap();
        i2c.done();
    }

    #[test]
    fn timer_configure_read_disable() {
        let mut t = init();
        t.extend([
            wr(vec![REG_TIMER_CONTROL, 0x02]),
            wr(vec![REG_TIMER, 30]),
            rd(REG_CONTROL_STATUS_2, vec![0x00]),
            wr(vec![REG_CONTROL_STATUS_2, 0x1C]),
            wr(vec![REG_TIMER_CONTROL, 0x82]),
            rd(REG_TIMER, vec![18]),
            rd(REG_TIMER, vec![17]),
            rd(REG_TIMER, vec![17]),
            wr(vec![REG_TIMER_CONTROL, 0x03]),
        ]);
        let mut i2c = I2cMock::new(&t);
        let mut rtc = Pcf8563Full::new(i2c.clone(), ADDR).expect("init");
        rtc.configure_timer(30, SourceClock::Hz1, true).unwrap();
        assert_eq!(rtc.read_timer().unwrap(), 17);
        rtc.disable_timer().unwrap();
        assert!(matches!(rtc.configure_timer(0, SourceClock::Hz1, false), Err(Pcf8563Error::InvalidArgument)));
        i2c.done();
    }

    #[test]
    fn clock_output_and_century() {
        let mut t = init();
        t.extend([
            wr(vec![REG_CLKOUT_CONTROL, 0x83]),
            wr(vec![REG_CLKOUT_CONTROL, 0x81]),
            wr(vec![REG_CLKOUT_CONTROL, 0x00]),
            rd(REG_CENTURY_MONTHS, vec![0x12]),
            wr(vec![REG_CENTURY_MONTHS, 0x92]),
        ]);
        let mut i2c = I2cMock::new(&t);
        let mut rtc = Pcf8563Full::new(i2c.clone(), ADDR).expect("init");
        rtc.set_clock_output(Some(1)).unwrap();
        rtc.set_clock_output(Some(1024)).unwrap();
        rtc.set_clock_output(None).unwrap();
        assert!(matches!(rtc.set_clock_output(Some(2048)), Err(Pcf8563Error::InvalidArgument)));
        rtc.set_century(1).unwrap();
        i2c.done();
    }

    #[test]
    fn flags_and_interrupts() {
        let mut t = init();
        t.extend([
            rd(REG_CONTROL_STATUS_2, vec![0x1F]),
            rd(REG_CONTROL_STATUS_2, vec![0x1F]),
            rd(REG_CONTROL_STATUS_2, vec![0x1F]),
            wr(vec![REG_CONTROL_STATUS_2, 0x17]),
            rd(REG_CONTROL_STATUS_2, vec![0x1F]),
            wr(vec![REG_CONTROL_STATUS_2, 0x1B]),
            // poll: AF set -> clear AF only, keep TI_TP/AIE/TIE.
            rd(REG_CONTROL_STATUS_2, vec![0x1B]),
            wr(vec![REG_CONTROL_STATUS_2, 0x17]),
            rd(REG_CONTROL_STATUS_2, vec![0x0C]),
            wr(vec![REG_CONTROL_STATUS_2, 0x00]),
            rd(REG_CONTROL_STATUS_2, vec![0x03]),
            // enable / disable.
            rd(REG_CONTROL_STATUS_2, vec![0x00]),
            wr(vec![REG_CONTROL_STATUS_2, 0x0F]),
            rd(REG_CONTROL_STATUS_2, vec![0x13]),
            wr(vec![REG_CONTROL_STATUS_2, 0x1D]),
        ]);
        let mut i2c = I2cMock::new(&t);
        let mut rtc = Pcf8563Full::new(i2c.clone(), ADDR).expect("init");
        assert!(rtc.alarm_flag().unwrap());
        assert!(rtc.timer_flag().unwrap());
        rtc.clear_alarm_flag().unwrap();
        rtc.clear_timer_flag().unwrap();
        assert_eq!(rtc.poll_interrupt().unwrap(), SOURCE_ALARM);
        assert_eq!(rtc.poll_interrupt().unwrap(), SOURCE_ALARM | SOURCE_TIMER);
        assert_eq!(rtc.poll_interrupt().unwrap(), 0);
        rtc.enable_interrupt(SOURCE_ALARM | SOURCE_TIMER).unwrap();
        rtc.disable_interrupt(SOURCE_ALARM).unwrap();
        i2c.done();
    }
}
