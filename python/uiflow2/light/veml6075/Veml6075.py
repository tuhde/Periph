"""
file     Veml6075
time     2026-12-01
author
email
license  Apache License 2.0
"""

from periph.connection.i2c_auto import I2CConnection
from periph.chips.light.veml6075 import VEML6075Full


class Veml6075:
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

    def __init__(self, bus: int = 0, address: int = 16):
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
                default: '16'
                field: number
        """
        connection = I2CConnection(address, bus=bus)
        self._driver = VEML6075Full(connection)

    def read_uva(self) -> int:
        """
        label:
            en: '%1 UVA (counts)'
        """
        return self._driver.read_uva()

    def read_uvb(self) -> int:
        """
        label:
            en: '%1 UVB (counts)'
        """
        return self._driver.read_uvb()

    def read_uvcomp1(self) -> int:
        """
        label:
            en: '%1 UVcomp1 visible (counts)'
        """
        return self._driver.read_comp()[0]

    def read_uvcomp2(self) -> int:
        """
        label:
            en: '%1 UVcomp2 infrared (counts)'
        """
        return self._driver.read_comp()[1]

    def read_uv_index(self) -> float:
        """
        label:
            en: '%1 UV index'
        """
        return self._driver.read_uv_index()

    def read_uva_irradiance(self) -> float:
        """
        label:
            en: '%1 UVA irradiance (W/m²)'
        """
        return self._driver.read_uva_irradiance()

    def read_uvb_irradiance(self) -> float:
        """
        label:
            en: '%1 UVB irradiance (W/m²)'
        """
        return self._driver.read_uvb_irradiance()

    def set_integration_time(self, milliseconds: int):
        """
        label:
            en: '%1 set integration time (50, 100, 200, 400, 800 ms) %2'
        params:
            milliseconds:
                name: milliseconds
                type: int
                default: '100'
                field: number
                max: '800'
                min: '50'
        """
        self._driver.set_integration_time(milliseconds)

    def get_integration_time(self) -> int:
        """
        label:
            en: '%1 integration time (ms)'
        """
        return self._driver.get_integration_time()

    def set_high_dynamic(self, on: int):
        """
        label:
            en: '%1 high dynamic (0 off, 1 on) %2'
        params:
            on:
                name: on
                type: int
                default: '0'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.set_high_dynamic(bool(on))

    def power_on(self):
        """
        label:
            en: '%1 power on'
        """
        self._driver.power_on()

    def shutdown(self):
        """
        label:
            en: '%1 shut down'
        """
        self._driver.shutdown()

    def set_active_force(self, on: int):
        """
        label:
            en: '%1 active-force mode (0 off, 1 on) %2'
        params:
            on:
                name: on
                type: int
                default: '0'
                field: number
                max: '1'
                min: '0'
        """
        self._driver.set_active_force(bool(on))

    def trigger(self):
        """
        label:
            en: '%1 trigger one measurement'
        """
        self._driver.trigger()

    def set_compensation_coefficients(self, a: float, b: float, c: float, d: float, uva_response: float, uvb_response: float):
        """
        label:
            en: '%1 set UV-index coefficients a %2 b %3 c %4 d %5 UVA response %6 UVB response %7'
        params:
            a:
                name: a
                type: float
                default: '2.22'
                field: number
            b:
                name: b
                type: float
                default: '1.33'
                field: number
            c:
                name: c
                type: float
                default: '2.95'
                field: number
            d:
                name: d
                type: float
                default: '1.74'
                field: number
            uva_response:
                name: uva_response
                type: float
                default: '0.001461'
                field: number
            uvb_response:
                name: uvb_response
                type: float
                default: '0.002591'
                field: number
        """
        self._driver.set_compensation_coefficients(a, b, c, d, uva_response, uvb_response)

    def device_id(self) -> int:
        """
        label:
            en: '%1 device ID'
        """
        return self._driver.device_id()
