package com.bynexlabs.bankingbackend.Utility;

/** The image formats a KYC document may be, recognised by the file's own signature bytes. */
public enum KycImageType {
    JPEG("image/jpeg", ".jpg"),
    PNG("image/png", ".png");

    private final String contentType;
    private final String extension;

    KycImageType(String contentType, String extension) {
        this.contentType = contentType;
        this.extension = extension;
    }

    public String contentType() {
        return contentType;
    }

    public String extension() {
        return extension;
    }
}
