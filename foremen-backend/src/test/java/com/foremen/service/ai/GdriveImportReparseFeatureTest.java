package com.foremen.service.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.DefaultApplicationArguments;

import com.foremen.config.dashboard.DashboardAiProperties;
import com.foremen.config.estimateai.EstimateAiProperties;
import com.foremen.config.ocr.OcrProperties;
import com.foremen.config.roomsimport.RoomsImportProperties;
import com.foremen.config.translation.TranslationProperties;
import com.foremen.dao.AiFeatureConfigDao;
import com.foremen.dao.model.AiFeatureConfigEntity;
import com.foremen.service.bank.detect.BankAiProperties;

/** Registration of the GDRIVE_IMPORT_REPARSE feature (FOR-05-04b, requirements 17.1 to 17.3). */
class GdriveImportReparseFeatureTest {

    private AiFeatureCatalog catalog;
    private EstimateAiProperties estimate;

    @BeforeEach
    void setUp() {
        estimate = mock(EstimateAiProperties.class, RETURNS_DEEP_STUBS);
        when(estimate.llm().model()).thenReturn("gemini-test-model");
        when(estimate.llm().project()).thenReturn("proj");
        when(estimate.llm().location()).thenReturn("global");
        catalog = new AiFeatureCatalog(
                mock(OcrProperties.class, RETURNS_DEEP_STUBS),
                mock(RoomsImportProperties.class, RETURNS_DEEP_STUBS),
                estimate,
                mock(DashboardAiProperties.class, RETURNS_DEEP_STUBS),
                mock(TranslationProperties.class, RETURNS_DEEP_STUBS),
                mock(BankAiProperties.class, RETURNS_DEEP_STUBS));
    }

    @Test
    void featureIsRegisteredWithNamesModelInstructionAndEndpoint() {
        AiFeatureCatalog.Definition def = catalog.require(AiFeatureCode.GDRIVE_IMPORT_REPARSE);

        assertThat(def.code()).isEqualTo("GDRIVE_IMPORT_REPARSE");
        assertThat(def.nameRu()).isNotBlank();
        assertThat(def.namePl()).isNotBlank();
        assertThat(def.descriptionRu()).isNotBlank();
        assertThat(def.descriptionPl()).isNotBlank();
        assertThat(def.testable()).isFalse();
        assertThat(def.modelDefault()).isEqualTo("gemini-test-model");
        assertThat(def.endpoint().project()).isEqualTo("proj");
        assertThat(def.instructionDefault())
                .contains("Return JSON only")
                .isEqualTo(com.foremen.service.gdriveimport.ai.GdriveImportPrompts.reparseSystem());
        assertThat(catalog.definitions().stream().map(AiFeatureCatalog.Definition::code))
                .doesNotHaveDuplicates();
        assertThat(catalog.definitions().stream().map(AiFeatureCatalog.Definition::sortOrder))
                .doesNotHaveDuplicates();
    }

    @Test
    void seederInsertsTheRowForTheFeatureWhenMissing() {
        AiFeatureConfigDao dao = mock(AiFeatureConfigDao.class);
        when(dao.findByCode(any())).thenReturn(Optional.empty());
        when(dao.findByCode(AiFeatureCode.GDRIVE_IMPORT_REPARSE)).thenReturn(Optional.empty());

        new AiFeatureConfigSeeder(dao, catalog).run(new DefaultApplicationArguments());

        ArgumentCaptor<AiFeatureConfigEntity> saved = ArgumentCaptor.forClass(AiFeatureConfigEntity.class);
        verify(dao, times(catalog.definitions().size())).save(saved.capture());
        assertThat(saved.getAllValues()).extracting(AiFeatureConfigEntity::getCode)
                .contains(AiFeatureCode.GDRIVE_IMPORT_REPARSE);
    }

    @Test
    void seederDoesNotDuplicateAnExistingRow() {
        AiFeatureConfigDao dao = mock(AiFeatureConfigDao.class);
        when(dao.findByCode(any())).thenReturn(Optional.of(new AiFeatureConfigEntity()));

        new AiFeatureConfigSeeder(dao, catalog).run(new DefaultApplicationArguments());

        verify(dao, times(0)).save(any());
    }
}
