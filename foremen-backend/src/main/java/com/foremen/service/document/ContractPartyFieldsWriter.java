package com.foremen.service.document;

import java.util.Map;
import java.util.Set;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.WorkExecutorEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.permission.ForemenPermissionEvaluator;
import com.foremen.service.NipValidator;

import lombok.RequiredArgsConstructor;

/**
 * FOR-05-14 bugfix round 2: writes the {@code executor.*} contract values typed in a document to
 * the project's linked work executor. Only a caller with {@code WORK_EXECUTORS} UPDATE may do it.
 */
@Component
@RequiredArgsConstructor
public class ContractPartyFieldsWriter {

    static final String NO_EXECUTOR = "error.project.templateFields.noExecutor";
    static final String FORBIDDEN = "error.project.templateFields.executorForbidden";
    static final String INVALID = "error.project.templateFields.invalid";
    private static final String RESOURCE = "WORK_EXECUTORS";
    private static final String ROLE_PREFIX = "ROLE_";

    static final Set<String> EXECUTOR_KEYS = Set.of(
            "executor.companyName",
            "executor.companyAddress",
            "executor.nip",
            "executor.regon",
            "executor.companyEmail",
            "executor.companyRepresentativeName",
            "executor.companyRepresentativeRole");

    private final ForemenPermissionEvaluator permissionEvaluator;

    /** The stored value of one {@code executor.*} path, for the audit snapshot. */
    public Object currentValue(String key, ProjectEntity project) {
        WorkExecutorEntity e = project.getWorkExecutor();
        if (e == null) {
            return null;
        }
        return switch (key) {
            case "executor.companyName" -> e.getLegalName();
            case "executor.companyAddress" -> e.getAddress();
            case "executor.nip" -> e.getNip();
            case "executor.regon" -> e.getRegon();
            case "executor.companyEmail" -> e.getEmail();
            case "executor.companyRepresentativeName" -> e.getRepresentativeName();
            case "executor.companyRepresentativeRole" -> e.getRepresentativeRole();
            default -> null;
        };
    }

    /**
     * Applies the {@code executor.*} entries of {@code fields} to the linked executor.
     *
     * @throws ForemenApiException 422 without a linked executor, 403 without
     *                             {@code WORK_EXECUTORS} UPDATE, 400 for a bad value
     */
    public void write(ProjectEntity project, Map<String, Object> fields) {
        WorkExecutorEntity e = project.getWorkExecutor();
        if (e == null) {
            throw new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, NO_EXECUTOR);
        }
        String role = callerRoleCode();
        if (role == null || !permissionEvaluator.isAllowed(role, RESOURCE, "UPDATE")) {
            throw new ForemenApiException(HttpStatus.FORBIDDEN, FORBIDDEN);
        }
        for (Map.Entry<String, Object> entry : fields.entrySet()) {
            String key = entry.getKey();
            if (!EXECUTOR_KEYS.contains(key)) {
                continue;
            }
            String value = text(entry.getValue(), key);
            switch (key) {
                case "executor.companyName" -> e.setLegalName(value);
                case "executor.companyAddress" -> setAddress(e, value);
                case "executor.nip" -> e.setNip(nip(value, key));
                case "executor.regon" -> e.setRegon(value);
                case "executor.companyEmail" -> e.setEmail(value);
                case "executor.companyRepresentativeName" -> e.setRepresentativeName(value);
                case "executor.companyRepresentativeRole" -> e.setRepresentativeRole(value);
                default -> { }
            }
        }
    }

    /** A typed address is not a verified place: the stored place values are cleared. */
    private static void setAddress(WorkExecutorEntity e, String value) {
        e.setAddress(value);
        e.setGooglePlaceId(null);
        e.setFormattedAddress(null);
        e.setLatitude(null);
        e.setLongitude(null);
    }

    /** Validates a NIP (10 digits with checksum) and returns it normalized. */
    public static String nip(String value, String key) {
        if (!NipValidator.isValidNip(value)) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, INVALID, key);
        }
        return NipValidator.normalize(value);
    }

    private static String text(Object value, String key) {
        if (!(value instanceof String s) || s.isBlank()) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, INVALID, key);
        }
        return s.trim();
    }

    private static String callerRoleCode() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) {
            return null;
        }
        for (GrantedAuthority ga : auth.getAuthorities()) {
            String authority = ga.getAuthority();
            if (authority != null && authority.startsWith(ROLE_PREFIX)) {
                return authority.substring(ROLE_PREFIX.length());
            }
        }
        return null;
    }
}
