package com.financetracker.identity.avatar;

import com.financetracker.identity.avatar.AvatarService.StoredAvatar;
import com.financetracker.identity.user.UserController;
import com.financetracker.identity.user.UserResponse;
import com.financetracker.identity.web.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.Duration;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
public class AvatarController {

    /**
     * Even if a file slipped past the type check, the browser will neither guess another type
     * (nosniff) nor run anything in it (no sources allowed, sandboxed like a foreign origin).
     */
    static final String CSP = "default-src 'none'; sandbox";

    private final AvatarService avatars;

    public AvatarController(AvatarService avatars) {
        this.avatars = avatars;
    }

    /** Upload or replace the caller's avatar (multipart field "file", at most 2 MB). */
    @PutMapping(path = "/api/users/me/avatar", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public UserResponse upload(@AuthenticationPrincipal Jwt jwt, @RequestParam("file") MultipartFile file,
                               HttpServletRequest http) throws IOException {
        if (file.isEmpty()) {
            throw ApiException.badRequest("empty_file", "The file is empty.");
        }
        return UserResponse.from(avatars.upload(UserController.currentUserId(jwt), file.getBytes(), http.getRemoteAddr()));
    }

    @DeleteMapping("/api/users/me/avatar")
    public ResponseEntity<Void> remove(@AuthenticationPrincipal Jwt jwt, HttpServletRequest http) {
        avatars.remove(UserController.currentUserId(jwt), http.getRemoteAddr());
        return ResponseEntity.noContent().build();
    }

    /** Public, like profile pictures on most sites; the random key makes URLs unguessable. */
    @GetMapping("/api/avatars/{key}")
    public ResponseEntity<byte[]> get(@PathVariable String key) {
        StoredAvatar avatar = avatars.load(key)
                .orElseThrow(() -> ApiException.notFound("avatar_not_found", "Avatar not found."));
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(avatar.type().mediaType()))
                .cacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable())
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", CSP)
                .body(avatar.content());
    }
}
