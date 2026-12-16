package com.metro.stockmon;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;

@SpringBootApplication(exclude = {DataSourceAutoConfiguration.class})
public class StockMonApplication {
    public static void main(String[] args) {
        SpringApplication.run(StockMonApplication.class, args);
    }
}
