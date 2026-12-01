package com.rafaga.backend.media.infrastructure.storage;

import static org.assertj.core.api.Assertions.assertThat;

import com.rafaga.backend.media.domain.service.ProcessingResult;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class DefaultImageProcessorTest {

    private DefaultImageProcessor newProcessor(int maxEdge, int minEdge, long maxOutput, long maxInput) {
        DefaultImageProcessor processor = new DefaultImageProcessor();
        ReflectionTestUtils.setField(processor, "maxEdgePixels", maxEdge);
        ReflectionTestUtils.setField(processor, "minEdgePixels", minEdge);
        ReflectionTestUtils.setField(processor, "webpQuality", 85);
        ReflectionTestUtils.setField(processor, "webpQualityStep", 10);
        ReflectionTestUtils.setField(processor, "webpQualityFloor", 60);
        ReflectionTestUtils.setField(processor, "maxOutputSizeBytes", maxOutput);
        ReflectionTestUtils.setField(processor, "maxInputSizeBytes", maxInput);
        return processor;
    }

    private byte[] encodeImage(int width, int height, String format, int imageType) throws IOException {
        BufferedImage img = new BufferedImage(width, height, imageType);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.ORANGE);
        g.fillRect(0, 0, width, height);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, format, out);
        return out.toByteArray();
    }

    @Test
    void rejectsOversizedInputTooSmallBytesInvalidMagicAndContentTypeMismatch() throws Exception {
        DefaultImageProcessor processor = newProcessor(4096, 64, 5_000_000L, 100L);

        ProcessingResult tooLarge = processor.process(new ByteArrayInputStream(new byte[101]), "image/png");
        assertThat(tooLarge.success()).isFalse();
        assertThat(tooLarge.failureCode()).isEqualTo("MEDIA_INPUT_TOO_LARGE");

        ProcessingResult tooSmall = processor.process(new ByteArrayInputStream(new byte[5]), "image/png");
        assertThat(tooSmall.success()).isFalse();
        assertThat(tooSmall.failureCode()).isEqualTo("MEDIA_INVALID_FORMAT");

        ProcessingResult badMagic = processor.process(new ByteArrayInputStream(new byte[20]), "image/png");
        assertThat(badMagic.success()).isFalse();
        assertThat(badMagic.failureCode()).isEqualTo("MEDIA_INVALID_FORMAT");

        byte[] webpHeader = new byte[]{'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P', 0, 0};
        ProcessingResult mismatch = processor.process(new ByteArrayInputStream(webpHeader), "image/png");
        assertThat(mismatch.success()).isFalse();
        assertThat(mismatch.failureCode()).isEqualTo("MEDIA_CONTENT_TYPE_MISMATCH");

        DefaultImageProcessor normal = newProcessor(4096, 64, 5_000_000L, 10_000_000L);
        byte[] jpeg = encodeImage(100, 100, "jpg", BufferedImage.TYPE_INT_RGB);
        ProcessingResult jpegAsPng = normal.process(new ByteArrayInputStream(jpeg), "image/png");
        assertThat(jpegAsPng.success()).isFalse();
        assertThat(jpegAsPng.failureCode()).isEqualTo("MEDIA_CONTENT_TYPE_MISMATCH");
    }

    @Test
    void rejectsTooSmallDimensionsTooManyPixelsAndCorruptBody() throws Exception {
        DefaultImageProcessor processor = newProcessor(100, 64, 5_000_000L, 10_000_000L);

        byte[] tinyPng = encodeImage(32, 32, "png", BufferedImage.TYPE_INT_RGB);
        ProcessingResult tiny = processor.process(new ByteArrayInputStream(tinyPng), "image/png");
        assertThat(tiny.success()).isFalse();
        assertThat(tiny.failureCode()).isEqualTo("MEDIA_IMAGE_TOO_SMALL");

        byte[] hugePng = encodeImage(120, 120, "png", BufferedImage.TYPE_INT_RGB);
        ProcessingResult huge = processor.process(new ByteArrayInputStream(hugePng), "image/png");
        assertThat(huge.success()).isFalse();
        assertThat(huge.failureCode()).isEqualTo("MEDIA_IMAGE_TOO_LARGE");

        byte[] corruptPng = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4, 5, 6};
        ProcessingResult corrupt = processor.process(new ByteArrayInputStream(corruptPng), "image/png");
        assertThat(corrupt.success()).isFalse();
        assertThat(corrupt.failureCode()).isEqualTo("MEDIA_INVALID_FORMAT");
    }

    @Test
    void processesValidImagesResizesLandscapeAndPortraitAndHandlesOutputLimit() throws Exception {
        DefaultImageProcessor processor = newProcessor(120, 32, 5_000_000L, 10_000_000L);

        byte[] alphaPng = encodeImage(80, 80, "png", BufferedImage.TYPE_INT_ARGB);
        ProcessingResult alphaResult = processor.process(new ByteArrayInputStream(alphaPng), "image/png");
        assertThat(alphaResult.success()).isTrue();
        assertThat(alphaResult.contentType()).isEqualTo("image/webp");
        assertThat(alphaResult.width()).isEqualTo(80);
        assertThat(alphaResult.height()).isEqualTo(80);

        byte[] landscapeJpg = encodeImage(160, 80, "jpg", BufferedImage.TYPE_INT_RGB);
        ProcessingResult landscape = processor.process(new ByteArrayInputStream(landscapeJpg), "image/jpeg");
        assertThat(landscape.success()).isTrue();
        assertThat(landscape.width()).isEqualTo(120);
        assertThat(landscape.height()).isEqualTo(60);

        byte[] portraitJpg = encodeImage(80, 160, "jpg", BufferedImage.TYPE_INT_RGB);
        ProcessingResult portrait = processor.process(new ByteArrayInputStream(portraitJpg), "image/jpeg");
        assertThat(portrait.success()).isTrue();
        assertThat(portrait.width()).isEqualTo(60);
        assertThat(portrait.height()).isEqualTo(120);

        DefaultImageProcessor tinyOutput = newProcessor(4096, 32, 1L, 10_000_000L);
        ProcessingResult tooBigOut = tinyOutput.process(new ByteArrayInputStream(alphaPng), "image/png");
        assertThat(tooBigOut.success()).isFalse();
        assertThat(tooBigOut.failureCode()).isEqualTo("MEDIA_TOO_LARGE_AFTER_OPTIMIZATION");
    }

    @Test
    void handlesStreamIoException() {
        DefaultImageProcessor processor = newProcessor(4096, 32, 5_000_000L, 10_000_000L);
        InputStream broken = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("stream failure");
            }
        };
        ProcessingResult result = processor.process(broken, "image/png");
        assertThat(result.success()).isFalse();
        assertThat(result.failureCode()).isEqualTo("MEDIA_PROCESSING_ERROR");
    }
}
