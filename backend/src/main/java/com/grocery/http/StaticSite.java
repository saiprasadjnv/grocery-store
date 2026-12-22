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
    private static final Map<String, String> SECURITY_HEADERS = Map.of(
            "Strict-Transport-Security", "max-age=31536000",
            "X-Content-Type-Options", "nosniff",
            "X-Frame-Options", "DENY",
            "Referrer-Policy", "strict-origin-when-cross-origin");

    /** A file ready to send: base64 because that is how binary bodies travel through API Gateway. */
    private record Asset(String contentType, String plain, String gzipped) {}

    public record Reply(int status, Map<String, String> headers, String body, boolean base64) {}

    private final Map<String, Asset> cache = new ConcurrentHashMap<>();
    private final Asset config;

    /** The browser app reads these two settings from /config.json to sign admins in. */
    public StaticSite(String region, String userPoolClientId) {
        String json = "{\"region\":\"" + nullToEmpty(region) + "\",\"userPoolClientId\":\"" + nullToEmpty(userPoolClientId) + "\"}";
        this.config = asset("json", json.getBytes(StandardCharsets.UTF_8));
    }

    /** Loads the page during start-up so the first visitor doesn't wait for it. */
    public void prime() {
        find("/index.html");
    }

    public Reply serve(String method, String rawPath, boolean acceptsGzip) {
        if (!method.equals("GET") && !method.equals("HEAD")) return text(405, "Method not allowed");
        String path = rawPath == null || rawPath.isEmpty() || rawPath.equals("/") ? "/index.html" : rawPath;
        if (path.equals("/config.json")) return reply(config, "no-store", acceptsGzip);

        Asset asset = find(path);
        if (asset == null && !isFileName(path)) {
            path = "/index.html"; // any other address opens the app, which shows the right page itself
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

    private static Reply reply(Asset asset, String cacheControl, boolean acceptsGzip) {
        boolean compressed = acceptsGzip && asset.gzipped() != null;
        Map<String, String> headers = new LinkedHashMap<>(SECURITY_HEADERS);
        headers.put("Content-Type", asset.contentType());
        headers.put("Cache-Control", cacheControl);
        headers.put("Vary", "Accept-Encoding");
        if (compressed) headers.put("Content-Encoding", "gzip");
        return new Reply(200, headers, compressed ? asset.gzipped() : asset.plain(), true);
    }

    private static Reply text(int status, String message) {
        Map<String, String> headers = new LinkedHashMap<>(SECURITY_HEADERS);
        headers.put("Content-Type", "text/plain; charset=utf-8");
        headers.put("Cache-Control", "no-store");
        return new Reply(status, headers, message, false);
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value.replaceAll("[^A-Za-z0-9_-]", "");
    }
}
