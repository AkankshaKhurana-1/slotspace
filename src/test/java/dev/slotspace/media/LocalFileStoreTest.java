package dev.slotspace.media;

import dev.slotspace.service.storage.LocalFileStore;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.FileNotFoundException;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalFileStoreTest {

    private static final String KEY = "documents/3f2b8c1e-0000-4000-8000-000000000001.pdf";

    @TempDir Path root;

    @Test
    @DisplayName("what goes in comes out, until it is deleted")
    void roundTrip() throws Exception {
        LocalFileStore store = new LocalFileStore(root);
        store.put(KEY, new byte[]{1, 2, 3}, "application/pdf");
        try (var in = store.open(KEY)) {
            assertThat(in.readAllBytes()).containsExactly(1, 2, 3);
        }
        store.delete(KEY);
        store.delete(KEY);
        assertThatThrownBy(() -> store.open(KEY)).isInstanceOf(FileNotFoundException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"../secrets.pdf", "documents/../../etc/passwd", "/etc/passwd",
            "documents/lease.pdf", "other/3f2b8c1e-0000-4000-8000-000000000001.pdf",
            "documents/3f2b8c1e-0000-4000-8000-000000000001.html"})
    @DisplayName("only keys the application makes are ever touched")
    void refusesOtherPaths(String key) {
        LocalFileStore store = new LocalFileStore(root);
        assertThatThrownBy(() -> store.open(key)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.put(key, new byte[0], "x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.delete(key)).isInstanceOf(IllegalArgumentException.class);
    }
}
