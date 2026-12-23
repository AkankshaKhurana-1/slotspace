package dev.slotspace.service.storage;

import java.io.IOException;
import java.io.InputStream;
import java.util.regex.Pattern;

/**
 * Where uploaded bytes live. Nothing here is reachable from the web by itself:
 * every read goes through a controller that decides who is asking, so a local
 * folder or a bucket must never be exposed directly.
 */
public interface FileStore {

    /** Keys are made by the application, never taken from a file's own name. */
    Pattern KEY = Pattern.compile("(photos|documents)/[0-9a-f-]{36}(-s)?\\.(jpg|png|pdf)");

    void put(String key, byte[] content, String contentType);

    /** @throws java.io.FileNotFoundException when nothing is stored under the key */
    InputStream open(String key) throws IOException;

    /** Deleting something already gone is not an error. */
    void delete(String key);

    static String checked(String key) {
        if (key == null || !KEY.matcher(key).matches()) {
            throw new IllegalArgumentException("Not a storage key");
        }
        return key;
    }
}
