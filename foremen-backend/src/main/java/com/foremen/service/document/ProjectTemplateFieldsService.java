package com.foremen.service.document;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.foremen.dao.ProjectDao;
import com.foremen.dao.ProjectMemberDao;
import com.foremen.dao.UserDao;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.ProjectMemberEntity;
import com.foremen.dao.model.UserEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.audit.AuditLogDao;
import com.foremen.service.audit.AuditLogEntity;

import lombok.RequiredArgsConstructor;

/**
 * Writes the project-owned values a document template could not merge, and records them as one
 * {@code Project} audit row. A value that lives on the client user is still audited as a change of
 * this project, not as a separate user change. The snapshots are flat maps of the submitted
 * property paths.
 */
@Service
@RequiredArgsConstructor
public class ProjectTemplateFieldsService {

    static final String OPERATION = "UPDATE_PROJECT_FIELDS";

    private static final String EMPTY = "error.project.templateFields.empty";
    private static final String UNKNOWN = "error.project.templateFields.unknown";
    private static final String INVALID = "error.project.templateFields.invalid";
    private static final String NO_CLIENT = "error.project.templateFields.noClient";
    private static final String NOT_FOUND = "error.entity.not.found";
    private static final String EMAIL_TAKEN = "error.user.email.already.exists";

    static final Set<String> WRITABLE = Set.of(
            "client.name",
            "client.lastName",
            "client.email",
            "client.address",
            "client.pesel",
            "client.idDocument",
            "property.worksAddress",
            "property.usableArea",
            "schedule.beginDate",
            "schedule.closeDate",
            "client.nip",
            "client.phone",
            "executor.companyName",
            "executor.companyAddress",
            "executor.nip",
            "executor.regon",
            "executor.companyEmail",
            "executor.companyRepresentativeName",
            "executor.companyRepresentativeRole");

    private static final ObjectMapper AUDIT_JSON = new ObjectMapper();

    private final ProjectDao projectDao;
    private final ProjectMemberDao projectMemberDao;
    private final UserDao userDao;
    private final AuditLogDao auditLogDao;
    private final ProjectTemplateViewService templateViewService;
    private final com.foremen.service.client.ClientProfileService clientProfileService;

    /** Bugfix round 2: executor.* writes; optional so plain unit tests can omit it. */
    private ContractPartyFieldsWriter partyWriter;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setPartyWriter(ContractPartyFieldsWriter writer) {
        this.partyWriter = writer;
    }

