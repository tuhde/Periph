"""
file     Ds1371
time     2026-11-29
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.rtc.ds1371 import DS1371Full


class Ds1371:
    """
    note:
        en: ''
    details:
        color: '#C084FC'
        link: https://github.com/tuhde/Periph
        image: ''
        category: Custom
    example: ''
    """

    def __init__(self, bus: int = 0, address: int = 104):
        """
        label:
            en: '%1 init bus %2 address %3'
        params:
            bus:
                name: bus
                type: int
                default: '0'
                field: number
            address:
                name: address
                type: int
                default: '104'
                field: number
        """
        connection = I2CConnection(address, bus=bus)
        self._driver = DS1371Full(connection)

    def get_seconds(self) -> int:
        """
        label:
            en: '%1 counter (s since 1970 UTC)'
        """
        return self._driver.get_seconds()

    def set_seconds(self, seconds: int):
        """
        label:
            en: '%1 set counter (s since 1970 UTC) %2'
        params:
            seconds:
                name: seconds
                type: int
                default: '0'
                field: number
                max: '4294967295'
                min: '0'
        """
        self._driver.set_seconds(seconds)

    def get_year(self) -> int:
        """
        label:
            en: '%1 year'
        """
        return self._driver.get_datetime()[0]

    def get_month(self) -> int:
        """
        label:
            en: '%1 month'
        """
        return self._driver.get_datetime()[1]

    def get_day(self) -> int:
        """
        label:
            en: '%1 day'
        """
        return self._driver.get_datetime()[2]

    def get_weekday(self) -> int:
        """
        label:
            en: '%1 weekday (1=Mon..7=Sun)'
        """
        return self._driver.get_datetime()[3]

    def get_hour(self) -> int:
        """
        label:
            en: '%1 hour (UTC)'
        """
        return self._driver.get_datetime()[4]

    def get_minute(self) -> int:
        """
        label:
            en: '%1 minute'
        """
        return self._driver.get_datetime()[5]

    def get_second(self) -> int:
        """
        label:
            en: '%1 second'
        """
        return self._driver.get_datetime()[6]

    def set_datetime(self, year: int, month: int, day: int, weekday: int, hour: int, minute: int, second: int):
        """
        label:
            en: '%1 set UTC date/time year %2 month %3 day %4 weekday %5 hour %6 minute %7 second %8'
        params:
            year:
                name: year
                type: int
                default: '2027'
                field: number
                max: '2106'
                min: '1970'
            month:
                name: month
                type: int
                default: '1'
                field: number
                max: '12'
                min: '1'
            day:
                name: day
                type: int
                default: '1'
                field: number
                max: '31'
                min: '1'
            weekday:
                name: weekday
                type: int
                default: '5'
                field: number
                max: '7'
                min: '1'
            hour:
                name: hour
                type: int
                default: '0'
                field: number
                max: '23'
                min: '0'
            minute:
                name: minute
                type: int
                default: '0'
                field: number
                max: '59'
                min: '0'
            second:
                name: second
                type: int
                default: '0'
                field: number
                max: '59'
                min: '0'
        """
        self._driver.set_datetime(year, month, day, weekday, hour, minute, second)

    def oscillator_stopped(self) -> bool:
        """
        label:
            en: '%1 oscillator stopped (OSF)'
        """
        return self._driver.oscillator_stopped()

    def clear_oscillator_flag(self):
        """
        label:
            en: '%1 clear oscillator flag'
        """
        self._driver.clear_oscillator_flag()

    def start_oscillator(self):
        """
        label:
            en: '%1 start oscillator'
        """
        self._driver.start_oscillator()

    def stop_oscillator(self):
        """
        label:
            en: '%1 stop oscillator'
        """
        self._driver.stop_oscillator()

    def set_square_wave(self, frequency_hz: int):
        """
        label:
            en: '%1 square wave (1, 4096, 8192, 32768 Hz; 0 off) %2'
        params:
            frequency_hz:
                name: frequency_hz
                type: int
                default: '1'
                field: number
                max: '32768'
                min: '0'
        """
        self._driver.set_square_wave(frequency_hz or None)

    def set_alarm(self, seconds: int, enable_interrupt: int):
        """
        label:
            en: '%1 alarm every (s) %2 interrupt (0/1) %3'
        params:
            seconds:
                name: seconds
                type: int
                default: '5'
                field: number
                max: '16777215'
                min: '1'
            enable_interrupt:
                name: enable_interrupt
                type: int
                default: '1'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.set_alarm(seconds, bool(enable_interrupt))

    def set_watchdog(self, ticks: int):
        """
        label:
            en: '%1 arm watchdog (1/4096 s ticks) %2'
        params:
            ticks:
                name: ticks
                type: int
                default: '2048'
                field: number
                max: '16777215'
                min: '1'
        """
        self._driver.set_watchdog(ticks)

    def feed_watchdog(self):
        """
        label:
            en: '%1 feed watchdog'
        """
        self._driver.feed_watchdog()

    def get_watchdog(self) -> int:
        """
        label:
            en: '%1 watchdog/alarm counter seed'
        """
        return self._driver.get_watchdog()

    def disable_alarm(self):
        """
        label:
            en: '%1 disable alarm/watchdog'
        """
        self._driver.disable_alarm()

    def alarm_flag(self) -> bool:
        """
        label:
            en: '%1 alarm flag (AF)'
        """
        return self._driver.alarm_flag()

    def clear_alarm_flag(self):
        """
        label:
            en: '%1 clear alarm flag'
        """
        self._driver.clear_alarm_flag()

    def read_ram(self) -> list:
        """
        label:
            en: '%1 RAM (list of 3 bytes)'
        """
        return list(self._driver.read_ram())

    def write_ram(self, b0: int, b1: int, b2: int):
        """
        label:
            en: '%1 write RAM byte 0 %2 byte 1 %3 byte 2 %4'
        params:
            b0:
                name: b0
                type: int
                default: '0'
                field: number
                max: '255'
                min: '0'
            b1:
                name: b1
                type: int
                default: '0'
                field: number
                max: '255'
                min: '0'
            b2:
                name: b2
                type: int
                default: '0'
                field: number
                max: '255'
                min: '0'
        """
        self._driver.write_ram(bytes([b0, b1, b2]))

    def get_control(self) -> int:
        """
        label:
            en: '%1 CONTROL register'
        """
        return self._driver.get_control()

    def poll_interrupt(self) -> int:
        """
        label:
            en: '%1 read and clear STATUS (1 alarm, 128 oscillator stop)'
        """
        return self._driver.poll_interrupt()

    def enable_interrupt(self, source: int):
        """
        label:
            en: '%1 enable interrupt (1 alarm, 2 watchdog) %2'
        params:
            source:
                name: source
                type: int
                default: '1'
                field: number
                max: '2'
                min: '1'
        """
        self._driver.enable_interrupt(source)

    def disable_interrupt(self, source: int):
        """
        label:
            en: '%1 disable interrupt (1 alarm, 2 watchdog) %2'
        params:
            source:
                name: source
                type: int
                default: '1'
                field: number
                max: '2'
                min: '1'
        """
        self._driver.disable_interrupt(source)
