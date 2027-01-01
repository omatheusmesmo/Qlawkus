package dev.omatheusmesmo.qlawkus.console.auth;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;

import io.quarkus.vertx.http.security.HttpSecurity;

/**
 * Separates authentication mechanisms by path when form login is active: {@code /console/*} accepts
 * only form authentication (refusing HTTP Basic so browsers never cache Basic credentials for console
 * pages), while login, first-run setup, logout, and static console assets remain publicly reachable.
 * {@code /api/*} is left open to both HTTP Basic (for scripts and curl) and the console session cookie.
 */
@ApplicationScoped
public class ConsoleFormSecurity {

    void configure(@Observes HttpSecurity http) {
        http.path("/console/login", "/console/logout").form().permit();
        http.path(
                "/console/first-run",
                "/console/app.css",
                "/console/favicon.svg",
                "/console/theme.js",
                "/console/console.js",
                "/console/confirm.js",
                "/console/time.js",
                "/console/htmx.min.js",
                "/console/chat.js",
                "/console/chat-voice.js",
                "/console/config.js",
                "/console/mcp.js",
                "/console/specialists.js",
                "/console/heartbeat.js",
                "/console/voice.js",
                "/console/voice-orb.js",
                "/console/voice-capture.js",
                "/console/skill-install.js",
                "/console/crews.js",
                "/console/terminals.js",
                "/console/fonts/*").permit();
        http.path("/console", "/console/*").form().authenticated();
    }
}
