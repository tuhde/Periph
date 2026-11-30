//! MAX31341 — low-current I²C real-time clock with power management (Maxim / Analog Devices).
//!
//! Fixed I²C address `0x69`. A BCD calendar clock (24-hour only, century bit, years 2000–2199)
//! with two time-of-day alarms, an 8-bit countdown timer, 64 bytes of RAM, a square-wave output
//! on `INTB/CLKOUT`, an external-clock input on `INTA/CLKIN`, an analog comparator /
//! backup-battery input (`AIN`) with trickle charger, a digital interrupt input (`D1`) and a
//! 5 nA data-retention mode.
//!
//! The chip powers up with its digital block in reset and the oscillator off.
//! [`Max31341Minimal::new`] checks `RevID_reg` (upper nibble `0x1`), then writes `SWRSTN` = 1 /
//! `OSCONZ` = 0 only if the chip is still in that state (a running clock is never reset) and keeps
//! `Rd_RTC` = 1. A new time is loaded by a 0 → 1 pulse of `Set_RTC` (10 ms), which
//! [`Max31341Minimal::set_datetime`] performs.
//!
//! `weekday` is `1`=Monday … `7`=Sunday (the chip's Day register has no fixed meaning).
//! See `specs/rtc/max31341.md`.
//!
//! ## Interrupts
//!
//! `Int_status_reg` clears all flags on a read. [`Max31341Full`] keeps flags it has read but not
//! yet reported, so [`Max31341Full::oscillator_stopped`], [`Max31341Full::alarm_flag`] and
//! [`Max31341Full::poll_interrupt`] never lose a flag to one another. Rust exposes only the
//! polled API (no callback subscription — polling is always caller-managed in this crate's
//! `no_std` Rust drivers) plus [`Max31341Full::enable_interrupt`] /
//! [`Max31341Full::disable_interrupt`] with the `SOURCE_*` constants.

use embedded_hal::delay::DelayNs;
use embedded_hal::i2c::I2c;

use crate::connection::register;

const REVID: u8 = 0x1;

const REG_CONFIG1: u8 = 0x00;
const REG_CONFIG2: u8 = 0x01;
const REG_INT_POLARITY: u8 = 0x02;
const REG_TIMER_CONFIG: u8 = 0x03;
const REG_INT_EN: u8 = 0x04;
const REG_INT_STATUS: u8 = 0x05;
const REG_SECONDS: u8 = 0x06;
const REG_ALM1_SEC: u8 = 0x0D;
const REG_ALM2_MIN: u8 = 0x11;
const REG_TIMER_COUNT: u8 = 0x14;
const REG_TIMER_INIT: u8 = 0x15;
const REG_RAM: u8 = 0x16;
const REG_PWR_MGMT: u8 = 0x56;
const REG_TRICKLE: u8 = 0x57;
const REG_CLOCK_SYNC: u8 = 0x58;
const REG_REVID: u8 = 0x59;

const CFG1_ECLK: u8 = 0x80;
const CFG1_INTCN: u8 = 0x40;
const CFG1_CLKSEL: u8 = 0x30;
const CFG1_OSCONZ: u8 = 0x08;
const CFG1_RS: u8 = 0x06;
const CFG1_SWRSTN: u8 = 0x01;

const CFG2_DATA_RETEN: u8 = 0x40;
const CFG2_BREF: u8 = 0x30;
const CFG2_I2C_TIMEOUT: u8 = 0x08;
const CFG2_RD_RTC: u8 = 0x04;
const CFG2_SET_RTC: u8 = 0x02;

const POL_AIP: u8 = 0x40;
const POL_EIP1: u8 = 0x20;

const TMR_TPAUSE: u8 = 0x20;
const TMR_TE: u8 = 0x10;
const TMR_TRPT: u8 = 0x04;

const SYNC_EXT_1HZ: u8 = 0x00;
const SYNC_EXT_FAST: u8 = 0x01;
const SYNC_INTERNAL: u8 = 0x02;

const TRICKLE_DIODE: u8 = 0x04;
const SOURCE_MASK: u8 = 0x37;
const SET_RTC_MS: u32 = 10;

/// Fixed 7-bit I²C address.
pub const I2C_ADDRESS: u8 = 0x69;
/// Interrupt source: alarm 1 match.
pub const SOURCE_ALARM1: u8 = 0x01;
/// Interrupt source: alarm 2 match.
pub const SOURCE_ALARM2: u8 = 0x02;
/// Interrupt source: countdown timer reached zero.
pub const SOURCE_TIMER: u8 = 0x04;
/// Interrupt source: edge on `D1`.
pub const SOURCE_DIGITAL: u8 = 0x10;
/// Interrupt source: `AIN` crossed the threshold (power-fail flag in power-management mode).
pub const SOURCE_ANALOG: u8 = 0x20;
/// Status bit 7 — external clock out of range.
pub const STATUS_LOSS_OF_SIGNAL: u8 = 0x80;
/// Status bit 6 — oscillator stopped.
pub const STATUS_OSC_STOP: u8 = 0x40;
/// Size of the RAM in bytes.
pub const RAM_SIZE: usize = 64;

/// Driver error.
#[derive(Debug, PartialEq, Eq)]
pub enum Max31341Error<E> {
    /// I²C bus error.
    Bus(E),
    /// An argument was out of range; nothing was written.
    InvalidArgument,
    /// `RevID_reg` did not report revision `0x1` (the value found is attached).
    WrongRevision(u8),
}

impl<E> From<E> for Max31341Error<E> {
    fn from(e: E) -> Self {
        Max31341Error::Bus(e)
    }
}

/// Calendar value. `weekday` is 1=Monday..7=Sunday; `hour` is 0–23; `year` is 2000–2199.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct DateTime {
    /// Full year, 2000–2199.
    pub year: u16,
    /// 1–12.
    pub month: u8,
    /// Day of month, 1–31.
    pub day: u8,
    /// 1=Monday..7=Sunday.
    pub weekday: u8,
    /// 0–23.
    pub hour: u8,
    /// 0–59.
    pub minute: u8,
    /// 0–59.
    pub second: u8,
}

