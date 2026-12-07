package com.trippulse.comms;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class AiCommunicationApplication {

    public static void main(String[] args) {
        SpringApplication.run(AiCommunicationApplication.class, args);
    }
}
