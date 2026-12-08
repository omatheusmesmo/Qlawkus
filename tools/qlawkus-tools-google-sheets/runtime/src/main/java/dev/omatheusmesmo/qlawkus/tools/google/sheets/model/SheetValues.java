package dev.omatheusmesmo.qlawkus.tools.google.sheets.model;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record SheetValues(
        String range,
        String majorDimension,
        List<List<String>> values) {
}
