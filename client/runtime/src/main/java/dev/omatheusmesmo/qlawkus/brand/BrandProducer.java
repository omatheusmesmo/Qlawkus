package dev.omatheusmesmo.qlawkus.brand;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;

import dev.omatheusmesmo.qlawkus.config.BrandConfig;

@ApplicationScoped
public class BrandProducer {

    @Produces
    @Singleton
    BrandTokens brandTokens(BrandConfig config) {
        return BrandTokens.of(config);
    }
}
