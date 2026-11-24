package io.github.lidtol.steambacklog.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Activa las tareas {@code @Scheduled}: el enriquecimiento en segundo plano (EnrichmentService). Con
 * spring.threads.virtual.enabled, Spring las ejecuta en un hilo virtual.
 */
@Configuration
@EnableScheduling
public class SchedulingConfig {}
