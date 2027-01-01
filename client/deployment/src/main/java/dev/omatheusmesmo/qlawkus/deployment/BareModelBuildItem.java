package dev.omatheusmesmo.qlawkus.deployment;

import io.quarkus.builder.item.MultiBuildItem;

/**
 * A bean that may inject a chat or embedding model of a provider by its name. Every other such injection is refused, so a
 * new client cannot skip redaction, the usage totals or the spending limit.
 */
public final class BareModelBuildItem extends MultiBuildItem {

    private final String beanClass;

    public BareModelBuildItem(String beanClass) {
        this.beanClass = beanClass;
    }

    public String beanClass() {
        return beanClass;
    }
}
