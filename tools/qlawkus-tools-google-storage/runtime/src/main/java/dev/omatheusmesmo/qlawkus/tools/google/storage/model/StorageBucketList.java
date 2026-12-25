package dev.omatheusmesmo.qlawkus.tools.google.storage.model;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record StorageBucketList(
        List<StorageBucket> items) {
}
