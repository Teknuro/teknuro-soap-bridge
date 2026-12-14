package com.teknuro.bridge.soap;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * UsernameToken credentials (ADR-0007), from deployment config only ({@code bridge.ws-security.*}, e.g. an
 * environment variable or mounted secret). {@link #toString()} never shows the password.
 */
@ConfigurationProperties("bridge.ws-security")
public record WsSecurityCredentials(String username, String password) {

    @Override
    public String toString() {
        return "WsSecurityCredentials[username=" + username + ", password=***]";
    }
}
