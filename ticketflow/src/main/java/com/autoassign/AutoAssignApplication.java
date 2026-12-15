package com.autoassign;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class AutoAssignApplication {
    public static void main(String[] args) {
        SpringApplication.run(AutoAssignApplication.class, args);
    }
}
