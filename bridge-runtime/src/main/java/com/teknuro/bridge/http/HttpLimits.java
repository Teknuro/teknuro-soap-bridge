package com.teknuro.bridge.http;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** SPEC §7.2 request body limit, {@code bridge.http.max-body-bytes}. Raising it is an "ask first" change (SPEC §13). */
@ConfigurationProperties("bridge.http")
public record HttpLimits(@DefaultValue("262144") int maxBodyBytes) {}
