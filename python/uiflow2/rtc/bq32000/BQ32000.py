"""
file     BQ32000
time     2026-11-28
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.rtc.bq32000 import BQ32000Full


class BQ32000:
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
        self._driver = BQ32000Full(connection)

    def set_datetime(self, year: int, month: int, day: int, weekday: int, hour: int, minute: int, second: int):
        """
        label:
            en: '%1 set date/time year %2 month %3 day %4 weekday (0=Sun) %5 hour %6 minute %7 second %8'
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
                default: '0'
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

    def oscillator_failed(self) -> bool:
        """
        label:
            en: '%1 oscillator failed'
        """
        return self._driver.oscillator_failed()

    def clear_oscillator_fail(self):
        """
        label:
            en: '%1 clear oscillator-fail flag'
        """
        self._driver.clear_oscillator_fail()

    def stop_oscillator(self):
        """
        label:
            en: '%1 stop oscillator'
        """
        self._driver.stop_oscillator()

    def start_oscillator(self):
        """
        label:
            en: '%1 start oscillator'
        """
        self._driver.start_oscillator()

    def set_century(self, enable: int, century: int):
        """
        label:
            en: '%1 set century tracking (0/1) %2 century bit (0/1) %3'
        params:
            enable:
                name: enable
                type: int
                default: '0'
                field: number
                max: '1'
                min: '0'
            century:
                name: century
                type: int
                default: '0'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.set_century(bool(enable), century)

    def century_enabled(self) -> bool:
        """
        label:
            en: '%1 century tracking enabled'
        """
        return self._driver.get_century()[0]

    def century_bit(self) -> int:
        """
        label:
            en: '%1 century bit'
        """
        return self._driver.get_century()[1]

    def set_calibration(self, ppm: float):
        """
        label:
            en: '%1 set calibration (ppm, + slows) %2'
        params:
            ppm:
                name: ppm
                type: float
                default: '0'
                field: number
                max: '63'
                min: '-126'
        """
        self._driver.set_calibration(ppm)

    def calibration(self) -> float:
        """
        label:
            en: '%1 calibration (ppm)'
        """
        return self._driver.get_calibration()

    def set_irq(self, level: int):
        """
        label:
            en: '%1 IRQ level (0/1) %2'
        params:
            level:
                name: level
                type: int
                default: '1'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.set_irq(bool(level))

    def set_calibration_output(self, hz: int):
        """
        label:
            en: '%1 calibration output on IRQ (Hz: 512, 1, 0 = off) %2'
        params:
            hz:
                name: hz
                type: int
                default: '1'
                field: number
                max: '512'
                min: '0'
        """
        self._driver.set_calibration_output(hz or None)

    def enable_trickle_charge(self, fet_bypass: int):
        """
        label:
            en: '%1 enable trickle charge (supercap only) FET bypass (0/1) %2'
        params:
            fet_bypass:
                name: fet_bypass
                type: int
                default: '0'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.enable_trickle_charge(bool(fet_bypass))

    def disable_trickle_charge(self):
        """
        label:
            en: '%1 disable trickle charge'
        """
        self._driver.disable_trickle_charge()

    def read_register(self, reg: int) -> int:
        """
        label:
            en: '%1 read register (0x00-0x09) %2'
        params:
            reg:
                name: reg
                type: int
                default: '7'
                field: number
                max: '9'
                min: '0'
        """
        return self._driver.read_register(reg)

    def write_register(self, reg: int, value: int):
        """
        label:
            en: '%1 write register (0x00-0x09) %2 value %3'
        params:
            reg:
                name: reg
                type: int
                default: '7'
                field: number
                max: '9'
                min: '0'
            value:
                name: value
                type: int
                default: '0'
                field: number
                max: '255'
                min: '0'
        """
        self._driver.write_register(reg, value)
