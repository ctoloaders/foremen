package com.foremen.service.document;

import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * FOR-05-08 (template placeholder values): the per-project snapshot of every value a document
 * template's {@code {Token}} placeholders can be filled from, served by
 * {@code GET /api/projects/{projectId}/template-view}.
 *
 * <p>It is produced by {@code ProjectTemplateViewService} by reusing the SAME merge resolver engine
 * that fills a real generated document, so the preview can never drift from generation (one source
 * of truth). The nested groups mirror the resolver groups (client / executor requisites / property /
 * schedule / offer); the flat {@link #tokens} map is the authoritative, direct {@code tokenName →
 * value} lookup the editor/preview substitutes with. A value is {@code null}/absent exactly when the
 * backing datum is missing (so the UI shows it as an un-filled placeholder rather than empty text).
 *
 * <p><b>Confidentiality.</b> Only {@link Offer#totalNet} (the approved offer NET total, the single
 * permitted monetary token {@code {offer.totalNet}}) is exposed — no estimate / margin / cost data.
 *
 * @param projectId   the project this view was built for
 * @param client      the primary CLIENT member's contact values ({@code {Contact*}})
 * @param executor    the executor company requisites and the project representative
 *                    ({@code {executor.*}})
 * @param property    the works address + usable area ({@code {property.worksAddress}} /
 *                    {@code {property.usableArea}})
 * @param schedule    the project start / end dates ({@code {schedule.beginDate}} /
 *                    {@code {schedule.closeDate}})
 * @param offer       the approved-offer net total ({@code {offer.totalNet}})
 * @param document    the document id and creation date ({@code {document.id}} /
 *                    {@code {document.createdAt}}). Null on a project preview, which has no document yet
 * @param tokens      the flat, authoritative {@code tokenName → resolved value} map (resolved tokens
 *                    only; an unresolved token is omitted). This is what the editor substitutes with.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ProjectTemplateViewDTO(
        Long projectId,
        Client client,
        Executor executor,
        Property property,
        Schedule schedule,
        Offer offer,
        Document document,
        Map<String, String> tokens) {

    /**
     * The primary CLIENT member's contact values ({@code ClientResolver}).
     *
     * @param name    {@code {client.name}} — the client's full name
     * @param lastName {@code {client.lastName}} — the surname part of the name, if any
     * @param email   {@code {client.email}}
     * @param address {@code {client.address}} — the project address
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Client(String name, String lastName, String email, String address) {
    }

    /**
     * The executor ({@code Wykonawca}) — company requisites + the project representative.
     *
     * @param companyName          {@code {executor.companyName}}
     * @param companyAddress       {@code {executor.companyAddress}}
     * @param nip                  {@code {executor.nip}}
     * @param regon                {@code {executor.regon}}
     * @param companyRepresentativeName {@code {executor.companyRepresentativeName}}
     * @param companyRepresentativeRole {@code {executor.companyRepresentativeRole}}
     * @param companyEmail         {@code {executor.companyEmail}}
     * @param representativeName   {@code {executor.representativeName}} — the project MANAGER/FOREMAN's name
     * @param representativeLastName {@code {executor.representativeLastName}}
     * @param representativeEmail  {@code {executor.representativeEmail}}
     * @param representativePhone  {@code {executor.representativePhone}}
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Executor(
            String companyName,
            String companyAddress,
            String nip,
            String regon,
            String companyRepresentativeName,
            String companyRepresentativeRole,
            String companyEmail,
            String representativeName,
            String representativeLastName,
            String representativeEmail,
            String representativePhone) {
    }

    /**
     * The property/area group ({@code PropertyResolver}).
     *
     * @param worksAddress {@code {property.worksAddress}} — the project address
     * @param usableArea   {@code {property.usableArea}} — the project area (else Σ room floor areas)
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Property(String worksAddress, String usableArea) {
    }

    /**
     * The schedule group ({@code ScheduleResolver}).
     *
     * @param beginDate {@code {schedule.beginDate}} — project start date (yyyy-MM-dd)
     * @param closeDate {@code {schedule.closeDate}} — project end date (yyyy-MM-dd)
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Schedule(String beginDate, String closeDate) {
    }

    /**
     * The offer group ({@code OfferTotalsResolver}).
     *
     * @param totalNet {@code {offer.totalNet}} — the project's APPROVED offer net total (before VAT)
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Offer(String totalNet) {
    }

    /**
     * The document the template is being filled for. Absent on a project preview.
     *
     * @param id        {@code {document.id}}
     * @param createdAt {@code {document.createdAt}} — creation date (yyyy-MM-dd)
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Document(String id, String createdAt) {
    }
}