/// Alarm fields; `None` masks a field. `day` (weekday 1–7) and `date` (1–31) are exclusive;
/// alarm 2 has no `second`.
#[derive(Clone, Copy, PartialEq, Eq, Debug, Default)]
pub struct Alarm {
    /// 0–59 (alarm 1 only).
    pub second: Option<u8>,
    /// 0–59.
    pub minute: Option<u8>,
    /// 0–23.
    pub hour: Option<u8>,
    /// Day of week 1–7 (`DY_DT` = 1).
    pub day: Option<u8>,
    /// Day of month 1–31 (`DY_DT` = 0).
    pub date: Option<u8>,
}

/// Square-wave frequency on `INTB/CLKOUT` (`RS`).
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum SquareWave {
    /// 1 Hz.
    Hz1 = 0x00,
    /// 4.096 kHz.
    Hz4096 = 0x02,
    /// 8.192 kHz.
    Hz8192 = 0x04,
    /// 32.768 kHz (power-up default).
    Hz32768 = 0x06,
}

/// Reference frequency on `INTA/CLKIN` (`CLKSEL`).
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum ExternalClock {
    /// 1 Hz (e.g. GPS 1PPS); sync delay < 1 s.
    Hz1 = 0x00,
    /// 50 Hz mains.
    Hz50 = 0x10,
    /// 60 Hz mains.
    Hz60 = 0x20,
    /// 32.768 kHz.
    Hz32768 = 0x30,
}

/// Countdown-timer clock (`TFS`).
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum TimerFrequency {
    /// 1024 Hz.
    Hz1024 = 0x00,
    /// 256 Hz.
    Hz256 = 0x01,
    /// 64 Hz.
    Hz64 = 0x02,
    /// 16 Hz.
    Hz16 = 0x03,
}

/// Analog comparator threshold on `AIN` (`BREF`).
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Threshold {
    /// 1.3 V.
    V1_3 = 0x00,
    /// 1.7 V.
    V1_7 = 0x10,
    /// 2.0 V.
    V2_0 = 0x20,
    /// 2.2 V.
    V2_2 = 0x30,
}

/// Trickle-charger series resistor (`D_TRICKLE`).
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum TrickleResistor {
    /// 3 kΩ.
    K3 = 0x08,
    /// 6 kΩ.
    K6 = 0x0A,
    /// 11 kΩ.
    K11 = 0x0B,
}

fn bcd_to_int(b: u8) -> u8 {
    (b >> 4) * 10 + (b & 0x0F)
}

fn int_to_bcd(v: u8) -> u8 {
    ((v / 10) << 4) | (v % 10)
}

fn in_range(v: Option<u8>, low: u8, high: u8) -> bool {
    match v {
        None => true,
        Some(x) => (low..=high).contains(&x),
    }
}

/// MAX31341 real-time clock — minimal interface: read and set the calendar.
pub struct Max31341Minimal<I2C, D> {
    i2c: I2C,
    delay: D,
    addr: u8,
}

impl<I2C: I2c, D: DelayNs> Max31341Minimal<I2C, D> {
    /// Check the revision and start the chip if it is still in its power-up state.
    ///
    /// # Arguments
    /// * `i2c` — I²C bus.
    /// * `delay` — Delay provider for the 10 ms `Set_RTC` pulse.
    /// * `addr` — 7-bit address, [`I2C_ADDRESS`].
    ///
    /// # Errors
    /// [`Max31341Error::WrongRevision`] if `REVID` is not `0x1`; [`Max31341Error::Bus`] on a bus error.
    pub fn new(i2c: I2C, delay: D, addr: u8) -> Result<Self, Max31341Error<I2C::Error>> {
        let mut chip = Self { i2c, delay, addr };
        let revid = chip.read_reg(REG_REVID)? >> 4;
        if revid != REVID {
            return Err(Max31341Error::WrongRevision(revid));
        }
        let cfg1 = chip.read_reg(REG_CONFIG1)?;
        if cfg1 & CFG1_SWRSTN == 0 || cfg1 & CFG1_OSCONZ != 0 {
            chip.write_reg(REG_CONFIG1, (cfg1 | CFG1_SWRSTN) & !CFG1_OSCONZ)?;
        }
        let cfg2 = chip.read_reg(REG_CONFIG2)?;
        if cfg2 & CFG2_RD_RTC == 0 {
            chip.write_reg(REG_CONFIG2, cfg2 | CFG2_RD_RTC)?;
        }
        Ok(chip)
    }

    fn read_regs(&mut self, reg: u8, buf: &mut [u8]) -> Result<(), I2C::Error> {
        register::read_register(&mut self.i2c, self.addr, reg.into(), 1, buf)
    }

    fn write_regs(&mut self, reg: u8, data: &[u8]) -> Result<(), I2C::Error> {
        register::write_register(&mut self.i2c, self.addr, reg.into(), 1, data)
    }

    fn read_reg(&mut self, reg: u8) -> Result<u8, I2C::Error> {
        let mut buf = [0u8; 1];
        self.read_regs(reg, &mut buf)?;
        Ok(buf[0])
    }

    fn write_reg(&mut self, reg: u8, value: u8) -> Result<(), I2C::Error> {
        self.write_regs(reg, &[value])
    }

    fn update_reg(&mut self, reg: u8, clear: u8, set: u8) -> Result<(), I2C::Error> {
        let v = self.read_reg(reg)?;
        self.write_reg(reg, (v & !clear) | set)
    }

