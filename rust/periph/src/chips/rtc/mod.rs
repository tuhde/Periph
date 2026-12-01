pub mod ds3231;
pub use ds3231::{
    Ds3231Minimal, Ds3231Full, DateTime, Alarm1Match, Alarm2Match,
    SOURCE_ALARM1, SOURCE_ALARM2,
};
pub mod pcf8523;
pub use pcf8523::{
    Pcf8523Minimal, Pcf8523Full, DateTime as Pcf8523DateTime, Alarm as Pcf8523Alarm,
    TimerAMode, SourceClock, OffsetMode, BatteryMode,
    SOURCE_SECOND as PCF8523_SOURCE_SECOND, SOURCE_TIMER_A as PCF8523_SOURCE_TIMER_A,
    SOURCE_TIMER_B as PCF8523_SOURCE_TIMER_B, SOURCE_ALARM as PCF8523_SOURCE_ALARM,
    SOURCE_BATTERY_SWITCH as PCF8523_SOURCE_BATTERY_SWITCH,
    SOURCE_BATTERY_LOW as PCF8523_SOURCE_BATTERY_LOW,
};
pub mod pcf85063a;
pub use pcf85063a::{
    Pcf85063aMinimal, Pcf85063aFull, Pcf85063aError, DateTime as Pcf85063aDateTime,
    Alarm as Pcf85063aAlarm, SourceClock as Pcf85063aSourceClock, OffsetMode as Pcf85063aOffsetMode,
    MinuteInterrupt, OscillatorLoad,
    SOURCE_ALARM as PCF85063A_SOURCE_ALARM, SOURCE_TIMER as PCF85063A_SOURCE_TIMER,
    SOURCE_MINUTE as PCF85063A_SOURCE_MINUTE, SOURCE_HALF_MINUTE as PCF85063A_SOURCE_HALF_MINUTE,
    SOURCE_CORRECTION as PCF85063A_SOURCE_CORRECTION,
};
pub mod bq32000;
pub use bq32000::{
    Bq32000Minimal, Bq32000Full, Bq32000Error, DateTime as Bq32000DateTime, CalibrationOutput,
};
pub mod ds1307;
pub use ds1307::{
    Ds1307Minimal, Ds1307Full, Ds1307Error, DateTime as Ds1307DateTime, SquareWave as Ds1307SquareWave,
};
pub mod ds1371;
pub use ds1371::{
    Ds1371Minimal, Ds1371Full, Ds1371Error, DateTime as Ds1371DateTime, SquareWave as Ds1371SquareWave,
    SOURCE_ALARM as DS1371_SOURCE_ALARM, SOURCE_WATCHDOG as DS1371_SOURCE_WATCHDOG,
    STATUS_ALARM as DS1371_STATUS_ALARM, STATUS_OSC_STOP as DS1371_STATUS_OSC_STOP,
};
pub mod max31341;
pub use max31341::{
    Max31341Minimal, Max31341Full, Max31341Error, Alarm as Max31341Alarm, DateTime as Max31341DateTime,
    ExternalClock as Max31341ExternalClock, SquareWave as Max31341SquareWave, Threshold as Max31341Threshold,
    TimerFrequency as Max31341TimerFrequency, TrickleResistor as Max31341TrickleResistor,
    SOURCE_ALARM1 as MAX31341_SOURCE_ALARM1, SOURCE_ALARM2 as MAX31341_SOURCE_ALARM2,
    SOURCE_TIMER as MAX31341_SOURCE_TIMER, SOURCE_DIGITAL as MAX31341_SOURCE_DIGITAL,
    SOURCE_ANALOG as MAX31341_SOURCE_ANALOG, STATUS_OSC_STOP as MAX31341_STATUS_OSC_STOP,
    STATUS_LOSS_OF_SIGNAL as MAX31341_STATUS_LOSS_OF_SIGNAL,
};
pub mod mcp7940n;
pub use mcp7940n::{
    Mcp7940nMinimal, Mcp7940nFull, Mcp7940nError, Alarm as Mcp7940nAlarm, AlarmMatch as Mcp7940nAlarmMatch,
    AlarmStatus as Mcp7940nAlarmStatus, DateTime as Mcp7940nDateTime, PowerFailTime as Mcp7940nPowerFailTime,
    SquareWave as Mcp7940nSquareWave,
    SOURCE_ALARM0 as MCP7940N_SOURCE_ALARM0, SOURCE_ALARM1 as MCP7940N_SOURCE_ALARM1,
};
pub mod pcf8563;
pub use pcf8563::{
    Pcf8563Minimal, Pcf8563Full, Pcf8563Error, Alarm as Pcf8563Alarm, DateTime as Pcf8563DateTime,
    SourceClock as Pcf8563SourceClock,
    SOURCE_ALARM as PCF8563_SOURCE_ALARM, SOURCE_TIMER as PCF8563_SOURCE_TIMER,
};
pub mod pcf8573;
pub use pcf8573::{
    Pcf8573Minimal, Pcf8573Full, Pcf8573Error, Flags as Pcf8573Flags, Time as Pcf8573Time,
    FLAG_COMP as PCF8573_FLAG_COMP, FLAG_MIN as PCF8573_FLAG_MIN, FLAG_NODA as PCF8573_FLAG_NODA,
    FLAG_POWF as PCF8573_FLAG_POWF, FLAG_SEC as PCF8573_FLAG_SEC,
};
