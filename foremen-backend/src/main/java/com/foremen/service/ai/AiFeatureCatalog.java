package com.foremen.service.ai;

import java.util.List;
import java.util.function.Supplier;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.foremen.config.dashboard.DashboardAiProperties;
import com.foremen.config.estimateai.EstimateAiProperties;
import com.foremen.config.ocr.OcrProperties;
import com.foremen.config.roomsimport.RoomsImportProperties;
import com.foremen.config.translation.TranslationProperties;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.bank.detect.BankAiProperties;
import com.foremen.service.bank.detect.GeminiBankTransactionClassifier;
import com.foremen.service.dashboard.ai.WidgetDraftPrompts;
import com.foremen.service.document.check.DocumentContentCheckPrompts;
import com.foremen.service.estimateai.ai.EstimateAiPrompts;
import com.foremen.service.gdriveimport.ai.GdriveImportPrompts;
import com.foremen.service.ocr.OcrHelpers;
import com.foremen.service.procurement.ProjectMaterialAiService;
import com.foremen.service.roomsimport.ai.RoomsImportPrompts;
import com.foremen.service.translation.GeminiMessageTranslationService;

/**
 * Every Gemini feature the product has. A later feature is added here and reads its model and
 * instruction through {@link AiRuntimeConfig}. The startup seeder inserts the matching config row.
 */
@Component
public class AiFeatureCatalog {

    /** Upper bound on a saved instruction (characters). The column is TEXT, so this is the only limit. */
    public static final int MAX_INSTRUCTION = 200_000;

    private final List<Definition> definitions;

