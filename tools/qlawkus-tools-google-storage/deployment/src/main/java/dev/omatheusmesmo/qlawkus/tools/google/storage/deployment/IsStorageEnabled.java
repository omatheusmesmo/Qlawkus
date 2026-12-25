package dev.omatheusmesmo.qlawkus.tools.google.storage.deployment;

import java.util.function.BooleanSupplier;

import org.eclipse.microprofile.config.ConfigProvider;

public class IsStorageEnabled implements BooleanSupplier {

    @Override
    public boolean getAsBoolean() {
        return ConfigProvider.getConfig()
                .getOptionalValue("qlawkus.google.storage.enabled", Boolean.class)
                .orElse(false);
    }
}
