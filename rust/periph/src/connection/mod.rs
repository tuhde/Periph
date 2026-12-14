pub mod connection;
pub mod charlcd;
pub mod crc;
pub use connection::Connection;
pub mod register;
pub mod dhtxx;
pub mod display;
pub mod hub75;
pub mod hx711;
pub mod i2c;
pub mod smbus;
pub mod neopixel;
pub mod sipo;
pub mod spi;
pub mod uart;
#[cfg(feature = "std")]
pub mod uart_mock;
#[cfg(feature = "uart-linux")]
pub mod uart_linux;

#[cfg(test)]
mod fault_conformance;
#[cfg(test)]
mod hub75_tests;
