package com.grocery.store;

import com.grocery.domain.PictureFile;

import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * Product pictures live in a private S3 bucket. Only this function writes to it; shoppers load
 * pictures from a separate read-only address (see infra/lib/constructs/pictures.ts).
 *
 * A picture's file name never changes and is never reused, so browsers may keep a picture for a
 * year. Changing a product's picture means uploading a new file and dropping the old one.
 */
public class PictureStore {
    private static final String FOLDER = "products/";

    private final S3Client s3;
    private final String bucket;
    private final String baseUrl;

    public PictureStore(String bucket, String baseUrl) {
        this.bucket = bucket;
        this.baseUrl = baseUrl == null ? "" : baseUrl;
        this.s3 = S3Client.builder().httpClient(UrlConnectionHttpClient.create()).build();
    }

    /** A picture's address is this, a slash, and its file name. */
    public String baseUrl() {
        return baseUrl;
    }

    public void save(String fileName, PictureFile file) {
        s3.putObject(b -> b.bucket(bucket).key(FOLDER + fileName)
                        .contentType(file.type().contentType())
                        .cacheControl("public, max-age=31536000, immutable"),
                RequestBody.fromBytes(file.bytes()));
    }

    /** Removes a picture's file. A failure here only leaves an unused file behind, so it is not an error. */
    public void delete(String fileName) {
        try {
            s3.deleteObject(b -> b.bucket(bucket).key(FOLDER + fileName));
        } catch (RuntimeException e) {
            System.err.println("Could not delete picture " + fileName + " (ignored): " + e.getMessage());
        }
    }
}
