package com.financetracker.identity.avatar;

import com.financetracker.identity.config.IdentityProperties;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Stores avatars as files named by their key. Keys are validated before they reach this class. */
@Component
public class FileSystemAvatarStore implements AvatarStore {

    private final Path directory;

    public FileSystemAvatarStore(IdentityProperties properties) throws IOException {
        this.directory = Path.of(properties.avatars().directory()).toAbsolutePath().normalize();
        Files.createDirectories(directory);
    }

    @Override
    public void save(String key, byte[] content) {
        try {
            // Write to a temp file, then rename: a reader never sees a half-written image.
            Path temp = Files.createTempFile(directory, "upload-", ".tmp");
            Files.write(temp, content);
            Files.move(temp, resolve(key), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public Optional<byte[]> load(String key) {
        try {
            return Optional.of(Files.readAllBytes(resolve(key)));
        } catch (NoSuchFileException e) {
            return Optional.empty();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void delete(String key) {
        try {
            Files.deleteIfExists(resolve(key));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Defence in depth: even a bad key can never point outside the avatar directory. */
    private Path resolve(String key) {
        Path path = directory.resolve(key).normalize();
        if (!path.getParent().equals(directory)) {
            throw new IllegalArgumentException("Invalid avatar key");
        }
        return path;
    }
}
