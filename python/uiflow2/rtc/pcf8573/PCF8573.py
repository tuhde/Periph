"""
file     PCF8573
time     2026-12-01
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.rtc.pcf8573 import PCF8573Full


class PCF8573:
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
        self._driver = PCF8573Full(connection)

    def set_time(self, month: int, day: int, hour: int, minute: int):
        """
        label:
            en: '%1 set time month %2 day %3 hour %4 minute %5'
        params:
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
        """
        self._driver.set_time(month, day, hour, minute)

    def month(self) -> int:
        """
        label:
            en: '%1 month'
        """
        return self._driver.get_time()[0]

    def day(self) -> int:
        """
        label:
            en: '%1 day'
        """
        return self._driver.get_time()[1]

    def hour(self) -> int:
        """
        label:
            en: '%1 hour'
        """
        return self._driver.get_time()[2]

    def minute(self) -> int:
        """
        label:
            en: '%1 minute'
        """
        return self._driver.get_time()[3]

    def power_failed(self) -> bool:
        """
        label:
            en: '%1 power failed?'
        """
        return self._driver.power_failed()

    def clear_power_failed(self):
        """
        label:
            en: '%1 clear power-fail flag'
        """
        self._driver.clear_power_failed()

    def noda(self) -> bool:
        """
        label:
            en: '%1 NODA (date ignored)?'
        """
        return self._driver.read_flags()[0]

    def sec_level(self) -> bool:
        """
        label:
            en: '%1 SEC output level'
        """
        return self._driver.read_flags()[3]

    def min_level(self) -> bool:
        """
        label:
            en: '%1 MIN output level'
        """
        return self._driver.read_flags()[4]

    def set_alarm(self, month: int, day: int, hour: int, minute: int):
        """
        label:
            en: '%1 set alarm month %2 day %3 hour %4 minute %5'
        params:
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
        """
        self._driver.set_alarm(month, day, hour, minute)

    def alarm_month(self) -> int:
        """
        label:
            en: '%1 alarm month'
        """
        return self._driver.get_alarm()[0]

    def alarm_day(self) -> int:
        """
        label:
            en: '%1 alarm day'
        """
        return self._driver.get_alarm()[1]

    def alarm_hour(self) -> int:
        """
        label:
            en: '%1 alarm hour'
        """
        return self._driver.get_alarm()[2]

    def alarm_minute(self) -> int:
        """
        label:
            en: '%1 alarm minute'
        """
        return self._driver.get_alarm()[3]

    def set_compare_date(self, compare: int):
        """
        label:
            en: '%1 alarm compares date (0/1) %2'
        params:
            compare:
                name: compare
                type: int
                default: '1'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.set_compare_date(bool(compare))

    def alarm_flag(self) -> bool:
        """
        label:
            en: '%1 alarm flag?'
        """
        return self._driver.alarm_flag()

    def clear_alarm_flag(self):
        """
        label:
            en: '%1 clear alarm flag'
        """
        self._driver.clear_alarm_flag()

    def adjust_time(self):
        """
        label:
            en: '%1 round to nearest minute'
        """
        self._driver.adjust_time()

    def reset_prescaler(self):
        """
        label:
            en: '%1 restart seconds'
        """
        self._driver.reset_prescaler()

    def set_day(self, day: int):
        """
        label:
            en: '%1 set day %2'
        params:
            day:
                name: day
                type: int
                default: '1'
                field: number
                max: '31'
                min: '1'
        """
        self._driver.set_day(day)

    def poll_interrupt(self) -> bool:
        """
        label:
            en: '%1 poll & clear alarm'
        """
        return self._driver.poll_interrupt()
