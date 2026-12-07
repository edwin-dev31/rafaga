package com.rafaga.backend.media.application.service.handler;

import com.rafaga.backend.media.application.dto.ConfirmBatch;
import com.rafaga.backend.media.application.dto.MediaAssetDto;
import com.rafaga.backend.media.application.dto.UploadBatch;
import com.rafaga.backend.media.application.exception.MediaNotFoundException;
import com.rafaga.backend.media.application.exception.MediaValidationException;
import com.rafaga.backend.media.application.port.out.MediaRepository;
import com.rafaga.backend.media.application.port.out.ObjectStorage;
import com.rafaga.backend.media.domain.model.AssetStatus;
import com.rafaga.backend.media.domain.model.MediaAsset;
import com.rafaga.backend.media.domain.service.ImageProcessor;
import com.rafaga.backend.media.domain.service.ProcessingResult;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class MediaUploadHandler {
    private final MediaRepository repository;
    private final ObjectStorage objectStorage;
    private final ImageProcessor imageProcessor;
    private final Clock clock;

    public MediaUploadHandler(
            MediaRepository repository,
            ObjectStorage objectStorage,
            ImageProcessor imageProcessor,
            Clock clock) {
        this.repository = repository;
        this.objectStorage = objectStorage;
        this.imageProcessor = imageProcessor;
        this.clock = clock;
    }

    public UploadBatch.Response requestUploadBatch(
            String tenantId,
            List<UploadBatch.Request> items,
            int presignExpiryMinutes,
            long maxOutputSizeBytes) {
        int size = items.size();
        validateBatchSize(size, "Batch size must be between 1 and 8, got " + size);

        List<UploadBatch.ItemResponse> responses = new ArrayList<>();
        int accepted = 0;
        int rejected = 0;

        for (UploadBatch.Request item : items) {
            if (!repository.reserveQuota(tenantId, maxOutputSizeBytes)) {
                responses.add(new UploadBatch.ItemResponse("REJECTED", null, null, null, null,
                        new UploadBatch.Error("MEDIA_QUOTA_EXCEEDED",
                                "La imagen excede la cuota disponible del tenant")));
                rejected++;
                continue;
            }

            UUID assetId = UUID.randomUUID();
            String ulid = UUID.randomUUID().toString().replace("-", "");
            String extension = MediaAssetMapper.extractExtension(item.contentType());
            String uploadKey = "tenants/" + tenantId + "/uploads/" + assetId + "/" + ulid + "." + extension;
            Instant now = Instant.now(clock);
            Instant expiresAt = now.plus(Duration.ofMinutes(presignExpiryMinutes));

            MediaAsset asset = new MediaAsset(assetId, tenantId, uploadKey, expiresAt,
                    maxOutputSizeBytes, item.contentType(), item.assetType(), now);
            repository.save(asset);

            ObjectStorage.PresignedUpload presigned = objectStorage.createUploadUrl(
                    uploadKey, item.contentType(), Duration.ofMinutes(presignExpiryMinutes));

            responses.add(new UploadBatch.ItemResponse("PENDING", assetId, uploadKey,
                    presigned.uploadUrl(), presigned.expiresAt(), null));
            accepted++;
        }

        return new UploadBatch.Response(responses, new UploadBatch.Summary(size, accepted, rejected));
    }

    public ConfirmBatch.Response confirmUploadBatch(
            String tenantId,
            List<UUID> assetIds,
            long maxInputSizeBytes,
            long maxOutputSizeBytes,
            String publicBaseUrl) {
        int size = assetIds.size();
        validateBatchSize(size, "Batch size must be between 1 and 8, got " + size);

        List<UUID> uniqueIds = assetIds.stream().distinct().toList();
        validateBatchSize(uniqueIds.size(),
                "Batch size must be between 1 and 8 after deduplication, got " + uniqueIds.size());

        List<ConfirmBatch.ItemResponse> results = new ArrayList<>();
        int ready = 0;
        int failed = 0;

        for (UUID assetId : uniqueIds) {
            ConfirmBatch.ItemResponse item = confirmBatchItem(
                    tenantId, assetId, maxInputSizeBytes, maxOutputSizeBytes, publicBaseUrl);
            results.add(item);
            if (item.error() == null) {
                ready++;
            } else {
                failed++;
            }
        }

        String message = MediaAssetMapper.buildConfirmMessage(ready, failed, size);
        return new ConfirmBatch.Response(message, results, new ConfirmBatch.Summary(size, ready, failed));
    }

    public void confirmPendingAssetStrict(String tenantId, MediaAsset asset, long maxInputSizeBytes) {
        Outcome outcome = processPendingAsset(tenantId, asset, maxInputSizeBytes);
        if (!outcome.ready()) {
            throw new MediaValidationException(outcome.errorCode(), outcome.errorMessage());
        }
    }

    private ConfirmBatch.ItemResponse confirmBatchItem(
            String tenantId,
            UUID assetId,
            long maxInputSizeBytes,
            long maxOutputSizeBytes,
            String publicBaseUrl) {
        MediaAsset asset = repository.findById(assetId, tenantId)
                .orElseThrow(() -> new MediaNotFoundException("MediaAsset", assetId));

        if (asset.getStatus() != AssetStatus.PENDING) {
            return new ConfirmBatch.ItemResponse(assetId, asset.getStatus().name(), null,
                    new ConfirmBatch.Error("MEDIA_NOT_PENDING",
                            "El asset ya está en estado " + asset.getStatus().name() + ", no se puede reconfirmar",
                            null, null));
        }

        Outcome outcome = processPendingAsset(tenantId, asset, maxInputSizeBytes);
        if (outcome.ready()) {
            MediaAssetDto dto = MediaAssetMapper.toDto(asset, publicBaseUrl);
            return new ConfirmBatch.ItemResponse(assetId, "READY", dto, null);
        }
        return new ConfirmBatch.ItemResponse(assetId, "FAILED", null,
                new ConfirmBatch.Error(
                        outcome.errorCode(),
                        outcome.errorMessage(),
                        outcome.actualSizeBytes(),
                        outcome.actualSizeBytes() != null ? maxOutputSizeBytes : null));
    }

    private Outcome processPendingAsset(String tenantId, MediaAsset asset, long maxInputSizeBytes) {
        UUID assetId = asset.getId();
        String finalObjectKey = null;
        try {
            if (!objectStorage.exists(asset.getUploadKey())) {
                repository.failPendingAsset(assetId, tenantId, "Staging object not found");
                return Outcome.failed("MEDIA_STAGING_MISSING", "El objeto de staging no existe", null);
            }

            ObjectStorage.Metadata metadata = objectStorage.getMetadata(asset.getUploadKey());
            if (metadata.sizeBytes() > maxInputSizeBytes) {
                objectStorage.delete(asset.getUploadKey());
                repository.failPendingAsset(assetId, tenantId, "Input size exceeds limit");
                return Outcome.failed("MEDIA_INPUT_TOO_LARGE",
                        "El archivo supera el límite de entrada de " + maxInputSizeBytes + " bytes", null);
            }

            try (InputStream stream = objectStorage.download(asset.getUploadKey())) {
                ProcessingResult processingResult = imageProcessor.process(stream, asset.getDeclaredContentType());
                if (!processingResult.success()) {
                    objectStorage.delete(asset.getUploadKey());
                    repository.failPendingAsset(assetId, tenantId, processingResult.failureReason());
                    return Outcome.failed(
                            processingResult.failureCode(),
                            processingResult.failureReason(),
                            processingResult.sizeBytes());
                }

                finalObjectKey = MediaAssetMapper.generateFinalObjectKey(asset);
                objectStorage.upload(finalObjectKey, processingResult.optimizedBytes(), "image/webp");

                asset.markReady(finalObjectKey, processingResult.width(), processingResult.height(),
                        processingResult.sizeBytes(), Instant.now(clock));
                repository.save(asset);
                repository.commitQuotaUsage(tenantId, asset.getReservedBytes(), processingResult.sizeBytes());

                deleteQuietly(asset.getUploadKey());
                return Outcome.ok();
            }
        } catch (MediaValidationException e) {
            deleteQuietly(finalObjectKey);
            throw e;
        } catch (Exception e) {
            deleteQuietly(finalObjectKey);
            repository.failPendingAsset(assetId, tenantId, e.getMessage());
            return Outcome.failed("MEDIA_PROCESSING_ERROR", e.getMessage(), null);
        }
    }

    private void deleteQuietly(String objectKey) {
        if (objectKey == null) {
            return;
        }
        try {
            objectStorage.delete(objectKey);
        } catch (Exception ignored) {
            // Non-fatal: orphan cleanup job reconciles leftovers asynchronously
        }
    }

    private static void validateBatchSize(int size, String message) {
        if (size < 1 || size > 8) {
            throw new MediaValidationException("MEDIA_BATCH_SIZE_INVALID", message);
        }
    }

    private record Outcome(boolean ready, String errorCode, String errorMessage, Long actualSizeBytes) {
        private static Outcome ok() {
            return new Outcome(true, null, null, null);
        }

        private static Outcome failed(String code, String message, Long actualSizeBytes) {
            return new Outcome(false, code, message, actualSizeBytes);
        }
    }
}
