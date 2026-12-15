package com.financetracker.identity.avatar;

import static org.assertj.core.api.Assertions.assertThat;

import com.financetracker.identity.support.TestProperties;
import java.net.URI;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

/** One contract, both implementations: the folder and S3 (a mock server speaking its protocol). */
class AvatarStoreTest {

    private static final String KEY = "0123456789abcdef0123456789abcdef.png";
    private static final GenericContainer<?> S3 = new GenericContainer<>("adobe/s3mock:5.2.3")
            .withExposedPorts(9090).waitingFor(Wait.forListeningPort());

    private static List<AvatarStore> stores;

    @BeforeAll
    static void start() throws Exception {
        S3.start();
        S3Client client = S3Client.builder()
                .httpClientBuilder(UrlConnectionHttpClient.builder())
                .endpointOverride(URI.create("http://localhost:" + S3.getMappedPort(9090)))
                .region(Region.EU_CENTRAL_1)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")))
                .forcePathStyle(true)
                .build();
        client.createBucket(request -> request.bucket("test"));
        stores = List.of(new FileSystemAvatarStore(TestProperties.defaults()), new S3AvatarStore(client, "test"));
    }

    @AfterAll
    static void stop() {
        S3.stop();
    }

    static Stream<AvatarStore> stores() {
        return stores.stream();
    }

    @ParameterizedTest
    @MethodSource("stores")
    void savesReplacesAndDeletes(AvatarStore store) {
        store.save(KEY, new byte[] {1, 2, 3});
        assertThat(store.load(KEY)).contains(new byte[] {1, 2, 3});

        store.save(KEY, new byte[] {4});
        assertThat(store.load(KEY)).contains(new byte[] {4});

        store.delete(KEY);
        assertThat(store.load(KEY)).isEmpty();
        store.delete(KEY);   // again: no error
    }
}
