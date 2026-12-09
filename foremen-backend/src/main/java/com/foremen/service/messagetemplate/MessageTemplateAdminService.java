package com.foremen.service.messagetemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.foremen.dao.MessageTemplateDao;
import com.foremen.dao.MessageTemplateWhatsAppDao;
import com.foremen.dao.model.MessageTemplateEntity;
import com.foremen.dao.model.MessageTemplateWhatsAppEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.messagetemplate.MessageTemplateService.Violation;

import lombok.RequiredArgsConstructor;

/**
 * FOR-05-07c (Requirements 17.1-17.3, 17.6): admin list and update of message templates.
 *
 * <p>Update changes only {@code textRu}, {@code textPl} and {@code whatsappSync}; {@code key} and
 * {@code allowedParams} are never editable. A rejected update is 422 with an {@code error.messageTemplate.*}
 * code, nothing is saved and the cache is untouched. After a successful save the cached template is
 * evicted (so only notifications created afterwards use the new text) and a
 * {@link MessageTemplateUpdatedEvent} is published for the WhatsApp sync.
 */
@Service
@RequiredArgsConstructor
public class MessageTemplateAdminService {

    public static final String ERR_BLANK = "error.messageTemplate.blank";
    public static final String ERR_TOO_LONG = "error.messageTemplate.tooLong";
    public static final String ERR_UNKNOWN_PLACEHOLDER = "error.messageTemplate.unknownPlaceholder";
    public static final String ERR_UNBALANCED = "error.messageTemplate.unbalanced";
    public static final String ERR_NOT_FOUND = "error.messageTemplate.notFound";

    /** WhatsApp status shown when a locale has no submitted version. */
    public static final String STATUS_NONE = "NONE";
    public static final String STATUS_OUTDATED = "OUTDATED";

    private final MessageTemplateDao dao;
    private final MessageTemplateWhatsAppDao whatsAppDao;
    private final MessageTemplateService templates;
    private final ApplicationEventPublisher events;

    /** Admin row: template fields plus the WhatsApp status per locale. */
    public record MessageTemplateView(Long id, String key, String textRu, String textPl,
                                      List<String> allowedParams, boolean whatsappSync,
                                      String whatsappStatusRu, String whatsappStatusPl) { }

    /** Update payload. */
    public record UpdateRequest(String textRu, String textPl, Boolean whatsappSync) { }

    // -------------------------------------------------------------------- list

    /** Paged list, optional case-insensitive search over key and both texts. Sorted by key by default. */
    @Transactional(readOnly = true)
    public Page<MessageTemplateView> list(Pageable pageable, String query) {
        Pageable effective = pageable.getSort().isSorted() ? pageable
                : org.springframework.data.domain.PageRequest.of(pageable.getPageNumber(),
                        pageable.getPageSize(), Sort.by("key"));
        Page<MessageTemplateEntity> page = dao.findAll(searchSpec(query), effective);

        List<Long> ids = page.getContent().stream().map(MessageTemplateEntity::getId).toList();
        Map<Long, Map<String, MessageTemplateWhatsAppEntity>> latest = latestVersions(ids);
        return page.map(e -> toView(e, latest.getOrDefault(e.getId(), Map.of())));
    }

    private static Specification<MessageTemplateEntity> searchSpec(String query) {
        if (query == null || query.isBlank()) {
            return (root, cq, cb) -> cb.conjunction();
        }
        String like = "%" + query.trim().toLowerCase().replace("\\", "\\\\").replace("%", "\\%")
                .replace("_", "\\_") + "%";
        return (root, cq, cb) -> cb.or(
                cb.like(cb.lower(root.get("key")), like, '\\'),
                cb.like(cb.lower(root.get("textRu")), like, '\\'),
                cb.like(cb.lower(root.get("textPl")), like, '\\'));
    }

    private Map<Long, Map<String, MessageTemplateWhatsAppEntity>> latestVersions(List<Long> ids) {
        Map<Long, Map<String, MessageTemplateWhatsAppEntity>> out = new HashMap<>();
        for (Long id : ids) {
            Map<String, MessageTemplateWhatsAppEntity> byLocale = new HashMap<>();
            for (MessageTemplateWhatsAppEntity row : whatsAppDao.findByTemplateId(id)) {
                byLocale.merge(row.getLocale(), row,
                        (a, b) -> a.getVersion() >= b.getVersion() ? a : b);
            }
            out.put(id, byLocale);
        }
        return out;
    }

