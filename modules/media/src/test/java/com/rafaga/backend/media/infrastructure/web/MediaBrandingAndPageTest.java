package com.rafaga.backend.media.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rafaga.backend.media.application.dto.MediaAssetDto;
import com.rafaga.backend.media.application.service.MediaService;
import com.rafaga.backend.media.domain.model.AssetStatus;
import com.rafaga.backend.media.domain.model.AssetType;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class MediaBrandingAndPageTest {

    @Test
    void clearBrandingAssetReturnsNoContentAndRejectsInvalidType() throws Exception {
        MediaService mediaService = mock(MediaService.class);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new MediaController(mediaService)).build();

        mvc.perform(delete("/api/media/branding/LOGO"))
                .andExpect(status().isNoContent());
        verify(mediaService).clearBrandingAsset(AssetType.LOGO);

        mvc.perform(delete("/api/media/branding/INVALID"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEDIA_INVALID_ASSET_TYPE"));
    }

    @Test
    void listAssetsPageFiltersAndRejectsInvalidParams() throws Exception {
        MediaService mediaService = mock(MediaService.class);
        UUID id = UUID.randomUUID();
        MediaAssetDto dto = new MediaAssetDto(
                id, "https://img/a.webp", "image/webp", 1234L, 800, 600,
                "READY", "PRODUCT", "2026-12-04T12:00:00Z");
        when(mediaService.listAssetsPage(eq(AssetStatus.READY), eq(AssetType.PRODUCT), eq("a.webp"), any()))
                .thenReturn(new PageImpl<>(List.of(dto), PageRequest.of(0, 20), 1));

        MockMvc mvc = MockMvcBuilders.standaloneSetup(new MediaController(mediaService))
                .setCustomArgumentResolvers(new PageableHandlerMethodArgumentResolver())
                .build();

        mvc.perform(get("/api/media/page")
                        .param("status", "READY")
                        .param("assetType", "PRODUCT")
                        .param("q", "a.webp"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(id.toString()));

        mvc.perform(get("/api/media/page").param("status", "BOGUS"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEDIA_INVALID_STATUS"));

        mvc.perform(get("/api/media/page").param("assetType", "BOGUS"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEDIA_INVALID_ASSET_TYPE"));

        assertThat(dto.assetType()).isEqualTo("PRODUCT");
    }
}
