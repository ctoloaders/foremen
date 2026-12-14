package com.foremen.service.gdriveimport;

/**
 * FOR-05-04b (Requirement 11) - content of a Drive file copied for a purchase document. MIME type
 * and size have already been checked by {@link DriveClient#copyForPurchase(String)}.
 *
 * @param name     file name in Drive
 * @param mimeType {@code image/*} or {@code application/pdf}
 * @param content  file bytes
 */
public record DriveFileCopy(String name, String mimeType, byte[] content) {
}
