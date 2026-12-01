package com.rafaga.backend.media.infrastructure.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.rafaga.backend.media.application.port.out.ObjectStorage;
import java.io.InputStream;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class FakeObjectStorageTest {

    @Test
    void supportsFullLifecycleAndIsolationByTenantPrefix() throws Exception {
        FakeObjectStorage storage = new FakeObjectStorage();

        ObjectStorage.PresignedUpload presigned =
                storage.createUploadUrl("tenants/acme/u1.png", "image/png", Duration.ofMinutes(5));
        assertThat(presigned.uploadUrl()).contains("tenants/acme/u1.png");
        assertThat(presigned.uploadKey()).isEqualTo("tenants/acme/u1.png");

        storage.upload("tenants/acme/a.webp", new byte[]{1, 2, 3}, "image/webp");
        storage.upload("tenants/other/b.webp", new byte[]{9}, "image/webp");

        assertThat(storage.exists("tenants/acme/a.webp")).isTrue();
        assertThat(storage.exists("tenants/acme/missing.webp")).isFalse();

        try (InputStream in = storage.download("tenants/acme/a.webp")) {
            assertThat(in.readAllBytes()).containsExactly(1, 2, 3);
        }

        ObjectStorage.Metadata meta = storage.getMetadata("tenants/acme/a.webp");
        assertThat(meta.contentType()).isEqualTo("image/webp");
        assertThat(meta.sizeBytes()).isEqualTo(3L);

        assertThat(storage.listByTenantPrefix("acme"))
                .extracting(ObjectStorage.Key::key)
                .containsExactly("tenants/acme/a.webp");

        storage.delete("tenants/acme/a.webp");
        assertThat(storage.exists("tenants/acme/a.webp")).isFalse();

        assertThatThrownBy(() -> storage.download("tenants/acme/a.webp"))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("NoSuchKey");
        assertThatThrownBy(() -> storage.getMetadata("tenants/acme/a.webp"))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("NoSuchKey");
    }
}
