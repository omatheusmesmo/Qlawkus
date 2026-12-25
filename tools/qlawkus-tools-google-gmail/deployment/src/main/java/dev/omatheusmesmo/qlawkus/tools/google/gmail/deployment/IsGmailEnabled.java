package dev.omatheusmesmo.qlawkus.tools.google.gmail.deployment;

import java.util.function.BooleanSupplier;

import org.eclipse.microprofile.config.ConfigProvider;

public class IsGmailEnabled implements BooleanSupplier {

    @Override
    public boolean getAsBoolean() {
        return ConfigProvider.getConfig()
                .getOptionalValue("qlawkus.google.gmail.enabled", Boolean.class)
                .orElse(false);
    }
}
