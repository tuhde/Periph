pub mod apds9960;
pub use apds9960::{Apds9960Minimal, Apds9960Full};

pub mod apds_9930;
pub use apds_9930::{Apds9930Minimal, Apds9930Full, Status};

pub mod max44009;
pub use max44009::{
    MAX44009Minimal, MAX44009Full, MAX44009Config, Max44009Error, MAX44009_I2C_ADDRESS,
    MAX44009_I2C_ADDRESS_A0_HIGH, MAX44009_SOURCE_THRESHOLD,
};

pub mod apds9250;
pub use apds9250::{
    Apds9250Minimal, Apds9250Full, Apds9250Counts, Apds9250Channel, Apds9250Error, APDS9250_I2C_ADDRESS,
    APDS9250_SOURCE_THRESHOLD, APDS9250_SOURCE_VARIATION, APDS9250_STATUS_POWER_ON,
    APDS9250_STATUS_INTERRUPT, APDS9250_STATUS_DATA_READY,
};

pub mod bh1750;
pub use bh1750::{
    BH1750Minimal, BH1750Full, Mode as BH1750Mode, Error as BH1750Error, BH1750_I2C_ADDRESS,
    BH1750_I2C_ADDRESS_ADDR_HIGH,
};

pub mod si1132;
pub use si1132::{Si1132Minimal, Si1132Full, Reading as Si1132Reading, Error as Si1132Error};

pub mod si1133;
pub use si1133::{
    Si1133Minimal, Si1133Full, Reading as Si1133Reading, Response as Si1133Response,
    Channels as Si1133Channels, Error as Si1133Error,
};

pub mod si1145;
pub use si1145::{
    Si1145Minimal, Si1145Full, Reading as Si1145Reading, Raw as Si1145Raw, Response as Si1145Response,
    Error as Si1145Error,
};

pub mod tsl2561;
pub use tsl2561::{
    calculate_lux as tsl2561_calculate_lux, Tsl2561Error, Tsl2561Full, Tsl2561Minimal, Tsl2561Package,
    TSL2561_I2C_ADDRESS, TSL2561_I2C_ADDRESS_GND, TSL2561_I2C_ADDRESS_VDD,
};

pub mod tsl2591;
pub use tsl2591::{
    calculate_lux as tsl2591_calculate_lux, saturation_count as tsl2591_saturation_count, Tsl2591Error,
    Tsl2591Full, Tsl2591Minimal, Tsl2591Status, TSL2591_ATIME_100MS, TSL2591_ATIME_200MS, TSL2591_ATIME_300MS, TSL2591_ATIME_400MS,
    TSL2591_ATIME_500MS, TSL2591_ATIME_600MS, TSL2591_DEVICE_ID, TSL2591_GAIN_HIGH, TSL2591_GAIN_LOW,
    TSL2591_AUTO_GAIN_MAX_COUNT, TSL2591_AUTO_GAIN_MIN_COUNT, TSL2591_GAIN_MAX, TSL2591_GAIN_MEDIUM,
    TSL2591_I2C_ADDRESS, TSL2591_SOURCE_ALS, TSL2591_SOURCE_NO_PERSIST,
};

pub mod vcnl4040;
pub use vcnl4040::{
    als_max_range as vcnl4040_als_max_range, als_sensitivity as vcnl4040_als_sensitivity, Vcnl4040Error,
    Vcnl4040Full, Vcnl4040Minimal, VCNL4040_DEVICE_ID, VCNL4040_FLAG_PROTECTION, VCNL4040_I2C_ADDRESS,
    VCNL4040_SOURCE_ALS_HIGH, VCNL4040_SOURCE_ALS_LOW, VCNL4040_SOURCE_PS_AWAY, VCNL4040_SOURCE_PS_CLOSE,
};

pub mod vcnl4200;
pub use vcnl4200::{
    als_max_range as vcnl4200_als_max_range, als_sensitivity as vcnl4200_als_sensitivity, Vcnl4200Error,
    Vcnl4200Full, Vcnl4200Minimal, VCNL4200_DEVICE_ID, VCNL4200_DEVICE_ID_MASK, VCNL4200_FLAG_PS_SATURATED, VCNL4200_FLAG_SUNLIGHT_PROTECT, VCNL4200_I2C_ADDRESS,
    VCNL4200_SOURCE_ALS_HIGH, VCNL4200_SOURCE_ALS_LOW, VCNL4200_SOURCE_PS_AWAY, VCNL4200_SOURCE_PS_CLOSE,
};

pub mod veml6070;
pub use veml6070::{
    AckThreshold as VEML6070AckThreshold, Error as VEML6070Error, IntegrationTime as VEML6070IntegrationTime,
    VEML6070Full, VEML6070Minimal, VEML6070_I2C_ADDRESS, VEML6070_I2C_ADDRESS_ARA, VEML6070_I2C_ADDRESS_MSB,
};

pub mod veml6075;
pub use veml6075::{
    Veml6075Channels, Veml6075Coefficients, Veml6075Error, Veml6075Full, Veml6075Minimal, Veml6075Reading,
    VEML6075_DEVICE_ID, VEML6075_DEVICE_ID_MASK, VEML6075_I2C_ADDRESS,
};
pub mod veml7700;
pub use veml7700::{
    veml7700_resolution, Veml7700Error, Veml7700Full, Veml7700Minimal, VEML7700_AUTO_HIGH, VEML7700_AUTO_LOW,
    VEML7700_DEVICE_ID, VEML7700_FLAG_HIGH, VEML7700_FLAG_LOW, VEML7700_I2C_ADDRESS,
};