    public AiFeatureCatalog(OcrProperties ocr, RoomsImportProperties rooms, EstimateAiProperties estimate,
            DashboardAiProperties dashboard, TranslationProperties translation, BankAiProperties bank) {
        definitions = List.of(
                def(AiFeatureCode.OCR, "Распознавание чеков", "Odczyt paragonów",
                        "Инструкция — разбор строк чека. Модель общая с поиском углов документа.",
                        "Instrukcja dotyczy odczytu pozycji paragonu. Model jest wspólny z wykrywaniem rogów dokumentu.",
                        false, 10, () -> ocr.llm().model(), () -> OcrHelpers.PER_LINE_PARSE_PROMPT,
                        endpoint(ocr.llm().apiKey(), ocr.llm().project(), ocr.llm().location(),
                                ocr.llm().credentials().path(), ocr.llm().credentials().location())),
                def(AiFeatureCode.ROOMS_IMPORT, "Импорт помещений", "Import pomieszczeń",
                        "Инструкция — поиск помещений. Обмер комнаты остаётся в коде. Модель общая.",
                        "Instrukcja dotyczy wykrywania pomieszczeń. Pomiar pokoju zostaje w kodzie. Model jest wspólny.",
                        false, 20, () -> rooms.llm().model(), () -> RoomsImportPrompts.DETECT_SYSTEM,
                        endpoint(rooms.llm().apiKey(), rooms.llm().project(), rooms.llm().location(),
                                rooms.llm().credentials().path(), rooms.llm().credentials().location())),
                def(AiFeatureCode.ROOMS_IMPORT_SINGLE, "Импорт одного помещения", "Import jednego pomieszczenia",
                        "Инструкция добавляется к поиску помещений при импорте одной комнаты. Модель общая с импортом помещений.",
                        "Instrukcja jest dodawana do wykrywania pomieszczeń przy imporcie jednego pokoju. Model jest wspólny z importem pomieszczeń.",
                        false, 25, () -> rooms.llm().model(), () -> RoomsImportPrompts.SINGLE_ROOM_INSTRUCTION,
                        endpoint(rooms.llm().apiKey(), rooms.llm().project(), rooms.llm().location(),
                                rooms.llm().credentials().path(), rooms.llm().credentials().location())),
                def(AiFeatureCode.ESTIMATE_PLAN, "План сметы", "Plan kosztorysu",
                        "Системная инструкция планирования сметы. Тест отправляет образец текста без каталога.",
                        "Instrukcja systemowa planowania kosztorysu. Test wysyła przykładowy tekst bez katalogu.",
                        true, 30, () -> estimate.llm().model(), () -> EstimateAiPrompts.system().text(),
                        endpoint(estimate)),
                def(AiFeatureCode.ESTIMATE_CHAT, "Чат сметы", "Czat kosztorysu",
                        "Системная инструкция чата по смете. Тест идёт без инструментов сметы.",
                        "Instrukcja systemowa czatu kosztorysu. Test idzie bez narzędzi kosztorysu.",
                        true, 40, () -> estimate.llm().model(), () -> EstimateAiPrompts.chatSystem().text(),
                        endpoint(estimate)),
                def(AiFeatureCode.MATERIAL_ANALOG, "Поиск аналогов", "Szukanie analogów",
                        "Инструкция поиска товара. В тексте есть {query} и {page}. Разбор страницы остаётся в коде.",
                        "Instrukcja szukania produktu. Tekst zawiera {query} i {page}. Odczyt strony zostaje w kodzie.",
                        false, 50, () -> estimate.llm().model(), () -> ProjectMaterialAiService.SEARCH_INSTRUCTION,
                        endpoint(estimate)),
                def(AiFeatureCode.DASHBOARD_WIDGET, "Черновик виджета", "Szkic widżetu",
                        "Системная инструкция черновика виджета. Тест отправляет образец без каталога данных.",
                        "Instrukcja systemowa szkicu widżetu. Test wysyła przykład bez katalogu danych.",
                        true, 60, () -> dashboard.llm().model(), () -> WidgetDraftPrompts.SYSTEM,
                        endpoint(dashboard.llm().apiKey(), dashboard.llm().project(), dashboard.llm().location(),
                                dashboard.llm().credentials().path(), dashboard.llm().credentials().location())),
                def(AiFeatureCode.TRANSLATION, "Перевод сообщений", "Tłumaczenie wiadomości",
                        "Инструкция перевода. В тексте есть {source}, {sourceTag}, {target}, {targetTag}.",
                        "Instrukcja tłumaczenia. Tekst zawiera {source}, {sourceTag}, {target}, {targetTag}.",
                        true, 70, translation::model, () -> GeminiMessageTranslationService.TRANSLATE_INSTRUCTION,
                        endpoint(translation.apiKey(), translation.project(), translation.location(),
                                translation.credentials().path(), translation.credentials().location())),
                def(AiFeatureCode.BANK_CLASSIFIER, "Классификация проводок", "Klasyfikacja operacji",
                        "Системная инструкция классификатора банковской проводки. Тест возвращает сырой ответ.",
                        "Instrukcja systemowa klasyfikatora operacji bankowej. Test zwraca surową odpowiedź.",
                        true, 80, bank::model, () -> GeminiBankTransactionClassifier.INSTRUCTIONS,
                        endpoint(bank.apiKey(), bank.project(), bank.location(), null, bank.credentialsLocation())),
                def(AiFeatureCode.GDRIVE_IMPORT_REPARSE, "Импорт из Google Drive: повторный разбор",
                        "Import z Google Drive: ponowny odczyt",
                        "Системная инструкция повторного разбора листа книги, если скрипт не прошёл проверки. Нужны данные листа, поэтому тест недоступен. Модель общая со сметой.",
                        "Instrukcja systemowa ponownego odczytu arkusza, gdy skrypt nie przeszedł walidacji. Wymaga danych arkusza, więc test jest niedostępny. Model jest wspólny z kosztorysem.",
                        false, 90, () -> estimate.llm().model(), GdriveImportPrompts::reparseSystem,
                        endpoint(estimate)),
                def(AiFeatureCode.GDRIVE_IMPORT_SCRIPT_GEN, "Импорт из Google Drive: генерация скрипта",
                        "Import z Google Drive: generowanie skryptu",
                        "Системная инструкция генерации исправленного скрипта разбора, когда все версии каталога не прошли проверки. Нужны данные листа, поэтому тест недоступен. Модель общая со сметой.",
                        "Instrukcja systemowa generowania poprawionego skryptu odczytu, gdy wszystkie wersje z katalogu nie przeszły walidacji. Wymaga danych arkusza, więc test jest niedostępny. Model jest wspólny z kosztorysem.",
                        false, 100, () -> estimate.llm().model(), GdriveImportPrompts::scriptGenerationSystem,
                        endpoint(estimate)),
                def(AiFeatureCode.GDRIVE_IMPORT_ROOM_TYPE, "Импорт из Google Drive: тип комнаты по названию",
                        "Import z Google Drive: typ pomieszczenia po nazwie",
                        "Системная инструкция определения типа комнаты по её названию из справочника типов, когда точное совпадение не найдено. Нужен справочник типов, поэтому тест недоступен. Модель общая со сметой.",
                        "Instrukcja systemowa rozpoznawania typu pomieszczenia po nazwie na podstawie słownika typów, gdy nie ma dokładnego dopasowania. Wymaga słownika typów, więc test jest niedostępny. Model jest wspólny z kosztorysem.",
                        false, 110, () -> estimate.llm().model(), GdriveImportPrompts::roomTypeSystem,
                        endpoint(estimate)),
                def(AiFeatureCode.DOCUMENT_SIGNING_CONTENT_CHECK, "Подписание: проверка загруженного файла",
                        "Podpisywanie: sprawdzenie przesłanego pliku",
                        "Системная инструкция сравнения загруженного подписанного файла с предыдущей версией документа. Нужны файлы, поэтому тест недоступен. Модель общая со сметой.",
                        "Instrukcja systemowa porównania przesłanego podpisanego pliku z poprzednią wersją dokumentu. Wymaga plików, więc test jest niedostępny. Model jest wspólny z kosztorysem.",
                        false, 120, () -> estimate.llm().model(),
                        () -> DocumentContentCheckPrompts.SYSTEM,
                        endpoint(estimate)));
    }

