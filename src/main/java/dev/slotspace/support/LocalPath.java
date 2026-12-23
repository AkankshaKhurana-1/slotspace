package dev.slotspace.support;

/** Keeps a redirect on this site when where to go came from outside. */
public final class LocalPath {

    private LocalPath() {
    }

    public static String or(String path, String fallback) {
        boolean local = path != null && path.startsWith("/") && !path.startsWith("//")
                && path.chars().noneMatch(c -> c == '\\' || c < ' ');
        return local ? path : fallback;
    }
}
