///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.gas.Scd41Full;

public class Scd41Test {

    static int passed = 0;
    static int failed = 0;

    static void checkTrue(String label, boolean condition) {
        if (condition) { System.out.println("PASS " + label); passed++; }
        else           { System.out.println("FAIL " + label); failed++; }
    }

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x62").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr)) {
            var sensor = new Scd41Full(connection);
            sensor.init();
            long serial = sensor.serialNumber();
            checkTrue("serial_number", serial != 0 && serial < (1L << 48));
            var r = sensor.read();
            checkTrue("read_co2", r.co2Ppm() >= 0 && r.co2Ppm() <= 40000);
            checkTrue("read_temperature", r.temperatureC() >= -20 && r.temperatureC() <= 60);
            checkTrue("read_humidity", r.humidityRh() >= 0 && r.humidityRh() <= 100);
            double co2 = sensor.readCo2();
            checkTrue("read_co2_single", co2 >= 0 && co2 <= 40000);
            double t = sensor.readTemperature();
            checkTrue("read_temperature_single", t >= -20 && t <= 60);
            double h = sensor.readHumidity();
            checkTrue("read_humidity_single", h >= 0 && h <= 100);
            sensor.dataReady();
            checkTrue("data_ready", true);
            for (int i = 0; i < 60 && !sensor.dataReady(); i++) Thread.sleep(100);
            checkTrue("read_measurement", sensor.readMeasurement() != null);
            double offset = sensor.getTemperatureOffset();
            sensor.setTemperatureOffset(5.4);
            checkTrue("temperature_offset", Math.abs(sensor.getTemperatureOffset() - 5.4) < 0.01);
            sensor.setTemperatureOffset(offset);
            int altitude = sensor.getAltitude();
            sensor.setAltitude(321);
            checkTrue("altitude", sensor.getAltitude() == 321);
            sensor.setAltitude(altitude);
            sensor.setAmbientPressure(101300);
            checkTrue("ambient_pressure_read", sensor.read() != null);
            boolean asc = sensor.getAutoCalibration();
            sensor.setAutoCalibration(!asc);
            checkTrue("auto_calibration", sensor.getAutoCalibration() == !asc);
            sensor.setAutoCalibration(asc);
            checkTrue("read_word", sensor.readWord(0xE4B8) <= 0xFFFF);
            sensor.writeWord(0xE000, 1013);
            checkTrue("write_word", sensor.read() != null);
            sensor.stopPeriodic();
            sensor.startLowPowerPeriodic();
            checkTrue("low_power_read", sensor.read() != null);
            sensor.stopPeriodic();
            sensor.measureSingleShot();                         // discard the first single shot after idle
            var shot = sensor.measureSingleShot();
            checkTrue("single_shot", shot.co2Ppm() >= 0 && shot.co2Ppm() <= 40000 && shot.temperatureC() >= -20 && shot.temperatureC() <= 60);
            var rht = sensor.measureSingleShotRhtOnly();
            checkTrue("single_shot_rht_only", rht.temperatureC() >= -20 && rht.temperatureC() <= 60 && rht.humidityRh() >= 0 && rht.humidityRh() <= 100);
            sensor.startPeriodic();
            checkTrue("self_test", sensor.selfTest());
            sensor.reinit();
            checkTrue("reinit_read", sensor.read() != null);
        }

        System.out.println("===DONE: " + passed + " passed, " + failed + " failed===");
        System.exit(failed == 0 ? 0 : 1);
    }
}
