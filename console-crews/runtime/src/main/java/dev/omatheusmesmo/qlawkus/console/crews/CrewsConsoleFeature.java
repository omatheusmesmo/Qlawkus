package dev.omatheusmesmo.qlawkus.console.crews;

import dev.omatheusmesmo.qlawkus.console.ConsoleFeature;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * Announces the Crews page to the console, which then links it from the sidebar.
 */
@ApplicationScoped
public class CrewsConsoleFeature implements ConsoleFeature {

    @Override
    public String name() {
        return "crews";
    }
}
