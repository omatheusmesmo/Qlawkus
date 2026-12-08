package dev.omatheusmesmo.qlawkus.messaging.whatsapp;

import java.util.Optional;

import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;

@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "qlawkus.messaging.whatsapp")
public interface WhatsAppConfig {

    /**
     * WhatsApp Business API access token from Meta Business Suite.
     */
    String accessToken();

    /**
     * WhatsApp Business phone number ID.
     */
    String phoneNumberId();

    /**
     * Webhook verification token configured in Meta Developer Console.
     */
    String verifyToken();

    /**
     * Meta app secret used to verify {@code X-Hub-Signature-256} on webhook deliveries.
     * Store it in the PKCS12 keystore under {@code qlawkus.messaging.whatsapp.app-secret};
     * webhook POST requests fail closed with HTTP 401 when unset or blank.
     */
    Optional<String> appSecret();
}
