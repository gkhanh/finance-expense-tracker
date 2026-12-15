package com.financetracker.identity.avatar;

import java.util.Optional;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

/**
 * Avatars as objects under {@code avatars/} in a private bucket. Browsers still load them through
 * identity-service, so the bucket needs no public access and the headers stay ours.
 */
public class S3AvatarStore implements AvatarStore {

    private static final String PREFIX = "avatars/";

    private final S3Client s3;
    private final String bucket;

    public S3AvatarStore(S3Client s3, String bucket) {
        this.s3 = s3;
        this.bucket = bucket;
    }

    @Override
    public void save(String key, byte[] content) {
        s3.putObject(request -> request.bucket(bucket).key(PREFIX + key), RequestBody.fromBytes(content));
    }

    @Override
    public Optional<byte[]> load(String key) {
        try {
            return Optional.of(s3.getObjectAsBytes(request -> request.bucket(bucket).key(PREFIX + key)).asByteArray());
        } catch (NoSuchKeyException e) {
            return Optional.empty();
        }
    }

    /** S3 answers the same for a key that does not exist, so repeating it is safe. */
    @Override
    public void delete(String key) {
        s3.deleteObject(request -> request.bucket(bucket).key(PREFIX + key));
    }
}
