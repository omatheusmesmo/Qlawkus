package dev.omatheusmesmo.qlawkus.tools.google.calendar.deployment;

import java.util.function.BooleanSupplier;

import org.eclipse.microprofile.config.ConfigProvider;

public class IsCalendarEnabled implements BooleanSupplier {

    @Override
    public boolean getAsBoolean() {
        return ConfigProvider.getConfig()
                .getOptionalValue("qlawkus.google.calendar.enabled", Boolean.class)
                .orElse(false);
    }
}
