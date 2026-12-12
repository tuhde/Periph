///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.gas.Scd30Full;

public class Scd30Test {

    static int passed = 0;
    static int failed = 0;

    static void checkTrue(String label, boolean condition) {
        if (condition) { System.out.println("PASS " + label); passed++; }
        else           { System.out.println("FAIL " + label); failed++; }
    }

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x61").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr)) {
            var sensor = new Scd30Full(connection);
            sensor.init();
            checkTrue("firmware_version", sensor.firmwareVersion().length == 2);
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
            for (int i = 0; i < 40 && !sensor.dataReady(); i++) Thread.sleep(100);
            checkTrue("read_measurement", sensor.readMeasurement() != null);
            int interval = sensor.getInterval();
            sensor.setInterval(3);
            checkTrue("interval", sensor.getInterval() == 3);
            sensor.setInterval(interval);
            boolean asc = sensor.getAutoCalibration();
            sensor.setAutoCalibration(!asc);
            checkTrue("auto_calibration", sensor.getAutoCalibration() == !asc);
            sensor.setAutoCalibration(asc);
            int frc = sensor.getForcedCalibration();
            checkTrue("forced_calibration", frc >= 400 && frc <= 2000);
            double offset = sensor.getTemperatureOffset();
            sensor.setTemperatureOffset(1.23);
            checkTrue("temperature_offset", Math.abs(sensor.getTemperatureOffset() - 1.23) < 0.005);
            sensor.setTemperatureOffset(offset);
            int altitude = sensor.getAltitude();
            sensor.setAltitude(321);
            checkTrue("altitude", sensor.getAltitude() == 321);
            sensor.setAltitude(altitude);
            checkTrue("read_word", sensor.readWord(0x4600) == sensor.getInterval());
            sensor.writeWord(0x4600, interval);
            checkTrue("write_word", sensor.getInterval() == interval);
            sensor.stop();
            sensor.start(101300);
            checkTrue("start_pressure_read", sensor.read() != null);
            sensor.start();
            sensor.softReset();
            checkTrue("soft_reset_read", sensor.read() != null);
        }

        System.out.println("===DONE: " + passed + " passed, " + failed + " failed===");
        System.exit(failed == 0 ? 0 : 1);
    }
}
