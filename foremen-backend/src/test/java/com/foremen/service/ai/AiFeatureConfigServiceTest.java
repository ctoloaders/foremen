package com.foremen.service.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;

import com.foremen.dao.AiFeatureConfigDao;
import com.foremen.dao.model.AiFeatureConfigEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.ai.AiFeatureCatalog.Definition;
import com.foremen.service.ai.AiFeatureCatalog.Endpoint;

class AiFeatureConfigServiceTest {

    private AiFeatureConfigDao dao;
    private AiFeatureCatalog catalog;
    private AiFeatureConfigService service;
    private Definition ocr;

    @BeforeEach
    void setUp() {
        dao = org.mockito.Mockito.mock(AiFeatureConfigDao.class);
        catalog = org.mockito.Mockito.mock(AiFeatureCatalog.class);
        service = new AiFeatureConfigService(dao, catalog, new AiRuntimeConfig(dao));
        ocr = new Definition(AiFeatureCode.OCR, "Распознавание", "Odczyt", "описание", "opis",
                false, 10, () -> "gemini-3.8-flash", () -> "default prompt",
                new Endpoint(null, null, null, null, null));
        when(catalog.definitions()).thenReturn(List.of(ocr));
        when(catalog.require(AiFeatureCode.OCR)).thenReturn(ocr);
    }

    @Test
    void listUsesTheCodeDefaultWhenNothingIsSaved() {
        when(dao.findByCode(AiFeatureCode.OCR)).thenReturn(Optional.empty());

        AiFeatureConfigService.AiFeatureView view = service.list().get(0);

        assertThat(view.model()).isEqualTo("gemini-3.8-flash");
        assertThat(view.instruction()).isEqualTo("default prompt");
        assertThat(view.instructionCustom()).isFalse();
        assertThat(view.testable()).isFalse();
        assertThat(view.models()).contains("gemini-4-carbon", "gemini-3.8-flash");
    }

    @Test
    void updateStoresADifferentModelAndInstruction() {
        when(dao.findByCode(AiFeatureCode.OCR)).thenReturn(Optional.empty());
        when(dao.save(org.mockito.Mockito.any())).thenAnswer(invocation -> invocation.getArgument(0));

        AiFeatureConfigService.AiFeatureView view = service.update(AiFeatureCode.OCR, "gemini-3.5-flash", "  new prompt  ");

        ArgumentCaptor<AiFeatureConfigEntity> saved = ArgumentCaptor.forClass(AiFeatureConfigEntity.class);
        verify(dao).save(saved.capture());
        assertThat(saved.getValue().getModel()).isEqualTo("gemini-3.5-flash");
        assertThat(saved.getValue().getInstruction()).isEqualTo("new prompt");
        assertThat(view.model()).isEqualTo("gemini-3.5-flash");
        assertThat(view.instructionCustom()).isTrue();
    }

    @Test
    void updateClearsTheInstructionWhenItMatchesTheDefault() {
        AiFeatureConfigEntity existing = new AiFeatureConfigEntity();
        existing.setCode(AiFeatureCode.OCR);
        existing.setInstruction("old");
        when(dao.findByCode(AiFeatureCode.OCR)).thenReturn(Optional.of(existing));
        when(dao.save(org.mockito.Mockito.any())).thenAnswer(invocation -> invocation.getArgument(0));

        service.update(AiFeatureCode.OCR, "gemini-3.8-flash", "default prompt");

        ArgumentCaptor<AiFeatureConfigEntity> saved = ArgumentCaptor.forClass(AiFeatureConfigEntity.class);
        verify(dao).save(saved.capture());
        assertThat(saved.getValue().getModel()).isNull();
        assertThat(saved.getValue().getInstruction()).isNull();
    }

    @Test
    void updateRejectsAModelOutsideTheList() {
        when(dao.findByCode(AiFeatureCode.OCR)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.update(AiFeatureCode.OCR, "not-a-model", "default prompt"))
                .isInstanceOf(ForemenApiException.class)
                .extracting(ex -> ((ForemenApiException) ex).getStatus())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    void testRefusesAFeatureThatNeedsAFile() {
        assertThatThrownBy(() -> service.test(AiFeatureCode.OCR, "hello"))
                .isInstanceOf(ForemenApiException.class)
                .extracting(ex -> ((ForemenApiException) ex).getMessageCode())
                .isEqualTo(AiFeatureConfigService.NOT_TESTABLE);
    }
}
