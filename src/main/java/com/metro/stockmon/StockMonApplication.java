package com.metro.stockmon;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;

import java.nio.file.Files;
import java.nio.file.Path;

@SpringBootApplication(exclude = {DataSourceAutoConfiguration.class})
public class StockMonApplication {
    public static void main(String[] args) {
        if (System.getProperty("java.awt.headless") == null) {
            System.setProperty("java.awt.headless", "true");
        }
        configureSqliteTmpDir();
        SpringApplication.run(StockMonApplication.class, args);
    }

    /**
     * Ensures sqlite-jdbc extracts its native library (.so/.dll) into a writable/executable
     * directory inside APP_DATA_DIR/tmp instead of /tmp (which is often mounted noexec on Linux servers).
     */
    private static void configureSqliteTmpDir() {
        if (System.getProperty("org.sqlite.tmpdir") != null) {
            return;
        }
        try {
            String dataDir = System.getenv("APP_DATA_DIR");
            if ((dataDir == null || dataDir.isBlank()) && Files.isRegularFile(Path.of(".env"))) {
                for (String line : Files.readAllLines(Path.of(".env"))) {
                    String trimmed = line.trim();
                    if (trimmed.startsWith("APP_DATA_DIR=")) {
                        dataDir = trimmed.substring("APP_DATA_DIR=".length()).trim();
                        break;
                    }
                }
            }
            if (dataDir == null || dataDir.isBlank()) {
                dataDir = "./data";
            }
            Path sqliteTmp = Path.of(dataDir).resolve("tmp").toAbsolutePath().normalize();
            Files.createDirectories(sqliteTmp);
            System.setProperty("org.sqlite.tmpdir", sqliteTmp.toString());
        } catch (Exception ignored) {
            // Fallback to default java.io.tmpdir if directory creation fails
        }
    }
}
