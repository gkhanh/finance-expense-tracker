package com.financetracker.identity.avatar;

import java.util.Optional;

/**
 * Where avatar bytes live. Local disk for now; M5 adds an S3 implementation so that several
 * instances behind a load balancer see the same files.
 */
public interface AvatarStore {

    void save(String key, byte[] content);

    Optional<byte[]> load(String key);

    void delete(String key);
}
