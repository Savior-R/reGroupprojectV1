package com.shijiangtai.m3classroom.infrastructure.storage;

import com.shijiangtai.m3classroom.application.port.MaterialObjectStorage;
import com.shijiangtai.shared.domain.DomainException;
import com.shijiangtai.shared.domain.ErrorCode;
import io.minio.BucketExistsArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import java.io.ByteArrayInputStream;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "m3.storage", havingValue = "minio")
public class MinioMaterialObjectStorage implements MaterialObjectStorage {

    private static final Logger log = LoggerFactory.getLogger(MinioMaterialObjectStorage.class);

    private final MinioProperties properties;
    private final MinioClient client;
    private final AtomicBoolean bucketReady = new AtomicBoolean(false);

    public MinioMaterialObjectStorage(MinioProperties properties) {
        this.properties = Objects.requireNonNull(properties, "properties");
        this.client = MinioClient.builder()
                .endpoint(properties.endpoint())
                .credentials(properties.accessKey(), properties.secretKey())
                .build();
        log.info("MinIO 材料存储已启用 endpoint={} bucket={}",
                properties.endpoint(), properties.bucket());
    }

    @Override
    public void put(String objectKey, byte[] content, String contentType) {
        ensureBucket();
        try {
            client.putObject(PutObjectArgs.builder()
                    .bucket(properties.bucket())
                    .object(objectKey)
                    .stream(new ByteArrayInputStream(content), content.length, -1)
                    .contentType(contentType)
                    .build());
            log.debug("minio_material_put object_key={} bytes={}", objectKey, content.length);
        } catch (Exception exception) {
            log.warn("minio_material_put_failed object_key={} cause={}",
                    objectKey, exception.getClass().getSimpleName());
            throw unavailable("材料上传失败", exception);
        }
    }

    @Override
    public void delete(String objectKey) {
        try {
            client.removeObject(RemoveObjectArgs.builder()
                    .bucket(properties.bucket())
                    .object(objectKey)
                    .build());
            log.debug("minio_material_delete object_key={}", objectKey);
        } catch (Exception exception) {
            log.warn("minio_material_delete_failed object_key={} cause={}",
                    objectKey, exception.getClass().getSimpleName());
            throw unavailable("材料删除失败", exception);
        }
    }

    private void ensureBucket() {
        if (bucketReady.get()) {
            return;
        }
        synchronized (bucketReady) {
            if (bucketReady.get()) {
                return;
            }
            try {
                boolean exists = client.bucketExists(BucketExistsArgs.builder()
                        .bucket(properties.bucket())
                        .build());
                if (!exists) {
                    client.makeBucket(MakeBucketArgs.builder()
                            .bucket(properties.bucket())
                            .build());
                    log.info("MinIO 材料存储 bucket 已创建 bucket={}", properties.bucket());
                }
                bucketReady.set(true);
            } catch (Exception exception) {
                log.warn("minio_material_bucket_check_failed bucket={} cause={}",
                        properties.bucket(), exception.getClass().getSimpleName());
                throw unavailable("对象存储不可用", exception);
            }
        }
    }

    private DomainException unavailable(String message, Exception cause) {
        return new DomainException(ErrorCode.SERVICE_UNAVAILABLE,
                message, Map.of("bucket", properties.bucket(), "cause", cause.getClass().getSimpleName()));
    }
}
