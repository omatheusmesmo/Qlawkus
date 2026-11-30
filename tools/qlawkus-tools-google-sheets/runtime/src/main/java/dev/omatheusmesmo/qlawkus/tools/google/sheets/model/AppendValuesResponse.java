package dev.omatheusmesmo.qlawkus.tools.google.sheets.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record AppendValuesResponse(
        Updates updates
) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Updates(
            String updatedRange,
            int updatedRows
    ) {
    }
}
