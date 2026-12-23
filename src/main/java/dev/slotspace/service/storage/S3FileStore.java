package dev.slotspace.service.storage;

import dev.slotspace.config.SlotSpaceProperties;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.time.Duration;

/** A private bucket on S3 or anything that speaks its protocol. */
public class S3FileStore implements FileStore, AutoCloseable {

    private final S3Client s3;
    private final String bucket;

    public S3FileStore(SlotSpaceProperties.Storage.S3 p) {
        this.bucket = p.getBucket();
        S3ClientBuilder builder = S3Client.builder()
                .region(Region.of(p.getRegion()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(p.getAccessKey(), p.getSecretKey())))
                .httpClientBuilder(UrlConnectionHttpClient.builder()
                        .connectionTimeout(Duration.ofSeconds(5))
                        .socketTimeout(Duration.ofSeconds(30)));
        if (!p.getEndpoint().isBlank()) {
            // Other providers rarely resolve bucket-name subdomains.
            builder.endpointOverride(URI.create(p.getEndpoint())).forcePathStyle(true);
        }
        this.s3 = builder.build();
    }

    @Override
    public void put(String key, byte[] content, String contentType) {
        s3.putObject(b -> b.bucket(bucket).key(FileStore.checked(key)).contentType(contentType),
                RequestBody.fromBytes(content));
    }

    @Override
    public InputStream open(String key) throws IOException {
        try {
            return s3.getObject(b -> b.bucket(bucket).key(FileStore.checked(key)));
        } catch (NoSuchKeyException e) {
            throw new FileNotFoundException(key);
        }
    }

    @Override
    public void delete(String key) {
        s3.deleteObject(b -> b.bucket(bucket).key(FileStore.checked(key)));
    }

    @Override
    public void close() {
        s3.close();
    }
}
