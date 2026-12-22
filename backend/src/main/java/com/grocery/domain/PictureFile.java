package com.grocery.domain;

import java.util.Base64;

import com.grocery.error.ApiException;

/**
 * An uploaded product picture that has been checked: it is small enough, and its first bytes say
 * it really is a JPEG, PNG or WebP image. The type comes from the bytes, never from what the
 * sender claims, so nothing that isn't a picture can be stored and served as one.
 */
public record PictureFile(byte[] bytes, Type type) {
    /** The admin page shrinks pictures before uploading, so a real one is far below this. */
    public static final int MAX_BYTES = 1_000_000;

    /**
     * How long an upload request may be. The picture travels as base64 text, a third longer than
     * the file itself. This leaves room for a picture somewhat over the limit, so that it gets
     * the clear "too large" answer below instead of a bare "request too large".
     */
    public static final int MAX_REQUEST_CHARS = 2_000_000;

    public enum Type {
        JPEG("image/jpeg", "jpg"),
        PNG("image/png", "png"),
        WEBP("image/webp", "webp");

        private final String contentType;
        private final String extension;

        Type(String contentType, String extension) {
            this.contentType = contentType;
            this.extension = extension;
        }

        public String contentType() {
            return contentType;
        }

        public String extension() {
            return extension;
        }
    }

    /** Reads a picture sent as base64 text. Anything that is not an acceptable picture is a 400. */
    public static PictureFile decode(String base64) {
        if (base64 == null || base64.isEmpty()) throw new ApiException(400, "'data' is required: the picture, base64-encoded.");
        if (base64.length() > MAX_BYTES / 3 * 4 + 4) throw tooLarge();
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(base64);
        } catch (IllegalArgumentException e) {
            throw new ApiException(400, "'data' must be the picture, base64-encoded.");
        }
        if (bytes.length > MAX_BYTES) throw tooLarge();
        Type type = typeOf(bytes);
        if (type == null) throw new ApiException(400, "Only JPEG, PNG and WebP pictures can be uploaded.");
        return new PictureFile(bytes, type);
    }

    private static ApiException tooLarge() {
        return new ApiException(400, "This picture is too large. The limit is 1 MB.");
    }

    /** The image type the leading bytes identify, or null if they are not one we accept. */
    static Type typeOf(byte[] b) {
        if (starts(b, 0xFF, 0xD8, 0xFF)) return Type.JPEG;
        if (starts(b, 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A)) return Type.PNG;
        if (starts(b, 'R', 'I', 'F', 'F') && b.length >= 12 && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') return Type.WEBP;
        return null;
    }

    private static boolean starts(byte[] bytes, int... signature) {
        if (bytes.length < signature.length) return false;
        for (int i = 0; i < signature.length; i++) {
            if ((bytes[i] & 0xFF) != signature[i]) return false;
        }
        return true;
    }
}
