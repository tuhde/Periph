_periph_scd40_t = _periph_scd40.read_measurement()
_periph_scd40.m = {'co2_ppm': _periph_scd40_t[0], 'temperature_c': _periph_scd40_t[1], 'humidity_rh': _periph_scd40_t[2]}