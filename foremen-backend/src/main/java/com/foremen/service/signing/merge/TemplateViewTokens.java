package com.foremen.service.signing.merge;

import java.util.Map;

/**
 * Readable template tokens named after the fields of the print DTO
 * ({@link com.foremen.service.document.ProjectTemplateViewDTO}), e.g. {@code {client.name}} or
 * {@code {executor.nip}} (FOR-06-09 bug-report Round 1 #1: templates use the print-DTO fields instead
 * of the Bitrix field names).
 *
 * <p>Each readable token is an alias of the token the existing resolvers already answer, so the
 * merge engine resolves both spellings and existing templates keep working.
 */
public final class TemplateViewTokens {

    /** Readable print-DTO token → the resolver token it stands for. */
    public static final Map<String, String> ALIASES = Map.ofEntries(
            // client
            Map.entry("client.name", "ContactName"),
            Map.entry("client.lastName", "ContactLastName"),
            Map.entry("client.email", "ContactEmail"),
            Map.entry("client.address", "RequisitePrimaryAddressText"),
            // executor company + representative
            Map.entry("executor.companyName", "UfCrm1663076108RequisiteName"),
            Map.entry("executor.companyAddress", "UfCrm1663076108RequisiteAddress"),
            Map.entry("executor.nip", "UfCrm1663076108RequisiteNip"),
            Map.entry("executor.regon", "UfCrm1663076108RequisiteRegon"),
            Map.entry("executor.companyRepresentativeName", "UfCrm1663076108RequisiteRepresentativeName"),
            Map.entry("executor.companyRepresentativeRole", "UfCrm1663076108RequisiteRepresentativeRole"),
            Map.entry("executor.companyEmail", "UfCrm1663076108RequisiteEmail"),
            Map.entry("executor.representativeName", "AssignedName"),
            Map.entry("executor.representativeLastName", "AssignedLastName"),
            Map.entry("executor.representativeEmail", "UfCrm1692271880Email"),
            Map.entry("executor.representativePhone", "UfCrm1692271880Phone"),
            // property
            Map.entry("property.worksAddress", "UfCrm1662541716442"),
            Map.entry("property.usableArea", "UfCrm1691765118573"),
            // schedule
            Map.entry("schedule.beginDate", "Begindate"),
            Map.entry("schedule.closeDate", "Closedate"),
            // offer
            Map.entry("offer.totalNet", "TotalBeforeTax"),
            // document meta
            Map.entry("document.id", "Id"),
            Map.entry("document.createdAt", "DocumentCreateTime"));

    private TemplateViewTokens() {
    }

    /** The resolver token for {@code token}: its alias target, or the token itself. */
    public static String canonical(String token) {
        return ALIASES.getOrDefault(token, token);
    }
}