    /// Read the running clock in one burst (`0x06`–`0x0C`); the century bit adds 100 years.
    ///
    /// # Errors
    /// Bus error.
    pub fn get_datetime(&mut self) -> Result<DateTime, I2C::Error> {
        let mut b = [0u8; 7];
        self.read_regs(REG_SECONDS, &mut b)?;
        Ok(DateTime {
            year: 2000 + u16::from(bcd_to_int(b[6])) + if b[5] & 0x80 != 0 { 100 } else { 0 },
            month: bcd_to_int(b[5] & 0x1F),
            day: bcd_to_int(b[4] & 0x3F),
            weekday: b[3] & 0x07,
            hour: bcd_to_int(b[2] & 0x3F),
            minute: bcd_to_int(b[1] & 0x7F),
            second: bcd_to_int(b[0] & 0x7F),
        })
    }

    /// Write the time registers in one transaction and load them into the clock by pulsing
    /// `Set_RTC` (1, wait 10 ms, 0). The new time starts counting one second later.
    ///
    /// # Errors
    /// [`Max31341Error::InvalidArgument`] (nothing written) if a field is out of range
    /// (year 2000–2199, day 1–31, weekday 1–7); bus error.
    pub fn set_datetime(&mut self, dt: DateTime) -> Result<(), Max31341Error<I2C::Error>> {
        if !(2000..=2199).contains(&dt.year)
            || !(1..=12).contains(&dt.month)
            || !(1..=31).contains(&dt.day)
            || !(1..=7).contains(&dt.weekday)
            || dt.hour > 23
            || dt.minute > 59
            || dt.second > 59
        {
            return Err(Max31341Error::InvalidArgument);
        }
        let century = if dt.year >= 2100 { 0x80 } else { 0x00 };
        let b = [
            int_to_bcd(dt.second),
            int_to_bcd(dt.minute),
            int_to_bcd(dt.hour),
            dt.weekday,
            int_to_bcd(dt.day),
            century | int_to_bcd(dt.month),
            int_to_bcd((dt.year % 100) as u8),
        ];
        self.write_regs(REG_SECONDS, &b)?;
        let cfg2 = self.read_reg(REG_CONFIG2)? & !CFG2_SET_RTC;
        self.write_reg(REG_CONFIG2, cfg2 | CFG2_SET_RTC)?;
        self.delay.delay_ms(SET_RTC_MS);
        self.write_reg(REG_CONFIG2, cfg2)?;
        Ok(())
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        (self.i2c, self.delay)
    }
}

/// MAX31341 full interface — extends Minimal with the oscillator flag and control, both alarms,
/// the countdown timer, square wave and external clock, the comparator / power management /
/// trickle charger, the `D1` input, the bus timeout, data retention, the RAM and the polled
/// interrupt API.
pub struct Max31341Full<I2C, D> {
    inner: Max31341Minimal<I2C, D>,
    pending: u8,
}

impl<I2C: I2c, D: DelayNs> Max31341Full<I2C, D> {
    /// Construct the driver (same init as [`Max31341Minimal::new`]).
    ///
    /// # Errors
    /// See [`Max31341Minimal::new`].
    pub fn new(i2c: I2C, delay: D, addr: u8) -> Result<Self, Max31341Error<I2C::Error>> {
        Ok(Self { inner: Max31341Minimal::new(i2c, delay, addr)?, pending: 0 })
    }

    /// Read the running clock. See [`Max31341Minimal::get_datetime`].
    ///
    /// # Errors
    /// Bus error.
    pub fn get_datetime(&mut self) -> Result<DateTime, I2C::Error> {
        self.inner.get_datetime()
    }

    /// Write and load the time. See [`Max31341Minimal::set_datetime`].
    ///
    /// # Errors
    /// See [`Max31341Minimal::set_datetime`].
    pub fn set_datetime(&mut self, dt: DateTime) -> Result<(), Max31341Error<I2C::Error>> {
        self.inner.set_datetime(dt)
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        self.inner.release()
    }

    fn read_status(&mut self) -> Result<u8, I2C::Error> {
        self.pending |= self.inner.read_reg(REG_INT_STATUS)?;
        Ok(self.pending)
    }

    fn take_flag(&mut self, mask: u8) -> Result<bool, I2C::Error> {
        let flag = self.read_status()? & mask != 0;
        self.pending &= !mask;
        Ok(flag)
    }

    fn check_index(index: u8) -> Result<(), Max31341Error<I2C::Error>> {
        if index == 1 || index == 2 { Ok(()) } else { Err(Max31341Error::InvalidArgument) }
    }

    fn check_source(source: u8) -> Result<(), Max31341Error<I2C::Error>> {
        if source == 0 || source & !SOURCE_MASK != 0 { Err(Max31341Error::InvalidArgument) } else { Ok(()) }
    }

    /// Report (and consume) the oscillator stop flag `OSF`.
    ///
    /// # Errors
    /// Bus error.
    pub fn oscillator_stopped(&mut self) -> Result<bool, I2C::Error> {
        self.take_flag(STATUS_OSC_STOP)
    }

    /// Start the oscillator (`OSCONZ` = 0).
    ///
    /// # Errors
    /// Bus error.
    pub fn start_oscillator(&mut self) -> Result<(), I2C::Error> {
        self.inner.update_reg(REG_CONFIG1, CFG1_OSCONZ, 0)
    }

    /// Stop the oscillator (`OSCONZ` = 1); the clock stops counting.
    ///
    /// # Errors
    /// Bus error.
    pub fn stop_oscillator(&mut self) -> Result<(), I2C::Error> {
        self.inner.update_reg(REG_CONFIG1, 0, CFG1_OSCONZ)
    }

    /// Reset the digital block (`SWRSTN` 0 → 1), keeping `Config_reg1`.
    ///
    /// # Errors
    /// Bus error.
    pub fn soft_reset(&mut self) -> Result<(), I2C::Error> {
        let cfg1 = self.inner.read_reg(REG_CONFIG1)?;
        self.inner.write_reg(REG_CONFIG1, cfg1 & !CFG1_SWRSTN)?;
        self.inner.write_reg(REG_CONFIG1, cfg1 | CFG1_SWRSTN)
    }

