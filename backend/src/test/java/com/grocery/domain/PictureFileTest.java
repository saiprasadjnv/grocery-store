package com.grocery.domain;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;

import org.junit.jupiter.api.Test;

import com.grocery.error.ApiException;

class PictureFileTest {
    private static final byte[] JPEG = bytes(0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10, 'J', 'F', 'I', 'F');
    private static final byte[] PNG = bytes(0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00);
    private static final byte[] WEBP = bytes('R', 'I', 'F', 'F', 0x24, 0x00, 0x00, 0x00, 'W', 'E', 'B', 'P', 'V', 'P', '8', ' ');

    private static byte[] bytes(int... values) {
        byte[] out = new byte[values.length];
        for (int i = 0; i < values.length; i++) out[i] = (byte) values[i];
        return out;
    }

    private static String base64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }

    private static ApiException refused(String data) {
        ApiException e = assertThrows(ApiException.class, () -> PictureFile.decode(data));
        assertEquals(400, e.status);
        return e;
    }

    @Test
    void theTypeComesFromTheBytesThemselves() {
        PictureFile jpeg = PictureFile.decode(base64(JPEG));
        assertEquals(PictureFile.Type.JPEG, jpeg.type());
        assertEquals("image/jpeg", jpeg.type().contentType());
        assertEquals("jpg", jpeg.type().extension());
        assertArrayEquals(JPEG, jpeg.bytes());

        assertEquals(PictureFile.Type.PNG, PictureFile.decode(base64(PNG)).type());
        assertEquals("image/webp", PictureFile.decode(base64(WEBP)).type().contentType());
    }

    @Test
    void anythingThatIsNotAPictureIsRefused() {
        for (byte[] notAPicture : new byte[][] {
                "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8),
                "<svg xmlns=\"http://www.w3.org/2000/svg\"/>".getBytes(StandardCharsets.UTF_8),
                "GIF89a".getBytes(StandardCharsets.UTF_8),
                bytes('R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'A', 'V', 'E'), // a sound file shares WebP's first bytes
                bytes(0xFF, 0xD8),
                bytes(0x00)}) {
            assertTrue(refused(base64(notAPicture)).getMessage().contains("Only JPEG, PNG and WebP"), Arrays.toString(notAPicture));
        }
    }

    @Test
    void missingOrGarbledDataIsRefused() {
        assertTrue(refused(null).getMessage().contains("'data' is required"));
        assertTrue(refused("").getMessage().contains("'data' is required"));
        assertTrue(refused("not base64 !!").getMessage().contains("base64"));
    }

    @Test
    void picturesOverOneMegabyteAreRefused() {
        byte[] atLimit = Arrays.copyOf(JPEG, PictureFile.MAX_BYTES);
        assertEquals(PictureFile.MAX_BYTES, PictureFile.decode(base64(atLimit)).bytes().length);

        byte[] overLimit = Arrays.copyOf(JPEG, PictureFile.MAX_BYTES + 1);
        assertTrue(refused(base64(overLimit)).getMessage().contains("too large"));
        assertTrue(refused("A".repeat(5_000_000)).getMessage().contains("too large")); // refused before decoding
    }
}
