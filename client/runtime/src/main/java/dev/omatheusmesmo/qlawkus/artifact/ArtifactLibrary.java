package dev.omatheusmesmo.qlawkus.artifact;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Optional read surface for the authenticated owner's artifact library. */
public interface ArtifactLibrary {

    List<ArtifactHandle> list(String owner) throws IOException;

    Optional<Content> read(UUID id, String owner) throws IOException;

    record Content(ArtifactHandle handle, byte[] bytes) {

        @Override
        public boolean equals(Object other) {
            return other instanceof Content(ArtifactHandle otherHandle, byte[] otherBytes)
                    && Objects.equals(handle, otherHandle)
                    && Arrays.equals(bytes, otherBytes);
        }

        @Override
        public int hashCode() {
            return Objects.hash(handle, Arrays.hashCode(bytes));
        }

        /** The size only, so a log line never carries the content. */
        @Override
        public String toString() {
            return "Content[handle=" + handle
                    + ", bytes=" + (bytes == null ? 0 : bytes.length) + " bytes" + "]";
        }
    }
}