    /// Program alarm 1 or 2 and enable its flag/interrupt (`A1IE`/`A2IE` = 1).
    ///
    /// Only the datasheet's rate-table combinations are accepted: the given fields must be a
    /// contiguous run from the lowest one (`second` for alarm 1, `minute` for alarm 2); all
    /// `None` = every second (alarm 1) / every minute (alarm 2).
    ///
    /// # Errors
    /// [`Max31341Error::InvalidArgument`] (nothing written) on a bad index, range or combination;
    /// bus error.
    pub fn set_alarm(&mut self, index: u8, alarm: Alarm) -> Result<(), Max31341Error<I2C::Error>> {
        Self::check_index(index)?;
        if (index == 2 && alarm.second.is_some())
            || (alarm.day.is_some() && alarm.date.is_some())
            || !in_range(alarm.second, 0, 59)
            || !in_range(alarm.minute, 0, 59)
            || !in_range(alarm.hour, 0, 23)
            || !in_range(alarm.day, 1, 7)
            || !in_range(alarm.date, 1, 31)
        {
            return Err(Max31341Error::InvalidArgument);
        }
        let daydate = alarm.day.or(alarm.date);
        let all = [alarm.second, alarm.minute, alarm.hour, daydate];
        let fields = if index == 1 { &all[..] } else { &all[1..] };
        let mut masked = false;
        for f in fields {
            if f.is_none() {
                masked = true;
            } else if masked {
                return Err(Max31341Error::InvalidArgument);
            }
        }
        let mut regs = [0u8; 4];
        let n = fields.len();
        for (i, f) in fields.iter().enumerate() {
            regs[i] = match f {
                None => 0x80,
                Some(v) if i == n - 1 => (if alarm.day.is_some() { 0x40 } else { 0x00 }) | int_to_bcd(*v),
                Some(v) => int_to_bcd(*v),
            };
        }
        self.inner.write_regs(if index == 1 { REG_ALM1_SEC } else { REG_ALM2_MIN }, &regs[..n])?;
        self.inner.update_reg(REG_INT_EN, 0, if index == 1 { SOURCE_ALARM1 } else { SOURCE_ALARM2 })?;
        Ok(())
    }

    /// Decode the alarm registers; masked fields (and alarm 2's `second`) are `None`.
    ///
    /// # Errors
    /// [`Max31341Error::InvalidArgument`] for a bad index; bus error.
    pub fn get_alarm(&mut self, index: u8) -> Result<Alarm, Max31341Error<I2C::Error>> {
        Self::check_index(index)?;
        let mut b = [0x80u8, 0, 0, 0];
        if index == 1 {
            self.inner.read_regs(REG_ALM1_SEC, &mut b)?;
        } else {
            self.inner.read_regs(REG_ALM2_MIN, &mut b[1..])?;
        }
        let field = |raw: u8, mask: u8| if raw & 0x80 != 0 { None } else { Some(bcd_to_int(raw & mask)) };
        let dd = field(b[3], 0x3F);
        let dy = b[3] & 0x40 != 0;
        Ok(Alarm {
            second: field(b[0], 0x7F),
            minute: field(b[1], 0x7F),
            hour: field(b[2], 0x3F),
            day: if dy { dd } else { None },
            date: if dy { None } else { dd },
        })
    }

    /// Disable an alarm's interrupt and flag (`A1IE`/`A2IE` = 0).
    ///
    /// # Errors
    /// [`Max31341Error::InvalidArgument`] for a bad index; bus error.
    pub fn disable_alarm(&mut self, index: u8) -> Result<(), Max31341Error<I2C::Error>> {
        Self::check_index(index)?;
        self.inner.update_reg(REG_INT_EN, if index == 1 { SOURCE_ALARM1 } else { SOURCE_ALARM2 }, 0)?;
        Ok(())
    }

    /// Report (and consume) an alarm flag `A1F`/`A2F`.
    ///
    /// # Errors
    /// [`Max31341Error::InvalidArgument`] for a bad index; bus error.
    pub fn alarm_flag(&mut self, index: u8) -> Result<bool, Max31341Error<I2C::Error>> {
        Self::check_index(index)?;
        Ok(self.take_flag(if index == 1 { SOURCE_ALARM1 } else { SOURCE_ALARM2 })?)
    }

    /// Read `Int_status_reg` (clearing it) and drop all kept flags.
    ///
    /// Returns every flag set since the flags were last reported (`SOURCE_*` / `STATUS_*` bits).
    ///
    /// # Errors
    /// Bus error.
    pub fn clear_flags(&mut self) -> Result<u8, I2C::Error> {
        let status = self.read_status()?;
        self.pending = 0;
        Ok(status)
    }

    /// Output a square wave on `INTB/CLKOUT` (`INTCN` = 0), or `None` to switch the pin to
    /// interrupt output (`INTCN` = 1).
    ///
    /// # Errors
    /// Bus error.
    pub fn set_square_wave(&mut self, frequency: Option<SquareWave>) -> Result<(), I2C::Error> {
        match frequency {
            None => self.inner.update_reg(REG_CONFIG1, 0, CFG1_INTCN),
            Some(f) => self.inner.update_reg(REG_CONFIG1, CFG1_INTCN | CFG1_RS, f as u8),
        }
    }

    /// Synchronise to a reference on `INTA/CLKIN` (`ECLK` = 1, `CLKSEL`, `Clock_sync_reg` = 00
    /// for 1 Hz, 01 otherwise), or `None` to return to the internal oscillator
    /// (`Clock_sync_reg` = 10).
    ///
    /// # Errors
    /// Bus error.
    pub fn set_external_clock(&mut self, frequency: Option<ExternalClock>) -> Result<(), I2C::Error> {
        match frequency {
            None => {
                self.inner.update_reg(REG_CONFIG1, CFG1_ECLK, 0)?;
                self.inner.write_reg(REG_CLOCK_SYNC, SYNC_INTERNAL)
            }
            Some(f) => {
                let sync = if f == ExternalClock::Hz1 { SYNC_EXT_1HZ } else { SYNC_EXT_FAST };
                self.inner.write_reg(REG_CLOCK_SYNC, sync)?;
                self.inner.update_reg(REG_CONFIG1, CFG1_CLKSEL, CFG1_ECLK | f as u8)
            }
        }
    }

