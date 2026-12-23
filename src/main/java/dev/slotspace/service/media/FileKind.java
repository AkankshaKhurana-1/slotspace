package dev.slotspace.service.media;

import java.util.Arrays;
import java.util.Optional;

/** What a file is, judged by its first bytes. Its name and declared type are only claims. */
public enum FileKind {

    JPEG("jpg", "image/jpeg", 0xFF, 0xD8, 0xFF),
    PNG("png", "image/png", 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A),
    PDF("pdf", "application/pdf", '%', 'P', 'D', 'F', '-');

    private final String extension;
    private final String contentType;
    private final int[] signature;

    FileKind(String extension, String contentType, int... signature) {
        this.extension = extension;
        this.contentType = contentType;
        this.signature = signature;
    }

    public static Optional<FileKind> of(byte[] content) {
        return Arrays.stream(values()).filter(k -> k.matches(content)).findFirst();
    }

    private boolean matches(byte[] content) {
        if (content.length < signature.length) {
            return false;
        }
        for (int i = 0; i < signature.length; i++) {
            if ((content[i] & 0xFF) != signature[i]) {
                return false;
            }
        }
        return true;
    }

    public boolean isImage() { return this != PDF; }
    public String extension() { return extension; }
    public String contentType() { return contentType; }
}