    public List<Definition> definitions() {
        return definitions;
    }

    public Definition require(String code) {
        return definitions.stream()
                .filter(d -> d.code().equals(code))
                .findFirst()
                .orElseThrow(() -> new ForemenApiException(HttpStatus.NOT_FOUND, "error.entity.not.found"));
    }

    private static Definition def(String code, String nameRu, String namePl, String descriptionRu,
            String descriptionPl, boolean testable, int sortOrder, Supplier<String> defaultModel,
            Supplier<String> defaultInstruction, Endpoint endpoint) {
        return new Definition(code, nameRu, namePl, descriptionRu, descriptionPl, testable, sortOrder,
                defaultModel, defaultInstruction, endpoint);
    }

    private static Endpoint endpoint(EstimateAiProperties estimate) {
        EstimateAiProperties.Llm llm = estimate.llm();
        EstimateAiProperties.Credentials credentials = llm.credentials();
        return endpoint(llm.apiKey(), llm.project(), llm.location(),
                credentials == null ? null : credentials.path(),
                credentials == null ? null : credentials.location());
    }

    private static Endpoint endpoint(String apiKey, String project, String location, String path,
            String credentialsLocation) {
        return new Endpoint(apiKey, project, location, path, credentialsLocation);
    }

    public record Definition(
            String code,
            String nameRu,
            String namePl,
            String descriptionRu,
            String descriptionPl,
            boolean testable,
            int sortOrder,
            Supplier<String> defaultModel,
            Supplier<String> defaultInstruction,
            Endpoint endpoint) {

        public String modelDefault() {
            String model = defaultModel.get();
            return model == null ? "" : model.strip();
        }

        public String instructionDefault() {
            String text = defaultInstruction.get();
            return text == null ? "" : text.strip();
        }
    }

    public record Endpoint(String apiKey, String project, String location, String credentialsPath,
            String credentialsLocation) {
    }
}