    /// Start the countdown: `TIF` is set after `count` / frequency seconds. Resets the timer
    /// (`TE` = 0), writes `Timer_Init`, then sets `TFS`/`TRPT` and `TE` = 1.
    ///
    /// # Errors
    /// [`Max31341Error::InvalidArgument`] if `count` is 0; bus error.
    pub fn set_timer(
        &mut self,
        count: u8,
        frequency: TimerFrequency,
        repeat: bool,
    ) -> Result<(), Max31341Error<I2C::Error>> {
        if count == 0 {
            return Err(Max31341Error::InvalidArgument);
        }
        let cfg = frequency as u8 | if repeat { TMR_TRPT } else { 0 };
        self.inner.write_reg(REG_TIMER_CONFIG, cfg)?;
        self.inner.write_reg(REG_TIMER_INIT, count)?;
        self.inner.write_reg(REG_TIMER_CONFIG, cfg | TMR_TE)?;
        Ok(())
    }

    /// Pause the running countdown (`TPAUSE` = 1).
    ///
    /// # Errors
    /// Bus error.
    pub fn pause_timer(&mut self) -> Result<(), I2C::Error> {
        self.inner.update_reg(REG_TIMER_CONFIG, 0, TMR_TPAUSE)
    }

    /// Resume a paused countdown (`TPAUSE` = 0).
    ///
    /// # Errors
    /// Bus error.
    pub fn resume_timer(&mut self) -> Result<(), I2C::Error> {
        self.inner.update_reg(REG_TIMER_CONFIG, TMR_TPAUSE, 0)
    }

    /// Stop and reset the countdown (`TE` = 0, `TPAUSE` = 0).
    ///
    /// # Errors
    /// Bus error.
    pub fn stop_timer(&mut self) -> Result<(), I2C::Error> {
        self.inner.update_reg(REG_TIMER_CONFIG, TMR_TE | TMR_TPAUSE, 0)
    }

    /// Read the current countdown value (`Timer_Count`, 0–255).
    ///
    /// # Errors
    /// Bus error.
    pub fn read_timer(&mut self) -> Result<u8, I2C::Error> {
        self.inner.read_reg(REG_TIMER_COUNT)
    }

    /// Use `AIN` as a threshold comparator (`D_MODE` = 00, `BREF`, `AIP`).
    ///
    /// # Arguments
    /// * `threshold` — Comparator threshold.
    /// * `rising` — Flag on a rising (`true`) or falling (`false`) crossing.
    ///
    /// # Errors
    /// Bus error.
    pub fn set_comparator(&mut self, threshold: Threshold, rising: bool) -> Result<(), I2C::Error> {
        self.inner.update_reg(REG_PWR_MGMT, 0x03, 0x00)?;
        self.inner.update_reg(REG_CONFIG2, CFG2_BREF, threshold as u8)?;
        self.inner.update_reg(REG_INT_POLARITY, POL_AIP, if rising { POL_AIP } else { 0 })
    }

    /// Use `AIN` as backup supply with power management (`D_MODE` = 01); the analog flag then
    /// serves as the power-fail flag.
    ///
    /// # Arguments
    /// * `manual_backup` — `None` = automatic supply selection; `Some(true)` = run from `AIN`,
    ///   `Some(false)` = run from `VCC` (manual, `D_MAN_SEL` = 1).
    ///
    /// # Errors
    /// Bus error.
    pub fn set_power_management(&mut self, manual_backup: Option<bool>) -> Result<(), I2C::Error> {
        let value = match manual_backup {
            None => 0x01,
            Some(false) => 0x05,
            Some(true) => 0x0D,
        };
        self.inner.write_reg(REG_PWR_MGMT, value)
    }

    /// Configure the trickle charger from `VCC` to `AIN` (power-management mode only); `None`
    /// turns it off. Maximum current = (VCC − Vdiode − VAIN) / R.
    ///
    /// # Arguments
    /// * `resistor` — Series resistor, or `None` for off.
    /// * `diode` — Add a series diode to the Schottky diode.
    ///
    /// # Errors
    /// Bus error.
    pub fn set_trickle_charger(&mut self, resistor: Option<TrickleResistor>, diode: bool) -> Result<(), I2C::Error> {
        let value = match resistor {
            None => 0x00,
            Some(r) => r as u8 | if diode { TRICKLE_DIODE } else { 0 },
        };
        self.inner.write_reg(REG_TRICKLE, value)
    }

    /// Select the `D1` edge that sets `EIF1` (`EIP1`): `true` = rising, `false` = falling.
    ///
    /// # Errors
    /// Bus error.
    pub fn set_digital_interrupt_polarity(&mut self, rising: bool) -> Result<(), I2C::Error> {
        self.inner.update_reg(REG_INT_POLARITY, POL_EIP1, if rising { POL_EIP1 } else { 0 })
    }

    /// Enable or disable the I²C bus timeout (`I2C_TIMEOUT_EN`, power-up default on).
    ///
    /// # Errors
    /// Bus error.
    pub fn set_timeout(&mut self, enabled: bool) -> Result<(), I2C::Error> {
        self.inner.update_reg(REG_CONFIG2, CFG2_I2C_TIMEOUT, if enabled { CFG2_I2C_TIMEOUT } else { 0 })
    }

    /// Enter the 5 nA data-retention mode (`DATA_RETEN` = 1, then `OSCONZ` = 1). RAM and
    /// registers are kept; the clock stops counting.
    ///
    /// # Errors
    /// Bus error.
    pub fn enter_data_retention(&mut self) -> Result<(), I2C::Error> {
        self.inner.update_reg(REG_CONFIG2, 0, CFG2_DATA_RETEN)?;
        self.inner.update_reg(REG_CONFIG1, 0, CFG1_OSCONZ)
    }

