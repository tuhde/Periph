"""
file     PCF8563
time     2026-12-01
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.rtc.pcf8563 import PCF8563Full


class PCF8563:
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

    def __init__(self, bus: int = 0, address: int = 81):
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
                default: '81'
                field: number
        """
        connection = I2CConnection(address, bus=bus)
        self._driver = PCF8563Full(connection)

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

    def clock_valid(self) -> bool:
        """
        label:
            en: '%1 clock valid? (voltage-low flag clear)'
        """
        return self._driver.clock_valid()

    def clear_vl(self):
        """
        label:
            en: '%1 clear voltage-low flag'
        """
        self._driver.clear_vl()

    def stop(self):
        """
        label:
            en: '%1 stop clock'
        """
        self._driver.stop()

    def start(self):
        """
        label:
            en: '%1 start clock'
        """
        self._driver.start()

    def set_alarm(self, minute: int, hour: int, day: int, weekday: int):
        """
        label:
            en: '%1 set alarm (-1 = ignore) minute %2 hour %3 day %4 weekday %5'
        params:
            minute:
                name: minute
                type: int
                default: '-1'
                field: number
                max: '59'
                min: '-1'
            hour:
                name: hour
                type: int
                default: '-1'
                field: number
                max: '23'
                min: '-1'
            day:
                name: day
                type: int
                default: '-1'
                field: number
                max: '31'
                min: '-1'
            weekday:
                name: weekday
                type: int
                default: '-1'
                field: number
                max: '6'
                min: '-1'
        """
        self._driver.set_alarm(*[None if v < 0 else v for v in (minute, hour, day, weekday)])

    def alarm_minute(self) -> int:
        """
        label:
            en: '%1 alarm minute (-1 = ignored)'
        """
        value = self._driver.get_alarm()[0]
        return -1 if value is None else value

    def alarm_hour(self) -> int:
        """
        label:
            en: '%1 alarm hour (-1 = ignored)'
        """
        value = self._driver.get_alarm()[1]
        return -1 if value is None else value

    def alarm_day(self) -> int:
        """
        label:
            en: '%1 alarm day (-1 = ignored)'
        """
        value = self._driver.get_alarm()[2]
        return -1 if value is None else value

    def alarm_weekday(self) -> int:
        """
        label:
            en: '%1 alarm weekday (-1 = ignored)'
        """
        value = self._driver.get_alarm()[3]
        return -1 if value is None else value

    def disable_alarm(self):
        """
        label:
            en: '%1 disable alarm'
        """
        self._driver.disable_alarm()

    def configure_timer(self, value: int, source: int, pulsed: int):
        """
        label:
            en: '%1 start timer value %2 source (0=4096Hz 1=64Hz 2=1Hz 3=1/60Hz) %3 pulsed (0/1) %4'
        params:
            value:
                name: value
                type: int
                default: '10'
                field: number
                max: '255'
                min: '1'
            source:
                name: source
                type: int
                default: '2'
                field: number
                max: '3'
                min: '0'
            pulsed:
                name: pulsed
                type: int
                default: '0'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.configure_timer(value, ('4096hz', '64hz', '1hz', '1_60hz')[source], bool(pulsed))

    def disable_timer(self):
        """
        label:
            en: '%1 stop timer'
        """
        self._driver.disable_timer()

    def read_timer(self) -> int:
        """
        label:
            en: '%1 timer counter'
        """
        return self._driver.read_timer()

    def set_clock_output(self, frequency_hz: int):
        """
        label:
            en: '%1 CLKOUT frequency (Hz: 32768, 1024, 32, 1; 0 = off) %2'
        params:
            frequency_hz:
                name: frequency_hz
                type: int
                default: '32768'
                field: number
        """
        self._driver.set_clock_output(None if frequency_hz == 0 else frequency_hz)

    def set_century(self, value: int):
        """
        label:
            en: '%1 century bit (0/1) %2'
        params:
            value:
                name: value
                type: int
                default: '0'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.set_century(value)

    def alarm_flag(self) -> bool:
        """
        label:
            en: '%1 alarm flag?'
        """
        return self._driver.alarm_flag()

    def timer_flag(self) -> bool:
        """
        label:
            en: '%1 timer flag?'
        """
        return self._driver.timer_flag()

    def clear_alarm_flag(self):
        """
        label:
            en: '%1 clear alarm flag'
        """
        self._driver.clear_alarm_flag()

    def clear_timer_flag(self):
        """
        label:
            en: '%1 clear timer flag'
        """
        self._driver.clear_timer_flag()

    def enable_interrupt(self, source: int):
        """
        label:
            en: '%1 enable interrupt source (8=alarm 4=timer) %2'
        params:
            source:
                name: source
                type: int
                default: '8'
                field: number
                max: '12'
                min: '0'
        """
        self._driver.enable_interrupt(source)

    def disable_interrupt(self, source: int):
        """
        label:
            en: '%1 disable interrupt source (8=alarm 4=timer) %2'
        params:
            source:
                name: source
                type: int
                default: '8'
                field: number
                max: '12'
                min: '0'
        """
        self._driver.disable_interrupt(source)

    def poll_interrupt(self) -> int:
        """
        label:
            en: '%1 poll interrupt flags (8=alarm 4=timer)'
        """
        return self._driver.poll_interrupt()
