package com.streamflix.backend;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class StreamflixBackendApplication {

    public static void main(String[] args) {
        SpringApplication.run(StreamflixBackendApplication.class, args);
    }
}
