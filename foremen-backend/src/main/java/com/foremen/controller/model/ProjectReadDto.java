package com.foremen.controller.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.foremen.dao.model.ProjectStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Single-record read projection DTO for {@code GET /api/projects/{id}} (FOR-04-13 Requirements 3.4,
 * and Change 2/3 of the design; extended by FOR-05-09 Requirement 19). Exposes the base project
 * fields plus the project team ({@code members}), the multi-client {@code clients} list (one entry
 * per CLIENT member, ordered by membership id ascending), and a derived {@code client} (the CLIENT
 * member with the lowest membership id = {@code clients[0]}, else {@code null}).
 *
 * <p>As with {@link ProjectListDto}, {@code client}/{@code clients} are <strong>derived</strong>
 * from {@code project_members} at projection time; there is no client/manager reference column.
 *
 * <p><b>FOR-05-09 Requirement 19 criterion 9 — CLIENT-caller suppression.</b> For a caller whose
 * Company_Role is CLIENT the projection nulls {@code members}, {@code clients}, and {@code client};
 * the class-level {@link JsonInclude}({@code NON_NULL}) then omits them from the payload entirely so
 * a CLIENT caller sees no member list. A non-CLIENT caller is unaffected (and always receives a
 * non-null {@code clients} list — empty when the project has no CLIENT member).
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ProjectReadDto(
        Long id,
        String name,
        String address,
        String googlePlaceId,
        String formattedAddress,
        BigDecimal latitude,
        BigDecimal longitude,
        BigDecimal area,
        LocalDate startDate,
        LocalDate endDate,
        ProjectStatus status,
        List<ProjectMemberSummaryDto> members,
        List<ProjectMemberSummaryDto> clients,
        ProjectMemberSummaryDto client,
        /** FOR-11-06 (R4): payee IBAN; populated only for ADMIN and MANAGER callers, otherwise omitted. */
        String bankAccount,
        Long vatRateId,
        /** FOR-05-04: an offer package is applied to the project estimate. */
        boolean packageApplied,
        /** FOR-05-04: the applied offer package id, or null. */
        Long offerPackageId,
        /** FOR-05-14 R1.4: the linked work executor id, or null. */
        Long workExecutorId,
        /** FOR-11-06b: the executor account the payee account was chosen from, or null. */
        Long workExecutorBankAccountId,
        /** FOR-11-06b: true when {@link #workExecutorBankAccountId} is set. */
        boolean bankAccountResolved,
        /** FOR-11-06b: the accounts of the project's executor; ADMIN and MANAGER callers only. */
        List<ProjectExecutorBankAccountDto> executorBankAccounts,
        /** FOR-05-04c bug-report R1 #15: the project was created by a Drive import (source file set); staff only. */
        boolean imported
) {
    /** The shape before FOR-11-06b, for callers that do not carry the account choice. */
    public ProjectReadDto(Long id, String name, String address, String googlePlaceId, String formattedAddress,
                          BigDecimal latitude, BigDecimal longitude, BigDecimal area, LocalDate startDate,
                          LocalDate endDate, ProjectStatus status, List<ProjectMemberSummaryDto> members,
                          List<ProjectMemberSummaryDto> clients, ProjectMemberSummaryDto client,
                          String bankAccount, Long vatRateId, boolean packageApplied, Long offerPackageId,
                          Long workExecutorId) {
        this(id, name, address, googlePlaceId, formattedAddress, latitude, longitude, area, startDate, endDate,
                status, members, clients, client, bankAccount, vatRateId, packageApplied, offerPackageId,
                workExecutorId, null, false, null, false);
    }
}
