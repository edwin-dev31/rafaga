package com.rafaga.backend.media.infrastructure.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.rafaga.backend.media.application.port.out.ObjectStorage;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.exception.SdkServiceException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.AbortableInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Object;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

class R2ObjectStorageTest {

    @Test
    void constructorFailsFastWhenCredentialsMissingAndSucceedsWhenConfigured() {
        assertThatThrownBy(() -> new R2ObjectStorage(
                "", "key", "secret", "bucket", Duration.ofSeconds(1), Duration.ofSeconds(2)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new R2ObjectStorage(
                "acc", " ", "secret", "bucket", Duration.ofSeconds(1), Duration.ofSeconds(2)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new R2ObjectStorage(
                "acc", "key", "", "bucket", Duration.ofSeconds(1), Duration.ofSeconds(2)))
                .isInstanceOf(IllegalStateException.class);

        R2ObjectStorage configured = new R2ObjectStorage(
                "acc-1", "key-1", "secret-1", "rafaga-media", Duration.ofSeconds(1), Duration.ofSeconds(2));
        assertThat(configured).isNotNull();
    }

    @Test
    void createUploadUrlPresignsPutObject() throws Exception {
        S3Client s3 = mock(S3Client.class);
        S3Presigner presigner = mock(S3Presigner.class);
        PresignedPutObjectRequest presigned = mock(PresignedPutObjectRequest.class);
        when(presigned.url()).thenReturn(URI.create("https://acc.r2.cloudflarestorage.com/rafaga-media/k1").toURL());
        when(presigner.presignPutObject(any(PutObjectPresignRequest.class))).thenReturn(presigned);

        R2ObjectStorage storage = new R2ObjectStorage(s3, presigner, "rafaga-media");
        ObjectStorage.PresignedUpload upload = storage.createUploadUrl("tenants/t1/k1", "image/png", Duration.ofMinutes(5));

        assertThat(upload.uploadUrl()).isEqualTo("https://acc.r2.cloudflarestorage.com/rafaga-media/k1");
        assertThat(upload.uploadKey()).isEqualTo("tenants/t1/k1");
        assertThat(upload.expiresAt()).isNotNull();
    }

    @Test
    void uploadDownloadAndDeleteDelegateToS3Client() throws Exception {
        S3Client s3 = mock(S3Client.class);
        S3Presigner presigner = mock(S3Presigner.class);
        R2ObjectStorage storage = new R2ObjectStorage(s3, presigner, "rafaga-media");

        storage.upload("tenants/t1/img.webp", new byte[]{1, 2, 3}, "image/webp");
        ArgumentCaptor<PutObjectRequest> putCaptor = ArgumentCaptor.forClass(PutObjectRequest.class);
        verify(s3).putObject(putCaptor.capture(), any(RequestBody.class));
        assertThat(putCaptor.getValue().bucket()).isEqualTo("rafaga-media");
        assertThat(putCaptor.getValue().key()).isEqualTo("tenants/t1/img.webp");
        assertThat(putCaptor.getValue().cacheControl()).isEqualTo("public, max-age=31536000, immutable");

        ResponseInputStream<GetObjectResponse> responseStream = new ResponseInputStream<>(
                GetObjectResponse.builder().contentType("image/webp").build(),
                AbortableInputStream.create(new ByteArrayInputStream(new byte[]{4, 5})));
        when(s3.getObject(any(GetObjectRequest.class))).thenReturn(responseStream);
        try (InputStream downloaded = storage.download("tenants/t1/img.webp")) {
            assertThat(downloaded.readAllBytes()).containsExactly(4, 5);
        }

        storage.delete("tenants/t1/img.webp");
        verify(s3).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test
    void existsHandlesFoundNoSuchKey404AndRethrows500() {
        S3Client s3 = mock(S3Client.class);
        S3Presigner presigner = mock(S3Presigner.class);
        R2ObjectStorage storage = new R2ObjectStorage(s3, presigner, "rafaga-media");

        when(s3.headObject(any(HeadObjectRequest.class))).thenReturn(HeadObjectResponse.builder().build());
        assertThat(storage.exists("k1")).isTrue();

        when(s3.headObject(any(HeadObjectRequest.class)))
                .thenThrow(NoSuchKeyException.builder().message("missing").build());
        assertThat(storage.exists("k2")).isFalse();

        when(s3.headObject(any(HeadObjectRequest.class)))
                .thenThrow(SdkServiceException.builder().statusCode(404).message("not found").build());
        assertThat(storage.exists("k3")).isFalse();

        when(s3.headObject(any(HeadObjectRequest.class)))
                .thenThrow(SdkServiceException.builder().statusCode(500).message("boom").build());
        assertThatThrownBy(() -> storage.exists("k4")).isInstanceOf(SdkServiceException.class);
    }

    @Test
    void getMetadataAndListByTenantPrefixHandlePagination() {
        S3Client s3 = mock(S3Client.class);
        S3Presigner presigner = mock(S3Presigner.class);
        R2ObjectStorage storage = new R2ObjectStorage(s3, presigner, "rafaga-media");

        when(s3.headObject(any(HeadObjectRequest.class)))
                .thenReturn(HeadObjectResponse.builder().contentType("image/webp").contentLength(1024L).build());
        ObjectStorage.Metadata meta = storage.getMetadata("k1");
        assertThat(meta.contentType()).isEqualTo("image/webp");
        assertThat(meta.sizeBytes()).isEqualTo(1024L);

        ListObjectsV2Response page1 = ListObjectsV2Response.builder()
                .contents(S3Object.builder().key("tenants/acme/a.webp").build())
                .nextContinuationToken("tok-2")
                .build();
        ListObjectsV2Response page2 = ListObjectsV2Response.builder()
                .contents(S3Object.builder().key("tenants/acme/b.webp").build())
                .nextContinuationToken(null)
                .build();
        when(s3.listObjectsV2(any(ListObjectsV2Request.class))).thenReturn(page1, page2);

        List<ObjectStorage.Key> keys = storage.listByTenantPrefix("acme");
        assertThat(keys).extracting(ObjectStorage.Key::key)
                .containsExactly("tenants/acme/a.webp", "tenants/acme/b.webp");
        verify(s3, times(2)).listObjectsV2(any(ListObjectsV2Request.class));
    }
}
