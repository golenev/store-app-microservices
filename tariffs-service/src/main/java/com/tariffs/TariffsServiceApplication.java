package com.tariffs;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Точка запуска сервиса: подключает компоненты приложения и его HTTP API. */
@SpringBootApplication
public class TariffsServiceApplication {
    /**
     * Запускает Spring Boot с аргументами командной строки. Spring находит и подключает компоненты в корневом
     * пакете сервиса и его подпакетах.
     *
     * @param args аргументы командной строки для запуска Spring Boot
     */
    public static void main(String[] args) {
        SpringApplication.run(TariffsServiceApplication.class, args);
    }
}
