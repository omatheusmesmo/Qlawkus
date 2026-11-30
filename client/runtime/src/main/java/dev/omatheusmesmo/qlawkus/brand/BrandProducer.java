package dev.omatheusmesmo.qlawkus.brand;

import dev.omatheusmesmo.qlawkus.config.BrandConfig;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;

@ApplicationScoped
public class BrandProducer {

    @Produces
    @Singleton
    BrandTokens brandTokens(BrandConfig config) {
        return BrandTokens.of(config);
    }
}