    /// Leave data-retention mode (`DATA_RETEN` = 0, then `OSCONZ` = 0).
    ///
    /// # Errors
    /// Bus error.
    pub fn exit_data_retention(&mut self) -> Result<(), I2C::Error> {
        self.inner.update_reg(REG_CONFIG2, CFG2_DATA_RETEN, 0)?;
        self.inner.update_reg(REG_CONFIG1, CFG1_OSCONZ, 0)
    }

    /// Read `buf.len()` RAM bytes from `address` (0–63) in one burst.
    ///
    /// # Errors
    /// [`Max31341Error::InvalidArgument`] if the range is empty or leaves the RAM; bus error.
    pub fn read_ram(&mut self, address: u8, buf: &mut [u8]) -> Result<(), Max31341Error<I2C::Error>> {
        let a = usize::from(address);
        if a >= RAM_SIZE || buf.is_empty() || buf.len() > RAM_SIZE - a {
            return Err(Max31341Error::InvalidArgument);
        }
        self.inner.read_regs(REG_RAM + address, buf)?;
        Ok(())
    }

    /// Write `data` to the RAM at `address` (0–63) in one transaction.
    ///
    /// # Errors
    /// [`Max31341Error::InvalidArgument`] if the range is empty or leaves the RAM; bus error.
    pub fn write_ram(&mut self, address: u8, data: &[u8]) -> Result<(), Max31341Error<I2C::Error>> {
        let a = usize::from(address);
        if a >= RAM_SIZE || data.is_empty() || data.len() > RAM_SIZE - a {
            return Err(Max31341Error::InvalidArgument);
        }
        self.inner.write_regs(REG_RAM + address, data)?;
        Ok(())
    }

    /// Read the chip revision (`REVID`, `RevID_reg` bits 7:4; `0x1` for the MAX31341B/C).
    ///
    /// # Errors
    /// Bus error.
    pub fn revision(&mut self) -> Result<u8, I2C::Error> {
        Ok(self.inner.read_reg(REG_REVID)? >> 4)
    }

    /// Read (and thereby clear) `Int_status_reg`; returns every flag set since the flags were
    /// last reported (`SOURCE_*` / `STATUS_*` bits).
    ///
    /// # Errors
    /// Bus error.
    pub fn poll_interrupt(&mut self) -> Result<u8, I2C::Error> {
        self.clear_flags()
    }

    /// Enable interrupt sources (`Int_en_reg`, bitwise OR of `SOURCE_*`) and set `INTCN` = 1.
    ///
    /// # Errors
    /// [`Max31341Error::InvalidArgument`] if empty or unknown bits are set; bus error.
    pub fn enable_interrupt(&mut self, source: u8) -> Result<(), Max31341Error<I2C::Error>> {
        Self::check_source(source)?;
        self.inner.update_reg(REG_INT_EN, 0, source)?;
        self.inner.update_reg(REG_CONFIG1, 0, CFG1_INTCN)?;
        Ok(())
    }

