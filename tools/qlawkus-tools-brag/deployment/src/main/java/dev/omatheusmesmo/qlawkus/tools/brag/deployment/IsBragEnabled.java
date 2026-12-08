package dev.omatheusmesmo.qlawkus.tools.brag.deployment;

import java.util.function.BooleanSupplier;

import org.eclipse.microprofile.config.ConfigProvider;

public class IsBragEnabled implements BooleanSupplier {

    @Override
    public boolean getAsBoolean() {
        return ConfigProvider.getConfig()
                .getOptionalValue("qlawkus.brag.enabled", Boolean.class)
                .orElse(false);
    }
}
