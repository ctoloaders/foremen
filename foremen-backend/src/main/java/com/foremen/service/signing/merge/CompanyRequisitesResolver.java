package com.foremen.service.signing.merge;

import java.util.Set;

import org.springframework.stereotype.Component;

import com.foremen.dao.model.CompanyProfileEntity;
import com.foremen.dao.model.WorkExecutorEntity;

/**
 * FOR-05-08 (Requirement 3.3): resolves the executor ({@code Wykonawca}) requisites placeholder
 * group. {@code companyName}, {@code companyAddress} and {@code nip} are read from the project's
 * linked {@link WorkExecutorEntity} (FOR-05-14 R1.6, table below shows the original company-profile
 * sources of the remaining tokens); the rest come from the single admin-managed
 * {@link CompanyProfileEntity} (design §Components resolver table
 * row {@code CompanyRequisitesResolver}; design key decision 7 / Open Question 1).
 *
 * <p>Templates name these fields as properties of the executor group on the print container:
 *
 * <table>
 *   <caption>Supported tokens</caption>
 *   <tr><th>Token</th><th>Source ({@link CompanyProfileEntity})</th></tr>
 *   <tr><td>{@code {executor.companyName}}</td><td>{@link CompanyProfileEntity#getFullName()}</td></tr>
 *   <tr><td>{@code {executor.companyAddress}}</td><td>{@link CompanyProfileEntity#getRegisteredAddress()}</td></tr>
 *   <tr><td>{@code {executor.nip}}</td><td>{@link CompanyProfileEntity#getNip()}</td></tr>
 *   <tr><td>{@code {executor.regon}}</td><td>{@link CompanyProfileEntity#getRegon()}</td></tr>
 *   <tr><td>{@code {executor.companyRepresentativeName}}</td><td>{@link CompanyProfileEntity#getRepresentativeName()}</td></tr>
 *   <tr><td>{@code {executor.companyRepresentativeRole}}</td><td>{@link CompanyProfileEntity#getRepresentativeRole()}</td></tr>
 *   <tr><td>{@code {executor.companyEmail}}</td><td>{@link CompanyProfileEntity#getEmail()}</td></tr>
 * </table>
 *
 * <p>Every token resolves to {@code null} (unresolved) when the {@code CompanyProfile} is absent or
 * the respective requisite field is blank — the optional requisites ({@code regon}, representative
 * name/role, email) are routinely absent and must surface as unresolved rather than empty text
 * (Requirement 3.4, null→unresolved).
 */
@Component
public class CompanyRequisitesResolver implements MergeFieldResolver {

    static final String TOKEN_NAME = "executor.companyName";
    static final String TOKEN_ADDRESS = "executor.companyAddress";
    static final String TOKEN_NIP = "executor.nip";
    static final String TOKEN_REGON = "executor.regon";
    static final String TOKEN_REPRESENTATIVE_NAME = "executor.companyRepresentativeName";
    static final String TOKEN_REPRESENTATIVE_ROLE = "executor.companyRepresentativeRole";
    static final String TOKEN_EMAIL = "executor.companyEmail";

    private static final Set<String> TOKENS = Set.of(
            TOKEN_NAME,
            TOKEN_ADDRESS,
            TOKEN_NIP,
            TOKEN_REGON,
            TOKEN_REPRESENTATIVE_NAME,
            TOKEN_REPRESENTATIVE_ROLE,
            TOKEN_EMAIL);

    @Override
    public boolean supports(String token) {
        return TOKENS.contains(token);
    }

    @Override
    public String resolve(String token, MergeContext ctx) {
        // FOR-05-14 R1.6: name, address and NIP come from the project's linked work executor. Without
        // one they stay unresolved; there is no fallback to the company profile.
        if (TOKEN_NAME.equals(token) || TOKEN_ADDRESS.equals(token) || TOKEN_NIP.equals(token)) {
            WorkExecutorEntity executor = ctx.workExecutor();
            if (executor == null) {
                return null;
            }
            return switch (token) {
                case TOKEN_NAME -> blankToNull(executor.getLegalName());
                case TOKEN_ADDRESS -> blankToNull(executor.getAddress());
                default -> blankToNull(executor.getNip());
            };
        }
        CompanyProfileEntity company = ctx.companyProfile();
        if (company == null) {
            return null;
        }
        return switch (token) {
            case TOKEN_REGON -> blankToNull(company.getRegon());
            case TOKEN_REPRESENTATIVE_NAME -> blankToNull(company.getRepresentativeName());
            case TOKEN_REPRESENTATIVE_ROLE -> blankToNull(company.getRepresentativeRole());
            case TOKEN_EMAIL -> blankToNull(company.getEmail());
            default -> null;
        };
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
