package dev.omatheusmesmo.qlawkus.tools.google.sheets.deployment;

import java.util.function.BooleanSupplier;

import org.eclipse.microprofile.config.ConfigProvider;

public class IsSheetsEnabled implements BooleanSupplier {

    @Override
    public boolean getAsBoolean() {
        return ConfigProvider.getConfig()
                .getOptionalValue("qlawkus.google.sheets.enabled", Boolean.class)
                .orElse(false);
    }
}
