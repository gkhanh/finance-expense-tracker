package com.financetracker.identity.avatar;

import com.financetracker.identity.config.IdentityProperties;
import java.io.IOException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.services.s3.S3Client;

@Configuration
class AvatarStoreConfig {

    @Bean
    AvatarStore avatarStore(IdentityProperties properties) throws IOException {
        IdentityProperties.Avatars config = properties.avatars();
        if (config.inS3()) {
            S3Client s3 = S3Client.builder().httpClientBuilder(UrlConnectionHttpClient.builder()).build();
            return new S3AvatarStore(s3, config.s3Bucket());
        }
        return new FileSystemAvatarStore(properties);
    }
}