    /**
     * Applies {@code fields} (property path → JSON value) and writes one audit row on the project.
     *
     * @return the project template view after the write
     */
    @Transactional
    public ProjectTemplateViewDTO update(Long projectId, Map<String, Object> fields) {
        if (fields == null || fields.isEmpty()) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, EMPTY);
        }
        for (String key : fields.keySet()) {
            if (!WRITABLE.contains(key)) {
                throw new ForemenApiException(HttpStatus.BAD_REQUEST, UNKNOWN, key);
            }
        }

        ProjectEntity project = projectDao.findById(projectId)
                .orElseThrow(() -> new ForemenApiException(HttpStatus.NOT_FOUND, NOT_FOUND, "projectId", projectId));
        UserEntity client = primaryClient(projectId);
        if (needsClient(fields) && client == null) {
            throw new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, NO_CLIENT);
        }

        Map<String, Object> before = new LinkedHashMap<>();
        for (String key : fields.keySet()) {
            before.put(key, valueOf(key, project, client));
        }

        if (fields.containsKey("client.name")) {
            client.setName(text(fields.get("client.name"), "client.name"));
        }
        if (fields.containsKey("client.lastName")) {
            client.setName(withLastName(client.getName(), text(fields.get("client.lastName"), "client.lastName")));
        }
        if (fields.containsKey("client.email")) {
            String email = text(fields.get("client.email"), "client.email");
            userDao.findByEmailIgnoreCase(email).ifPresent(other -> {
                if (client.getId() == null || !client.getId().equals(other.getId())) {
                    throw new ForemenApiException(HttpStatus.CONFLICT, EMAIL_TAKEN, email);
                }
            });
            client.setEmail(email);
        }
        // Bugfix round 2: the client address lives on the client profile only; it no
        // longer overwrites the project works address (written back below).
        if (fields.containsKey("client.address")) {
            text(fields.get("client.address"), "client.address");
        }
        if (fields.containsKey("client.pesel")) {
            client.setPesel(text(fields.get("client.pesel"), "client.pesel"));
        }
        if (fields.containsKey("client.idDocument")) {
            client.setIdentityDocument(text(fields.get("client.idDocument"), "client.idDocument"));
        }
        if (fields.containsKey("property.worksAddress")) {
            writeAddress(project, text(fields.get("property.worksAddress"), "property.worksAddress"));
        }
        if (fields.containsKey("property.usableArea")) {
            project.setArea(number(fields.get("property.usableArea"), "property.usableArea"));
        }
        if (fields.containsKey("schedule.beginDate")) {
            project.setStartDate(date(fields.get("schedule.beginDate"), "schedule.beginDate"));
        }
        if (fields.containsKey("schedule.closeDate")) {
            project.setEndDate(date(fields.get("schedule.closeDate"), "schedule.closeDate"));
        }

        // FOR-05-14 R2.6: values entered at signing are written back to the client's profile in the
        // same transaction; the profile service also audits and publishes the notification event.
        if (client != null && (fields.containsKey("client.name") || fields.containsKey("client.lastName")
                || fields.containsKey("client.email") || fields.containsKey("client.address"))) {
            clientProfileService.writeBack(client,
                    fields.containsKey("client.name") || fields.containsKey("client.lastName")
                            ? client.getName() : null,
                    fields.containsKey("client.email") ? client.getEmail() : null,
                    fields.containsKey("client.address") ? text(fields.get("client.address"), "client.address")
                            : null);
        }

        // Bugfix round 2: executor values go to the linked work executor, identity values
        // to the client profile (the user row keeps PESEL and document in sync).
        if (fields.keySet().stream().anyMatch(ContractPartyFieldsWriter.EXECUTOR_KEYS::contains)) {
            if (partyWriter == null) {
                throw new ForemenApiException(HttpStatus.BAD_REQUEST, UNKNOWN, "executor");
            }
            partyWriter.write(project, fields);
        }
        if (client != null) {
            Map<String, String> identity = identityValues(fields);
            if (!identity.isEmpty()) {
                clientProfileService.writeBackIdentity(client, identity);
            }
        }
        Map<String, Object> after = new LinkedHashMap<>();
        for (String key : fields.keySet()) {
            after.put(key, valueOf(key, project, client));
        }
        writeAudit(project, before, after);
        return templateViewService.getView(projectId);
    }

    private static boolean needsClient(Map<String, Object> fields) {
        return fields.containsKey("client.name")
                || fields.containsKey("client.nip")
                || fields.containsKey("client.phone")
                || fields.containsKey("client.address")
                || fields.containsKey("client.lastName")
                || fields.containsKey("client.email")
                || fields.containsKey("client.pesel")
                || fields.containsKey("client.idDocument");
    }

    private UserEntity primaryClient(Long projectId) {
        List<ProjectMemberEntity> members = projectMemberDao.findByProjectIdWithUserAndRole(projectId);
        for (ProjectMemberEntity member : members) {
            if (member.getUser() == null || member.getProjectRole() == null) {
                continue;
            }
            if ("CLIENT".equals(member.getProjectRole().getCode())) {
                return member.getUser();
            }
        }
        return null;
    }

    private static void writeAddress(ProjectEntity project, String address) {
        project.setAddress(address);
        project.setFormattedAddress(address);
    }

    private static String withLastName(String fullName, String lastName) {
        if (fullName == null || fullName.isBlank()) {
            return lastName;
        }
        String trimmed = fullName.trim();
        int space = trimmed.lastIndexOf(' ');
        if (space < 0) {
            return trimmed + " " + lastName;
        }
        return trimmed.substring(0, space + 1) + lastName;
    }

    /** The stored value for one path, as it will appear in the flat audit snapshot. */
    /** Snapshot value of one path: executor and client-profile paths read their owner. */
    private Object valueOf(String key, ProjectEntity project, UserEntity client) {
        if (ContractPartyFieldsWriter.EXECUTOR_KEYS.contains(key)) {
            return partyWriter == null ? null : partyWriter.currentValue(key, project);
        }
        if (client != null && PROFILE_KEYS.contains(key)) {
            var p = clientProfileService.ensureForUser(client);
            if (p != null) {
                return switch (key) {
                    case "client.nip" -> p.getNip();
                    case "client.phone" -> p.getPhone();
                    default -> p.getAddress();
                };
            }
        }
        return currentValue(key, project, client);
    }

    private static final Set<String> PROFILE_KEYS =
            Set.of("client.nip", "client.phone", "client.address");

    /** The client-profile identity values in {@code fields}, validated. */
    private static Map<String, String> identityValues(Map<String, Object> fields) {
        Map<String, String> out = new LinkedHashMap<>();
        if (fields.containsKey("client.nip")) {
            String raw = text(fields.get("client.nip"), "client.nip");
            out.put("nip", ContractPartyFieldsWriter.nip(raw, "client.nip"));
        }
        if (fields.containsKey("client.phone")) {
            out.put("phone", text(fields.get("client.phone"), "client.phone"));
        }
        if (fields.containsKey("client.pesel")) {
            out.put("pesel", text(fields.get("client.pesel"), "client.pesel"));
        }
        if (fields.containsKey("client.idDocument")) {
            String doc = text(fields.get("client.idDocument"), "client.idDocument");
            out.put("idDocument", doc);
        }
        return out;
    }

    private static Object currentValue(String key, ProjectEntity project, UserEntity client) {
        return switch (key) {
            case "client.name" -> client == null ? null : blankToNull(client.getName());
            case "client.lastName" -> client == null ? null : lastName(client.getName());
            case "client.email" -> client == null ? null : blankToNull(client.getEmail());
            case "client.pesel" -> client == null ? null : blankToNull(client.getPesel());
            case "client.idDocument" -> client == null ? null : blankToNull(client.getIdentityDocument());
            case "client.address", "property.worksAddress" -> address(project);
            case "property.usableArea" -> project.getArea();
            case "schedule.beginDate" -> project.getStartDate() == null ? null : project.getStartDate().toString();
            case "schedule.closeDate" -> project.getEndDate() == null ? null : project.getEndDate().toString();
            default -> null;
        };
    }

    private static String address(ProjectEntity project) {
        String formatted = blankToNull(project.getFormattedAddress());
        return formatted != null ? formatted : blankToNull(project.getAddress());
    }

    private static String lastName(String fullName) {
        if (fullName == null) {
            return null;
        }
        String trimmed = fullName.trim();
        int space = trimmed.lastIndexOf(' ');
        if (space < 0) {
            return null;
        }
        String surname = trimmed.substring(space + 1).trim();
        return surname.isEmpty() ? null : surname;
    }

    private static String text(Object value, String key) {
        if (!(value instanceof String text) || text.isBlank()) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, INVALID, key);
        }
        return text.trim();
    }

    private static BigDecimal number(Object value, String key) {
        if (!(value instanceof Number number)) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, INVALID, key);
        }
        BigDecimal parsed = new BigDecimal(number.toString()).setScale(2, RoundingMode.HALF_UP);
        if (parsed.signum() <= 0) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, INVALID, key);
        }
        return parsed;
    }

    private static LocalDate date(Object value, String key) {
        if (!(value instanceof String text)) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, INVALID, key);
        }
        try {
            return LocalDate.parse(text.trim());
        } catch (DateTimeParseException ex) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, INVALID, key);
        }
    }

    private void writeAudit(ProjectEntity project, Map<String, Object> before, Map<String, Object> after) {
        AuditLogEntity row = new AuditLogEntity();
        row.setEntityClass(ProjectEntity.class.getSimpleName());
        row.setEntityId(project.getId());
        row.setOperation(OPERATION);
        row.setPerformedBy(performingUser());
        row.setPerformedAt(LocalDateTime.now());
        row.setSnapshotBefore(json(before));
        row.setSnapshotAfter(json(after));
        auditLogDao.save(row);
    }

    private static String json(Map<String, Object> values) {
        try {
            return AUDIT_JSON.writeValueAsString(values);
        } catch (Exception ex) {
            return "{}";
        }
    }

    private static String performingUser() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && auth.getName() != null && !auth.getName().isBlank()) {
            return auth.getName();
        }
        return "SYSTEM";
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
