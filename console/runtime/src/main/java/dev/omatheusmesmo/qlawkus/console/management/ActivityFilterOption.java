package dev.omatheusmesmo.qlawkus.console.management;

import io.quarkus.qute.TemplateData;

/**
 * Selectable option for the Activity page filter dropdowns.
 */
@TemplateData
public record ActivityFilterOption(String value, String label, boolean selected) {
}
