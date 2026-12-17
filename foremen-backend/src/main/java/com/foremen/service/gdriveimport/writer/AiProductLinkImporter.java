package com.foremen.service.gdriveimport.writer;

import org.springframework.stereotype.Component;

import com.foremen.service.procurement.ProjectMaterialAiService;

/**
 * FOR-05-04d task 3.2 - {@link ProductLinkImporter} on the catalogue's "import by link". The Gemini call, its model
 * and its prompt are the ones of that service (already registered in {@code AiFeatureCatalog}); nothing is added here.
 */
@Component
public class AiProductLinkImporter implements ProductLinkImporter {

    private final ProjectMaterialAiService service;

    public AiProductLinkImporter(ProjectMaterialAiService service) {
        this.service = service;
    }

    @Override
    public boolean needsImport(Long materialId) {
        return service.needsLinkFill(materialId);
    }

    @Override
    public Result fill(Long materialId, String url) {
        ProjectMaterialAiService.Filled filled = service.fillFromUrl(materialId, url);
        return new Result(filled.producer(), filled.photo());
    }
}
