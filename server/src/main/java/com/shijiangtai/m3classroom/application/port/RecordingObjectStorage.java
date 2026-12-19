package com.shijiangtai.m3classroom.application.port;

import java.time.Duration;
import java.util.List;

public interface RecordingObjectStorage {

    MultipartUpload createMultipart(String objectKey, String contentType);

    String presignPart(String objectKey, String uploadId, int partNumber, Duration ttl);

    void completeMultipart(String objectKey, String uploadId, List<PartEtag> parts);

    void abortMultipart(String objectKey, String uploadId);

    String presignGet(String objectKey, Duration ttl);

    /**
     * Presigned GET URL reachable by internal services (for example the Python evaluation
     * worker). The default keeps in-memory / test adapters using their normal URL; MinIO signs
     * this URL against its internal endpoint instead of the browser-facing public endpoint.
     */
    default String presignInternalGet(String objectKey, Duration ttl) {
        return presignGet(objectKey, ttl);
    }

    ObjectStat stat(String objectKey);

    void delete(String objectKey);

    record MultipartUpload(String uploadId, String objectKey, long partSize) {
    }

    record PartEtag(int partNumber, String etag) {
    }

    record ObjectStat(long size, String contentType) {
    }
}
