package com.grocery.http;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.GZIPOutputStream;

/**
 * Serves the built Vue app, which is packaged inside this jar under /static. Shipping the website
 * and the API as one unit means they can never be out of step, and the shop needs no separate
 * web hosting. Files are read once and kept in memory, already compressed.
 */
public final class StaticSite {
    private static final Map<String, String> CONTENT_TYPES = Map.ofEntries(
            Map.entry("html", "text/html; charset=utf-8"),
            Map.entry("js", "text/javascript; charset=utf-8"),
            Map.entry("css", "text/css; charset=utf-8"),
            Map.entry("json", "application/json; charset=utf-8"),
            Map.entry("webmanifest", "application/manifest+json"),
            Map.entry("txt", "text/plain; charset=utf-8"),
            Map.entry("svg", "image/svg+xml"),
            Map.entry("png", "image/png"),
            Map.entry("jpg", "image/jpeg"),
            Map.entry("webp", "image/webp"),
            Map.entry("ico", "image/x-icon"),
            Map.entry("woff2", "font/woff2"));
    private static final Set<String> COMPRESSIBLE = Set.of("html", "js", "css", "json", "webmanifest", "txt", "svg");
    private static final String ADMIN_PAGE = "/admin/index.html";

    /** A file ready to send: base64 because that is how binary bodies travel through API Gateway. */
    private record Asset(String contentType, String plain, String gzipped) {}

    public record Reply(int status, Map<String, String> headers, String body, boolean base64) {}

    private final Map<String, Asset> cache = new ConcurrentHashMap<>();
    private final Map<String, String> securityHeaders;
    private final Asset config;

    /**
     * The browser reads /config.json to learn where to sign people in: the Region, and the Cognito
     * app client for admins and the one for customers. None of these are secrets.
     */
    public StaticSite(String region, String adminClientId, String customerClientId) {
        String json = "{\"region\":\"" + safe(region) + "\",\"adminClientId\":\"" + safe(adminClientId)
                + "\",\"customerClientId\":\"" + safe(customerClientId) + "\"}";
        this.config = asset("json", json.getBytes(StandardCharsets.UTF_8));
        this.securityHeaders = Map.of(
                "Strict-Transport-Security", "max-age=31536000",
                "X-Content-Type-Options", "nosniff",
                "X-Frame-Options", "DENY",
                "Referrer-Policy", "strict-origin-when-cross-origin",
                // Only this site's own scripts may run, and the pages may only talk to this site and
                // to Cognito. Sign-in tokens live in the browser, so this limits what an injected
                // script could do with them.
                "Content-Security-Policy", "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; "
                        + "img-src 'self' data: https:; connect-src 'self' https://cognito-idp." + safe(region) + ".amazonaws.com; "
                        + "object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'none'");
    }

    /** Loads the pages during start-up so the first visitor doesn't wait for them. */
    public void prime() {
        find("/index.html");
        find(ADMIN_PAGE);
    }

    public Reply serve(String method, String rawPath, boolean acceptsGzip) {
        if (!method.equals("GET") && !method.equals("HEAD")) return text(405, "Method not allowed");
        String path = rawPath == null || rawPath.isEmpty() || rawPath.equals("/") ? "/index.html" : rawPath;
        if (path.equals("/config.json")) return reply(config, "no-store", acceptsGzip);

        Asset asset = find(path);
        if (asset == null && !isFileName(path)) {
            // Any other address opens an app, which shows the right page itself: the admin app
            // for /admin, the shop for everything else.
            path = path.equals("/admin") || path.startsWith("/admin/") ? ADMIN_PAGE : "/index.html";
            asset = find(path);
        }
        if (asset == null) return text(404, "Not found");
        // Vite puts a fingerprint in the names of files under /assets, so those can be cached forever.
        String cacheControl = path.startsWith("/assets/") ? "public, max-age=31536000, immutable" : "no-cache";
        return reply(asset, cacheControl, acceptsGzip);
    }

    private Asset find(String path) {
        if (!isFileName(path) || path.contains("..") || path.contains("//") || path.contains("\\")) return null;
        Asset cached = cache.get(path);
        if (cached != null) return cached;
        try (InputStream in = StaticSite.class.getResourceAsStream("/static" + path)) {
            if (in == null) return null;
            Asset loaded = asset(path.substring(path.lastIndexOf('.') + 1), in.readAllBytes());
            cache.put(path, loaded);
            return loaded;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static boolean isFileName(String path) {
        return path.substring(path.lastIndexOf('/') + 1).contains(".");
    }

    private static Asset asset(String extension, byte[] bytes) {
        String type = CONTENT_TYPES.getOrDefault(extension.toLowerCase(), "application/octet-stream");
        Base64.Encoder base64 = Base64.getEncoder();
        String gzipped = COMPRESSIBLE.contains(extension.toLowerCase()) ? base64.encodeToString(gzip(bytes)) : null;
        return new Asset(type, base64.encodeToString(bytes), gzipped);
    }

    private static byte[] gzip(byte[] bytes) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(out)) {
            gz.write(bytes);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    private Reply reply(Asset asset, String cacheControl, boolean acceptsGzip) {
        boolean compressed = acceptsGzip && asset.gzipped() != null;
        Map<String, String> headers = new LinkedHashMap<>(securityHeaders);
        headers.put("Content-Type", asset.contentType());
        headers.put("Cache-Control", cacheControl);
        headers.put("Vary", "Accept-Encoding");
        if (compressed) headers.put("Content-Encoding", "gzip");
        return new Reply(200, headers, compressed ? asset.gzipped() : asset.plain(), true);
    }

    private Reply text(int status, String message) {
        Map<String, String> headers = new LinkedHashMap<>(securityHeaders);
        headers.put("Content-Type", "text/plain; charset=utf-8");
        headers.put("Cache-Control", "no-store");
        return new Reply(status, headers, message, false);
    }

    private static String safe(String value) {
        return value == null ? "" : value.replaceAll("[^A-Za-z0-9_-]", "");
    }
}
