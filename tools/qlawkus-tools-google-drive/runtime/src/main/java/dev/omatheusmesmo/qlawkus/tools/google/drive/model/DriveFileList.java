package dev.omatheusmesmo.qlawkus.tools.google.drive.model;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record DriveFileList(
        String nextPageToken,
        List<DriveFile> files) {
}
