"""
file     Ds1307
time     2026-11-29
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.rtc.ds1307 import DS1307Full


class Ds1307:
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
        self._driver = DS1307Full(connection)

    def set_datetime(self, year: int, month: int, day: int, weekday: int, hour: int, minute: int, second: int):
        """
        label:
            en: '%1 set date/time year %2 month %3 day %4 weekday (1=Mon..7=Sun) %5 hour %6 minute %7 second %8'
        params:
            year:
                name: year
                type: int
                default: '2026'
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
                default: '1'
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

    def year(self) -> int:
        """
        label:
            en: '%1 year'
        """
        return self._driver.get_datetime()[0]

    def month(self) -> int:
        """
        label:
            en: '%1 month'
        """
        return self._driver.get_datetime()[1]

    def day(self) -> int:
        """
        label:
            en: '%1 day'
        """
        return self._driver.get_datetime()[2]

    def weekday(self) -> int:
        """
        label:
            en: '%1 weekday'
        """
        return self._driver.get_datetime()[3]

    def hour(self) -> int:
        """
        label:
            en: '%1 hour'
        """
        return self._driver.get_datetime()[4]

    def minute(self) -> int:
        """
        label:
            en: '%1 minute'
        """
        return self._driver.get_datetime()[5]

    def second(self) -> int:
        """
        label:
            en: '%1 second'
        """
        return self._driver.get_datetime()[6]

    def is_running(self) -> bool:
        """
        label:
            en: '%1 oscillator running'
        """
        return self._driver.is_running()

    def halt(self):
        """
        label:
            en: '%1 halt oscillator'
        """
        self._driver.halt()

    def start(self):
        """
        label:
            en: '%1 start oscillator'
        """
        self._driver.start()

    def valid(self) -> bool:
        """
        label:
            en: '%1 time valid'
        """
        return self._driver.valid()

    def set_time(self, hour: int, minute: int, second: int):
        """
        label:
            en: '%1 set time hour %2 minute %3 second %4'
        params:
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
        self._driver.set_time(hour, minute, second)

    def set_date(self, year: int, month: int, day: int, weekday: int):
        """
        label:
            en: '%1 set date year %2 month %3 day %4 weekday (1=Mon..7=Sun) %5'
        params:
            year:
                name: year
                type: int
                default: '2026'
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
                default: '1'
                field: number
                max: '7'
                min: '1'
        """
        self._driver.set_date(year, month, day, weekday)

    def time_text(self) -> str:
        """
        label:
            en: '%1 time (HH:MM:SS)'
        """
        return '%02d:%02d:%02d' % self._driver.get_time()

    def date_text(self) -> str:
        """
        label:
            en: '%1 date (YYYY-MM-DD)'
        """
        return '%04d-%02d-%02d' % self._driver.get_date()[:3]

    def set_hour_mode(self, hour12: int):
        """
        label:
            en: '%1 12-hour mode (0/1) %2'
        params:
            hour12:
                name: hour12
                type: int
                default: '0'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.set_hour_mode(bool(hour12))

    def set_square_wave(self, hz: int):
        """
        label:
            en: '%1 square wave on SQW/OUT (Hz: 1, 4096, 8192, 32768, 0 = off) %2'
        params:
            hz:
                name: hz
                type: int
                default: '1'
                field: number
                max: '32768'
                min: '0'
        """
        self._driver.set_square_wave(hz or None)

    def set_output(self, level: int):
        """
        label:
            en: '%1 SQW/OUT level (0/1) %2'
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

    def control(self) -> int:
        """
        label:
            en: '%1 CONTROL register'
        """
        return self._driver.get_control()

    def read_ram(self, address: int, length: int) -> str:
        """
        label:
            en: '%1 read RAM text address %2 length %3'
        params:
            address:
                name: address
                type: int
                default: '0'
                field: number
                max: '55'
                min: '0'
            length:
                name: length
                type: int
                default: '1'
                field: number
                max: '56'
                min: '1'
        """
        return ''.join(chr(b) for b in self._driver.read_ram(address, length))

    def write_ram(self, address: int, text: str):
        """
        label:
            en: '%1 write RAM text address %2 text %3'
        params:
            address:
                name: address
                type: int
                default: '0'
                field: number
                max: '55'
                min: '0'
            text:
                name: text
                type: str
        """
        self._driver.write_ram(address, text.encode())
