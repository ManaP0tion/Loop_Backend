package com.loop.loop_backend;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;

@SpringBootApplication
@EnableAsync
public class LoopBackendApplication {

    public static void main(String[] args) {
        SpringApplication.run(LoopBackendApplication.class, args);
    }

}
