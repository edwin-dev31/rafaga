package com.rafaga.backend.media.domain.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ProcessingResultTest {

    @Test
    void equalsHashCodeAndToStringHandleByteArraysAndFields() {
        ProcessingResult a = new ProcessingResult(new byte[]{1, 2}, "image/webp", 100, 80, 2L, true, null, null);
        ProcessingResult b = new ProcessingResult(new byte[]{1, 2}, "image/webp", 100, 80, 2L, true, null, null);
        ProcessingResult diffBytes = new ProcessingResult(new byte[]{9}, "image/webp", 100, 80, 2L, true, null, null);
        ProcessingResult diffWidth = new ProcessingResult(new byte[]{1, 2}, "image/webp", 99, 80, 2L, true, null, null);
        ProcessingResult diffFail = new ProcessingResult(null, null, 0, 0, 0L, false, "err", "CODE");

        assertThat(a).isEqualTo(a);
        assertThat(a).isEqualTo(b);
        assertThat(a.hashCode()).isEqualTo(b.hashCode());
        assertThat(a).isNotEqualTo("not-a-result");
        assertThat(a).isNotEqualTo(diffBytes);
        assertThat(a).isNotEqualTo(diffWidth);
        assertThat(a).isNotEqualTo(diffFail);
        assertThat(a.toString()).contains("image/webp").contains("width=100");
        assertThat(diffFail.toString()).contains("CODE");
    }
}