    /// Disable interrupt sources (clear their `Int_en_reg` bits).
    ///
    /// # Errors
    /// [`Max31341Error::InvalidArgument`] if empty or unknown bits are set; bus error.
    pub fn disable_interrupt(&mut self, source: u8) -> Result<(), Max31341Error<I2C::Error>> {
        Self::check_source(source)?;
        self.inner.update_reg(REG_INT_EN, source, 0)?;
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use embedded_hal_mock::eh1::delay::NoopDelay;
    use embedded_hal_mock::eh1::i2c::{Mock as I2cMock, Transaction as T};

    const ADDR: u8 = I2C_ADDRESS;

    fn rd(reg: u8, value: u8) -> T {
        T::write_read(ADDR, vec![reg], vec![value])
    }

    fn rdn(reg: u8, values: Vec<u8>) -> T {
        T::write_read(ADDR, vec![reg], values)
    }

    fn wr(data: Vec<u8>) -> T {
        T::write(ADDR, data)
    }

    /// Init of a running chip: revision, Config_reg1 and Config_reg2 reads, no writes.
    fn init() -> Vec<T> {
        vec![rd(REG_REVID, 0x10), rd(REG_CONFIG1, 0x07), rd(REG_CONFIG2, 0x0C)]
    }

    fn full(extra: Vec<T>) -> Max31341Full<I2cMock, NoopDelay> {
        let mut t = init();
        t.extend(extra);
        Max31341Full::new(I2cMock::new(&t), NoopDelay::new(), ADDR).expect("new")
    }

    fn done(chip: Max31341Full<I2cMock, NoopDelay>) {
        let (mut i2c, _) = chip.release();
        i2c.done();
    }

    fn al(second: Option<u8>, minute: Option<u8>, hour: Option<u8>, day: Option<u8>, date: Option<u8>) -> Alarm {
        Alarm { second, minute, hour, day, date }
    }

    #[test]
    fn init_leaves_reset_and_starts_oscillator() {
        let t = [rd(REG_REVID, 0x10), rd(REG_CONFIG1, 0x0E), wr(vec![0x00, 0x07]), rd(REG_CONFIG2, 0x08), wr(vec![0x01, 0x0C])];
        let chip = Max31341Minimal::new(I2cMock::new(&t), NoopDelay::new(), ADDR).unwrap();
        chip.release().0.done();
    }

    #[test]
    fn init_running_no_write() {
        let chip = Max31341Minimal::new(I2cMock::new(&init()), NoopDelay::new(), ADDR).unwrap();
        chip.release().0.done();
    }

    #[test]
    fn init_wrong_revision() {
        let t = [rd(REG_REVID, 0x20)];
        let mut i2c = I2cMock::new(&t);
        let r = Max31341Minimal::new(i2c.clone(), NoopDelay::new(), ADDR);
        assert!(matches!(r, Err(Max31341Error::WrongRevision(2))));
        i2c.done();
    }

    #[test]
    fn datetime_roundtrip_and_century() {
        let mut chip = full(vec![
            rdn(REG_SECONDS, vec![0x07, 0x45, 0x13, 0x01, 0x30, 0x11, 0x26]),
            rdn(REG_SECONDS, vec![0x00, 0x00, 0x00, 0x01, 0x01, 0x82, 0x05]),
            wr(vec![0x06, 0x58, 0x59, 0x23, 0x01, 0x30, 0x11, 0x26]),
            rd(REG_CONFIG2, 0x0C),
            wr(vec![0x01, 0x0E]),
            wr(vec![0x01, 0x0C]),
            wr(vec![0x06, 0x00, 0x00, 0x00, 0x07, 0x31, 0x92, 0x99]),
            rd(REG_CONFIG2, 0x0C),
            wr(vec![0x01, 0x0E]),
            wr(vec![0x01, 0x0C]),
        ]);
        let dt = chip.get_datetime().unwrap();
        assert_eq!(dt, DateTime { year: 2026, month: 11, day: 30, weekday: 1, hour: 13, minute: 45, second: 7 });
        let late = chip.get_datetime().unwrap();
        assert_eq!((late.year, late.month), (2105, 2));
        chip.set_datetime(DateTime { year: 2026, month: 11, day: 30, weekday: 1, hour: 23, minute: 59, second: 58 }).unwrap();
        chip.set_datetime(DateTime { year: 2199, month: 12, day: 31, weekday: 7, hour: 0, minute: 0, second: 0 }).unwrap();
        for bad in [
            DateTime { year: 1999, month: 1, day: 1, weekday: 1, hour: 0, minute: 0, second: 0 },
            DateTime { year: 2200, month: 1, day: 1, weekday: 1, hour: 0, minute: 0, second: 0 },
            DateTime { year: 2026, month: 13, day: 1, weekday: 1, hour: 0, minute: 0, second: 0 },
            DateTime { year: 2026, month: 1, day: 1, weekday: 0, hour: 0, minute: 0, second: 0 },
            DateTime { year: 2026, month: 1, day: 1, weekday: 1, hour: 24, minute: 0, second: 0 },
        ] {
            assert_eq!(chip.set_datetime(bad), Err(Max31341Error::InvalidArgument));
        }
        done(chip);
    }

    #[test]
    fn flag_bookkeeping() {
        let mut chip = full(vec![
            rd(REG_INT_STATUS, STATUS_OSC_STOP | SOURCE_ALARM1),
            rd(REG_INT_STATUS, 0),
            rd(REG_INT_STATUS, 0),
            rd(REG_INT_STATUS, 0),
            rd(REG_INT_STATUS, SOURCE_TIMER),
            rd(REG_INT_STATUS, SOURCE_ALARM2),
            rd(REG_INT_STATUS, 0),
        ]);
        assert!(chip.oscillator_stopped().unwrap());
        assert!(!chip.oscillator_stopped().unwrap());
        assert!(chip.alarm_flag(1).unwrap());
        assert!(!chip.alarm_flag(1).unwrap());
        assert!(!chip.alarm_flag(2).unwrap());
        assert_eq!(chip.clear_flags().unwrap(), SOURCE_TIMER | SOURCE_ALARM2);
        assert_eq!(chip.poll_interrupt().unwrap(), 0);
        done(chip);
    }

    #[test]
    fn oscillator_and_reset() {
        let mut chip = full(vec![
            rd(REG_CONFIG1, 0x07), wr(vec![0x00, 0x0F]),
            rd(REG_CONFIG1, 0x0F), wr(vec![0x00, 0x07]),
            rd(REG_CONFIG1, 0x07), wr(vec![0x00, 0x06]), wr(vec![0x00, 0x07]),
        ]);
        chip.stop_oscillator().unwrap();
        chip.start_oscillator().unwrap();
        chip.soft_reset().unwrap();
        done(chip);
    }

    #[test]
    fn alarms() {
        let mut chip = full(vec![
            wr(vec![0x0D, 0x30, 0x15, 0x07, 0x80]), rd(REG_INT_EN, 0x00), wr(vec![0x04, 0x01]),
            rdn(REG_ALM1_SEC, vec![0x30, 0x15, 0x07, 0x80]),
            wr(vec![0x0D, 0x00, 0x00, 0x12, 0x45]), rd(REG_INT_EN, 0x01), wr(vec![0x04, 0x01]),
            rdn(REG_ALM1_SEC, vec![0x00, 0x00, 0x12, 0x45]),
            wr(vec![0x0D, 0x80, 0x80, 0x80, 0x80]), rd(REG_INT_EN, 0x01), wr(vec![0x04, 0x01]),
            wr(vec![0x11, 0x05, 0x06, 0x31]), rd(REG_INT_EN, 0x01), wr(vec![0x04, 0x03]),
            rdn(REG_ALM2_MIN, vec![0x05, 0x06, 0x31]),
            rd(REG_INT_EN, 0x03), wr(vec![0x04, 0x01]),
        ]);
        chip.set_alarm(1, al(Some(30), Some(15), Some(7), None, None)).unwrap();
        assert_eq!(chip.get_alarm(1).unwrap(), al(Some(30), Some(15), Some(7), None, None));
        chip.set_alarm(1, al(Some(0), Some(0), Some(12), Some(5), None)).unwrap();
        assert_eq!(chip.get_alarm(1).unwrap(), al(Some(0), Some(0), Some(12), Some(5), None));
        chip.set_alarm(1, Alarm::default()).unwrap();
        chip.set_alarm(2, al(None, Some(5), Some(6), None, Some(31))).unwrap();
        assert_eq!(chip.get_alarm(2).unwrap(), al(None, Some(5), Some(6), None, Some(31)));
        chip.disable_alarm(2).unwrap();
        let bad = Err(Max31341Error::InvalidArgument);
        assert_eq!(chip.set_alarm(3, Alarm::default()), bad);
        assert_eq!(chip.set_alarm(2, al(Some(1), None, None, None, None)), bad);
        assert_eq!(chip.set_alarm(1, al(None, Some(1), None, None, None)), bad);
        assert_eq!(chip.set_alarm(1, al(Some(0), Some(0), Some(0), Some(1), Some(1))), bad);
        assert_eq!(chip.set_alarm(1, al(Some(60), None, None, None, None)), bad);
        assert_eq!(chip.set_alarm(2, al(None, Some(0), Some(0), Some(8), None)), bad);
        assert!(chip.get_alarm(0).is_err());
        assert!(chip.alarm_flag(3).is_err());
        done(chip);
    }

    #[test]
    fn square_wave_and_external_clock() {
        let mut chip = full(vec![
            rd(REG_CONFIG1, 0x07), wr(vec![0x00, 0x01]),
            rd(REG_CONFIG1, 0x01), wr(vec![0x00, 0x05]),
            rd(REG_CONFIG1, 0x05), wr(vec![0x00, 0x45]),
            wr(vec![0x58, 0x01]), rd(REG_CONFIG1, 0x07), wr(vec![0x00, 0x97]),
            wr(vec![0x58, 0x00]), rd(REG_CONFIG1, 0x97), wr(vec![0x00, 0x87]),
            rd(REG_CONFIG1, 0x87), wr(vec![0x00, 0x07]), wr(vec![0x58, 0x02]),
        ]);
        chip.set_square_wave(Some(SquareWave::Hz1)).unwrap();
        chip.set_square_wave(Some(SquareWave::Hz8192)).unwrap();
        chip.set_square_wave(None).unwrap();
        chip.set_external_clock(Some(ExternalClock::Hz50)).unwrap();
        chip.set_external_clock(Some(ExternalClock::Hz1)).unwrap();
        chip.set_external_clock(None).unwrap();
        done(chip);
    }

    #[test]
    fn countdown_timer() {
        let mut chip = full(vec![
            wr(vec![0x03, 0x07]), wr(vec![0x15, 32]), wr(vec![0x03, 0x17]),
            rd(REG_TIMER_CONFIG, 0x17), wr(vec![0x03, 0x37]),
            rd(REG_TIMER_CONFIG, 0x37), wr(vec![0x03, 0x17]),
            rd(REG_TIMER_CONFIG, 0x17), wr(vec![0x03, 0x07]),
            rd(REG_TIMER_COUNT, 0x2A),
        ]);
        chip.set_timer(32, TimerFrequency::Hz16, true).unwrap();
        chip.pause_timer().unwrap();
        chip.resume_timer().unwrap();
        chip.stop_timer().unwrap();
        assert_eq!(chip.read_timer().unwrap(), 0x2A);
        assert_eq!(chip.set_timer(0, TimerFrequency::Hz16, false), Err(Max31341Error::InvalidArgument));
        done(chip);
    }

    #[test]
    fn analog_power_and_inputs() {
        let mut chip = full(vec![
            rd(REG_PWR_MGMT, 0x0D), wr(vec![0x56, 0x0C]),
            rd(REG_CONFIG2, 0x0C), wr(vec![0x01, 0x2C]),
            rd(REG_INT_POLARITY, 0x00), wr(vec![0x02, 0x40]),
            wr(vec![0x56, 0x01]), wr(vec![0x56, 0x0D]), wr(vec![0x56, 0x05]),
            wr(vec![0x57, 0x08]), wr(vec![0x57, 0x0F]), wr(vec![0x57, 0x00]),
            rd(REG_INT_POLARITY, 0x40), wr(vec![0x02, 0x60]),
            rd(REG_CONFIG2, 0x0C), wr(vec![0x01, 0x04]),
            rd(REG_CONFIG2, 0x0C), wr(vec![0x01, 0x4C]), rd(REG_CONFIG1, 0x07), wr(vec![0x00, 0x0F]),
            rd(REG_CONFIG2, 0x4C), wr(vec![0x01, 0x0C]), rd(REG_CONFIG1, 0x0F), wr(vec![0x00, 0x07]),
        ]);
        chip.set_comparator(Threshold::V2_0, true).unwrap();
        chip.set_power_management(None).unwrap();
        chip.set_power_management(Some(true)).unwrap();
        chip.set_power_management(Some(false)).unwrap();
        chip.set_trickle_charger(Some(TrickleResistor::K3), false).unwrap();
        chip.set_trickle_charger(Some(TrickleResistor::K11), true).unwrap();
        chip.set_trickle_charger(None, false).unwrap();
        chip.set_digital_interrupt_polarity(true).unwrap();
        chip.set_timeout(false).unwrap();
        chip.enter_data_retention().unwrap();
        chip.exit_data_retention().unwrap();
        done(chip);
    }

    #[test]
    fn ram_revision_and_interrupts() {
        let mut chip = full(vec![
            wr(vec![0x52, b'a', b'b', b'c', b'd']),
            rdn(0x52, b"abcd".to_vec()),
            rd(REG_REVID, 0x10),
            rd(REG_INT_EN, 0x00), wr(vec![0x04, 0x34]), rd(REG_CONFIG1, 0x07), wr(vec![0x00, 0x47]),
            rd(REG_INT_EN, 0x34), wr(vec![0x04, 0x24]),
        ]);
        chip.write_ram(60, b"abcd").unwrap();
        let mut buf = [0u8; 4];
        chip.read_ram(60, &mut buf).unwrap();
        assert_eq!(&buf, b"abcd");
        let bad = Err(Max31341Error::InvalidArgument);
        assert_eq!(chip.read_ram(61, &mut buf), bad);
        assert_eq!(chip.read_ram(64, &mut buf[..1]), bad);
        assert_eq!(chip.read_ram(0, &mut []), bad);
        assert_eq!(chip.write_ram(63, b"ab"), bad);
        assert_eq!(chip.revision().unwrap(), 1);
        chip.enable_interrupt(SOURCE_TIMER | SOURCE_DIGITAL | SOURCE_ANALOG).unwrap();
        chip.disable_interrupt(SOURCE_DIGITAL).unwrap();
        assert_eq!(chip.enable_interrupt(0), bad);
        assert_eq!(chip.enable_interrupt(0x08), bad);
        assert_eq!(chip.disable_interrupt(0x40), bad);
        done(chip);
    }
}
