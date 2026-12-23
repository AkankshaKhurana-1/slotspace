package dev.slotspace.config;

import dev.slotspace.service.storage.FileStore;
import dev.slotspace.service.storage.LocalFileStore;
import dev.slotspace.service.storage.S3FileStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.file.Path;
import java.util.stream.Stream;

/** Chooses the file store, and refuses to start on a setting it cannot honour. */
@Configuration
public class StorageConfig {

    private static final Logger log = LoggerFactory.getLogger(StorageConfig.class);

    @Bean
    public FileStore fileStore(SlotSpaceProperties properties) {
        SlotSpaceProperties.Storage storage = properties.getStorage();
        switch (storage.getProvider()) {
            case "local" -> {
                log.info("Uploads are stored on this machine under {}",
                        Path.of(storage.getLocalPath()).toAbsolutePath().normalize());
                return new LocalFileStore(Path.of(storage.getLocalPath()));
            }
            case "s3" -> {
                SlotSpaceProperties.Storage.S3 s3 = storage.getS3();
                if (Stream.of(s3.getBucket(), s3.getRegion(), s3.getAccessKey(), s3.getSecretKey())
                        .anyMatch(String::isBlank)) {
                    throw new IllegalStateException("SLOTSPACE_STORAGE_PROVIDER=s3 needs S3_BUCKET, "
                            + "S3_REGION, S3_ACCESS_KEY and S3_SECRET_KEY.");
                }
                log.info("Uploads are stored in S3 bucket {}", s3.getBucket());
                return new S3FileStore(s3);
            }
            default -> throw new IllegalStateException("Unknown SLOTSPACE_STORAGE_PROVIDER \""
                    + storage.getProvider() + "\": use local or s3.");
        }
    }
}