    private static MessageTemplateView toView(MessageTemplateEntity e,
                                              Map<String, MessageTemplateWhatsAppEntity> latest) {
        return new MessageTemplateView(e.getId(), e.getKey(), e.getTextRu(), e.getTextPl(),
                e.getAllowedParams() == null ? List.of() : List.copyOf(e.getAllowedParams()),
                e.isWhatsappSync(),
                statusOf(e, latest.get("ru")), statusOf(e, latest.get("pl")));
    }

    /**
     * Latest version's status; {@code OUTDATED} when the text was saved after that version was submitted
     * (the sync then creates a new version).
     */
    private static String statusOf(MessageTemplateEntity template, MessageTemplateWhatsAppEntity row) {
        if (row == null) {
            return STATUS_NONE;
        }
        LocalDateTime submitted = row.getSubmittedAt() != null ? row.getSubmittedAt() : row.getCreatedDate();
        LocalDateTime updated = template.getUpdatedDate();
        if (submitted != null && updated != null && updated.isAfter(submitted.plusSeconds(1))) {
            return STATUS_OUTDATED;
        }
        return row.getStatus() == null ? STATUS_NONE : row.getStatus().name();
    }

    // ------------------------------------------------------------------ update

    @Transactional
    public MessageTemplateView update(Long id, UpdateRequest request) {
        MessageTemplateEntity entity = dao.findById(id)
                .orElseThrow(() -> new ForemenApiException(HttpStatus.NOT_FOUND, ERR_NOT_FOUND));
        String textRu = request == null ? null : request.textRu();
        String textPl = request == null ? null : request.textPl();

        List<Violation> violations = templates.validate(textRu, textPl, entity.getAllowedParams());
        if (!violations.isEmpty()) {
            throw toException(violations);
        }

        boolean textChanged = !textRu.equals(entity.getTextRu()) || !textPl.equals(entity.getTextPl());
        boolean syncChanged = request.whatsappSync() != null
                && request.whatsappSync() != entity.isWhatsappSync();
        if (textChanged || syncChanged) {
            entity.setTextRu(textRu);
            entity.setTextPl(textPl);
            if (request.whatsappSync() != null) {
                entity.setWhatsappSync(request.whatsappSync());
            }
            dao.save(entity);
            templates.evict(entity.getKey());
            events.publishEvent(new MessageTemplateUpdatedEvent(entity.getId(), entity.getKey(), textChanged));
        }

        Map<String, MessageTemplateWhatsAppEntity> latest =
                latestVersions(List.of(entity.getId())).getOrDefault(entity.getId(), Map.of());
        return toView(entity, latest);
    }

    /** First violation decides the code; the offending locale/placeholder is echoed as named params. */
    private static ForemenApiException toException(List<Violation> violations) {
        Violation first = violations.stream()
                .min(Comparator.comparingInt(v -> v.code().ordinal()))
                .orElse(violations.get(0));
        String code = switch (first.code()) {
            case BLANK -> ERR_BLANK;
            case TOO_LONG -> ERR_TOO_LONG;
            case UNBALANCED -> ERR_UNBALANCED;
            case UNKNOWN_PLACEHOLDER -> ERR_UNKNOWN_PLACEHOLDER;
        };
        Map<String, Object> params = new HashMap<>();
        params.put("locale", first.locale());
        if (first.detail() != null) {
            params.put("placeholder", first.detail());
            List<String> all = violations.stream()
                    .filter(v -> v.code() == first.code() && v.detail() != null)
                    .map(Violation::detail).distinct().collect(Collectors.toCollection(ArrayList::new));
            params.put("placeholders", all);
        }
        String field = "ru".equals(first.locale()) ? "textRu" : "textPl";
        ForemenApiException ex = code.equals(ERR_UNKNOWN_PLACEHOLDER)
                ? new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, code, first.detail())
                : new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, code,
                        MessageTemplateService.MAX_TEXT_LENGTH);
        return ex.withParams(params).withField(field);
    }
}
