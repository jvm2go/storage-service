package com.teletronics.storage.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Enables {@code @Scheduled} jobs (cleanup of crashed uploads). */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
