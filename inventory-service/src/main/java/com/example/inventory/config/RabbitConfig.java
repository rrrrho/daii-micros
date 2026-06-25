package com.example.inventory.config;

import org.springframework.amqp.core.Queue;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitConfig {

    public static final String QUEUE_NAME = "stock-service.requests";

    @Bean
    public Queue stockRequestsQueue() {
        return new Queue(QUEUE_NAME, true);
    }
}
