package dev.omatheusmesmo.qlawkus.export;

import java.util.SortedMap;
import java.util.TreeMap;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.config.Config;
import org.eclipse.microprofile.config.ConfigValue;

import dev.omatheusmesmo.qlawkus.secrets.KeystoreSecretConfigSourceFactory;
import dev.omatheusmesmo.qlawkus.secrets.SecretPropertyCatalog;

/** The secrets this instance is configured with, read again for each use. */
@ApplicationScoped
public class InstanceSecrets {

    private final Config config;

    @Inject
    InstanceSecrets(Config config) {
        this.config = config;
    }

    /** The settings that hold a secret, and everything the keystore stores, by property name. */
    public SortedMap<String, String> byName() {
        SortedMap<String, String> secrets = new TreeMap<>();
        for (String name : config.getPropertyNames()) {
            ConfigValue value = config.getConfigValue(name);
            boolean secret = SecretPropertyCatalog.isSecret(name)
                    || KeystoreSecretConfigSourceFactory.isKeystore(value.getSourceName());
            if (secret && value.getValue() != null && !value.getValue().isBlank()) {
                secrets.put(name, value.getValue());
            }
        }
        return secrets;
    }
}
