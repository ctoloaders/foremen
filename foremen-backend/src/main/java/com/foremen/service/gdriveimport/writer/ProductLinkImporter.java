package com.foremen.service.gdriveimport.writer;

/**
 * FOR-05-04d task 3.2 - the product-by-link import the deliveries section reuses: given the shop link of a
 * delivery row it reads the product page, identifies the producer and downloads the picture of a project
 * material that already exists. The production implementation is {@link AiProductLinkImporter}, which delegates
 * to the catalogue's own "import by link" ({@code ProjectMaterialAiService}); tests plug in a fake.
 */
public interface ProductLinkImporter {

    /** {@code true} while the material still lacks a producer or a picture; {@code false} means skip it. */
    boolean needsImport(Long materialId);

    /**
     * Fills the missing producer and picture of the material from the product page.
     *
     * @throws Exception when the page cannot be read; the caller soft-fails
     */
    Result fill(Long materialId, String url) throws Exception;

    /** What was filled. */
    record Result(boolean producer, boolean photo) {
        public boolean any() {
            return producer || photo;
        }
    }
}
