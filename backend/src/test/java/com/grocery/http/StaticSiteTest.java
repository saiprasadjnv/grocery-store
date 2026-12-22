package com.grocery.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.zip.GZIPInputStream;

import org.junit.jupiter.api.Test;

class StaticSiteTest {
    private final StaticSite site = new StaticSite("us-east-2", "client123");

    private static String text(StaticSite.Reply reply) throws Exception {
        byte[] bytes = reply.base64() ? Base64.getDecoder().decode(reply.body()) : reply.body().getBytes(StandardCharsets.UTF_8);
        if ("gzip".equals(reply.headers().get("Content-Encoding")))
            bytes = new GZIPInputStream(new ByteArrayInputStream(bytes)).readAllBytes();
        return new String(bytes, StandardCharsets.UTF_8);
    }

    @Test
    void servesThePageAtTheRootWithoutCaching() throws Exception {
        StaticSite.Reply reply = site.serve("GET", "/", true);
        assertEquals(200, reply.status());
        assertEquals("text/html; charset=utf-8", reply.headers().get("Content-Type"));
        assertEquals("no-cache", reply.headers().get("Cache-Control"));
        assertEquals("gzip", reply.headers().get("Content-Encoding"));
        assertTrue(text(reply).contains("<!doctype html>"));
        assertEquals("nosniff", reply.headers().get("X-Content-Type-Options"));
    }

    @Test
    void fingerprintedAssetsAreCachedForAYear() throws Exception {
        StaticSite.Reply reply = site.serve("GET", "/assets/app-abc123.js", false);
        assertEquals(200, reply.status());
        assertEquals("text/javascript; charset=utf-8", reply.headers().get("Content-Type"));
        assertTrue(reply.headers().get("Cache-Control").contains("immutable"));
        assertNull(reply.headers().get("Content-Encoding"));
        assertTrue(text(reply).contains("test asset"));
    }

    @Test
    void configCarriesTheSignInSettings() throws Exception {
        StaticSite.Reply reply = site.serve("GET", "/config.json", false);
        assertEquals("{\"region\":\"us-east-2\",\"userPoolClientId\":\"client123\"}", text(reply));
        assertEquals("no-store", reply.headers().get("Cache-Control"));
    }

    @Test
    void unknownPagesOpenTheAppButMissingFilesAre404() throws Exception {
        assertTrue(text(site.serve("GET", "/some/page", false)).contains("<!doctype html>"));
        assertEquals(404, site.serve("GET", "/assets/missing.js", false).status());
        assertEquals(404, site.serve("GET", "/favicon.ico", false).status());
    }

    @Test
    void cannotEscapeTheSiteFolder() {
        for (String path : new String[] {"/../com/grocery/Handler.class", "/assets/../../pom.xml", "//etc/passwd.txt", "/..\\secret.txt"}) {
            StaticSite.Reply reply = site.serve("GET", path, false);
            assertEquals(404, reply.status(), path);
            assertFalse(reply.base64());
        }
    }

    @Test
    void onlyReadsAreAllowed() {
        assertEquals(405, site.serve("POST", "/", false).status());
        assertEquals(405, site.serve("DELETE", "/index.html", false).status());
    }
}
