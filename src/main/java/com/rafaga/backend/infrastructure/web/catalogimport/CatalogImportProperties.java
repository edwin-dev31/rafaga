package com.rafaga.backend.infrastructure.web.catalogimport;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "rafaga.catalog.import")
public class CatalogImportProperties {
    private long maxZipSizeBytes = 209_715_200L; // 200 MB
    private int maxProductsPerBatch = 10;
    private int maxImagesPerProduct = 8;
    private long maxImageInputBytes = 10_485_760L; // 10 MB
    private int minImageEdgePixels = 640;
    private String apparelTemplateUrl = "";
    private String hardwareTemplateUrl = "";

    public long getMaxZipSizeBytes() {
        return maxZipSizeBytes;
    }

    public void setMaxZipSizeBytes(long maxZipSizeBytes) {
        this.maxZipSizeBytes = maxZipSizeBytes;
    }

    public int getMaxProductsPerBatch() {
        return maxProductsPerBatch;
    }

    public void setMaxProductsPerBatch(int maxProductsPerBatch) {
        this.maxProductsPerBatch = maxProductsPerBatch;
    }

    public int getMaxImagesPerProduct() {
        return maxImagesPerProduct;
    }

    public void setMaxImagesPerProduct(int maxImagesPerProduct) {
        this.maxImagesPerProduct = maxImagesPerProduct;
    }

    public long getMaxImageInputBytes() {
        return maxImageInputBytes;
    }

    public void setMaxImageInputBytes(long maxImageInputBytes) {
        this.maxImageInputBytes = maxImageInputBytes;
    }

    public int getMinImageEdgePixels() {
        return minImageEdgePixels;
    }

    public void setMinImageEdgePixels(int minImageEdgePixels) {
        this.minImageEdgePixels = minImageEdgePixels;
    }

    public String getApparelTemplateUrl() {
        return apparelTemplateUrl;
    }

    public void setApparelTemplateUrl(String apparelTemplateUrl) {
        this.apparelTemplateUrl = apparelTemplateUrl;
    }

    public String getHardwareTemplateUrl() {
        return hardwareTemplateUrl;
    }

    public void setHardwareTemplateUrl(String hardwareTemplateUrl) {
        this.hardwareTemplateUrl = hardwareTemplateUrl;
    }
}
