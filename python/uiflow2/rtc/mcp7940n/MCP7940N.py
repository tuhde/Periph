"""
file     MCP7940N
time     2026-11-30
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.rtc.mcp7940n import MCP7940NFull


class MCP7940N:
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

    def __init__(self, bus: int = 0, address: int = 111):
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
                default: '111'
                field: number
        """
        connection = I2CConnection(address, bus=bus)
        self._driver = MCP7940NFull(connection)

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
            en: '%1 weekday (0=Sun..6=Sat)'
        """
        return self._driver.get_datetime()[3]

    def get_hour(self) -> int:
        """
        label:
            en: '%1 hour'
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
            en: '%1 set date/time year %2 month %3 day %4 weekday %5 hour %6 minute %7 second %8'
        params:
            year:
                name: year
                type: int
                default: '2027'
                field: number
                max: '2099'
                min: '2000'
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
                max: '6'
                min: '0'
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

    def oscillator_running(self) -> bool:
        """
        label:
            en: '%1 oscillator running (OSCRUN)'
        """
        return self._driver.oscillator_running()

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

    def enable_battery(self, on: int):
        """
        label:
            en: '%1 battery backup (0/1) %2'
        params:
            on:
                name: on
                type: int
                default: '1'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.enable_battery(bool(on))

    def power_failed(self) -> bool:
        """
        label:
            en: '%1 power failed (PWRFAIL)'
        """
        return self._driver.power_failed()

    def read_power_fail_times(self) -> dict:
        """
        label:
            en: '%1 power-fail time-stamps (dict)'
        """
        return self._driver.read_power_fail_times()

    def clear_power_fail(self):
        """
        label:
            en: '%1 clear power fail'
        """
        self._driver.clear_power_fail()

    def is_leap_year(self) -> bool:
        """
        label:
            en: '%1 leap year'
        """
        return self._driver.is_leap_year()

    def set_alarm(self, index: int, match: int, second: int, minute: int, hour: int, weekday: int, date: int, month: int, active_high: int):
        """
        label:
            en: '%1 set alarm (0/1) %2 match (0 sec, 1 min, 2 hour, 3 weekday, 4 date, 7 all) %3 second %4 minute %5 hour %6 weekday (0=Sun..6=Sat) %7 date %8 month %9 active high (0/1) %10'
        params:
            index:
                name: index
                type: int
                default: '0'
                field: number
                max: '1'
                min: '0'
            match:
                name: match
                type: int
                default: '7'
                field: number
                max: '7'
                min: '0'
            second:
                name: second
                type: int
                default: '0'
                field: number
                max: '59'
                min: '0'
            minute:
                name: minute
                type: int
                default: '0'
                field: number
                max: '59'
                min: '0'
            hour:
                name: hour
                type: int
                default: '0'
                field: number
                max: '23'
                min: '0'
            weekday:
                name: weekday
                type: int
                default: '0'
                field: number
                max: '6'
                min: '0'
            date:
                name: date
                type: int
                default: '1'
                field: number
                max: '31'
                min: '1'
            month:
                name: month
                type: int
                default: '1'
                field: number
                max: '12'
                min: '1'
            active_high:
                name: active_high
                type: int
                default: '0'
                field: number
                max: '1'
                min: '0'
        """
        matches = ('seconds', 'minutes', 'hours', 'weekday', 'date', None, None, 'all')
        self._driver.set_alarm(index, second=second, minute=minute, hour=hour, weekday=weekday, date=date,
                               month=month, match=matches[match], active_high=bool(active_high))

    def get_alarm(self, index: int) -> dict:
        """
        label:
            en: '%1 alarm settings (dict) of alarm %2'
        params:
            index:
                name: index
                type: int
                default: '0'
                field: number
                max: '1'
                min: '0'
        """
        return self._driver.get_alarm(index)

    def disable_alarm(self, index: int):
        """
        label:
            en: '%1 disable alarm %2'
        params:
            index:
                name: index
                type: int
                default: '0'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.disable_alarm(index)

    def alarm_flag(self, index: int) -> bool:
        """
        label:
            en: '%1 alarm flag of alarm %2'
        params:
            index:
                name: index
                type: int
                default: '0'
                field: number
                max: '1'
                min: '0'
        """
        return self._driver.alarm_flag(index)

    def clear_alarm_flag(self, index: int):
        """
        label:
            en: '%1 clear alarm flag of alarm %2'
        params:
            index:
                name: index
                type: int
                default: '0'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.clear_alarm_flag(index)

    def set_square_wave(self, frequency_hz: int):
        """
        label:
            en: '%1 square wave (1, 64, 4096, 8192, 32768 Hz; 0 off) %2'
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

    def set_output(self, level: int):
        """
        label:
            en: '%1 MFP output level (0/1) %2'
        params:
            level:
                name: level
                type: int
                default: '1'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.set_output(bool(level))

    def set_trim(self, ppm: float, coarse: int):
        """
        label:
            en: '%1 trim ppm %2 coarse (0/1) %3'
        params:
            ppm:
                name: ppm
                type: float
                default: '0'
                field: number
                max: '129'
                min: '-129'
            coarse:
                name: coarse
                type: int
                default: '0'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.set_trim(ppm, coarse=bool(coarse))

    def get_trim(self) -> float:
        """
        label:
            en: '%1 trim (ppm)'
        """
        return self._driver.get_trim()

    def use_external_clock(self, on: int):
        """
        label:
            en: '%1 external clock on X1 (0/1) %2'
        params:
            on:
                name: on
                type: int
                default: '0'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.use_external_clock(bool(on))

    def read_sram(self, address: int, length: int) -> list:
        """
        label:
            en: '%1 SRAM (list) from address %2 length %3'
        params:
            address:
                name: address
                type: int
                default: '0'
                field: number
                max: '63'
                min: '0'
            length:
                name: length
                type: int
                default: '1'
                field: number
                max: '64'
                min: '1'
        """
        return list(self._driver.read_sram(address, length))

    def write_sram(self, address: int, value: int):
        """
        label:
            en: '%1 write SRAM address %2 byte %3'
        params:
            address:
                name: address
                type: int
                default: '0'
                field: number
                max: '63'
                min: '0'
            value:
                name: value
                type: int
                default: '0'
                field: number
                max: '255'
                min: '0'
        """
        self._driver.write_sram(address, bytes([value]))

    def poll_interrupt(self) -> int:
        """
        label:
            en: '%1 read and clear alarm flags'
        """
        return self._driver.poll_interrupt()

    def enable_interrupt(self, source: int):
        """
        label:
            en: '%1 enable interrupt (1 alarm0, 2 alarm1) %2'
        params:
            source:
                name: source
                type: int
                default: '1'
                field: number
                max: '3'
                min: '1'
        """
        self._driver.enable_interrupt(source)

    def disable_interrupt(self, source: int):
        """
        label:
            en: '%1 disable interrupt (1 alarm0, 2 alarm1) %2'
        params:
            source:
                name: source
                type: int
                default: '1'
                field: number
                max: '3'
                min: '1'
        """
        self._driver.disable_interrupt(source)
