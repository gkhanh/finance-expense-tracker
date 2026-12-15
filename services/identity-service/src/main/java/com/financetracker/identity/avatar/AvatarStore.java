package com.financetracker.identity.avatar;

import java.util.Optional;

/**
 * Where avatar bytes live: a local folder, or S3 when several instances must see the same files.
 * {@link AvatarStoreConfig} chooses.
 */
public interface AvatarStore {

    void save(String key, byte[] content);

    Optional<byte[]> load(String key);

    void delete(String key);
}
