package com.foremen.service.client;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.foremen.config.security.CallerContext;
import com.foremen.dao.ClientProfileDao;
import com.foremen.dao.ProjectMemberDao;
import com.foremen.dao.UserDao;
import com.foremen.dao.model.ClientProfileEntity;
import com.foremen.dao.model.ClientType;
import com.foremen.dao.model.UserEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.ProjectAccessCache;
import com.foremen.service.audit.AuditLogDao;
import com.foremen.service.audit.AuditLogEntity;

import lombok.RequiredArgsConstructor;

/**
 * FOR-05-14 (R2.1 to R2.4, R2.9): one {@link ClientProfileEntity} per CLIENT user.
 *
 * <ul>
 *   <li>{@link #ensureForUser(UserEntity)} creates the profile when a CLIENT user is created or
 *       receives the role. It is idempotent.</li>
 *   <li>The own endpoints serve the caller (CLIENT only).</li>
 *   <li>The staff endpoints serve any client by user id. A CLIENT caller reaches only their own
 *       profile; ADMIN reaches every client; other roles reach clients who share a project with them.</li>
 *   <li>Every create and save writes an audit row.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class ClientProfileService {

    static final String CLIENT_ROLE_CODE = "CLIENT";
    static final String ADMIN_ROLE_CODE = "ADMIN";
    static final String INVALID_KEY = "error.clientProfile.invalid";
    static final String NIP_INVALID_KEY = "error.clientProfile.nip.invalid";
    static final String EMAIL_INVALID_KEY = "error.clientProfile.email.invalid";
    static final String NOT_CLIENT_KEY = "error.clientProfile.user.notClient";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ClientProfileDao dao;
    private final UserDao userDao;
    private final ProjectMemberDao projectMemberDao;
    private final ProjectAccessCache projectAccessCache;
    private final AuditLogDao auditLogDao;
    private final ApplicationEventPublisher eventPublisher;

    /** Optional Google Places lookup (FOR-05-14 bugfix). */
    private com.foremen.service.google.GooglePlacesService googlePlacesService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setGooglePlacesService(com.foremen.service.google.GooglePlacesService service) {
        this.googlePlacesService = service;
    }

    /**
     * Signing write-back (R2.6): stores values entered at signing into the profile of
     * {@code clientUser}. A {@code null} argument leaves that field unchanged. Writes one audit row and
     * publishes the notification event (R2.7) in the same transaction; does nothing when the user is
     * not a CLIENT or no value changed.
     */
    @Transactional
    public void writeBack(UserEntity clientUser, String name, String documentEmail, String address) {
        ClientProfileEntity profile = ensureForUser(clientUser);
        if (profile == null) {
            return;
        }
        String before = snapshot(profile);
        if (name != null) {
            profile.setName(trimToNull(name));
        }
        if (documentEmail != null) {
            profile.setDocumentEmail(trimToNull(documentEmail));
        }
        if (address != null) {
            profile.setAddress(trimToNull(address));
        }
        String after = snapshot(profile);
        if (before.equals(after)) {
            return;
        }
        ClientProfileEntity saved = dao.save(profile);
        auditRaw(before, after, "UPDATE", saved.getId());
        publishSaved(clientUser);
    }

    /**
     * Bugfix round 2 (FOR-05-14): stores identity and contact values entered at signing
     * ({@code nip}, {@code phone}, {@code pesel}, {@code idDocument}). A present NIP marks the
     * client as a company. Audits and notifies like {@link #writeBack}; no-op when nothing changed.
     */
    @Transactional
    public void writeBackIdentity(UserEntity clientUser, Map<String, String> values) {
        ClientProfileEntity profile = ensureForUser(clientUser);
        if (profile == null || values == null || values.isEmpty()) {
            return;
        }
        String before = snapshot(profile);
        if (values.containsKey("nip")) {
            profile.setClientType(ClientType.COMPANY);
            profile.setNip(normalizeNip(values.get("nip")));
        }
        if (values.containsKey("phone")) {
            profile.setPhone(trimToNull(values.get("phone")));
        }
        if (values.containsKey("pesel")) {
            profile.setPesel(trimToNull(values.get("pesel")));
        }
        if (values.containsKey("idDocument")) {
            profile.setIdDocument(trimToNull(values.get("idDocument")));
        }
        String after = snapshot(profile);
        if (before.equals(after)) {
            return;
        }
        ClientProfileEntity saved = dao.save(profile);
        auditRaw(before, after, "UPDATE", saved.getId());
        publishSaved(clientUser);
    }

    private void publishSaved(UserEntity clientUser) {
        Long callerId = CallerContext.currentUserId();
        eventPublisher.publishEvent(new ClientDataSavedEvent(clientUser.getId(),
                callerId != null && callerId.equals(clientUser.getId())));
    }

    /**
     * Creates an empty profile for a CLIENT user if none exists, prefilled from the user row.
     * A user with another role is ignored.
     *
     * @return the existing or created profile, or {@code null} for a non-CLIENT user
     */
    @Transactional
    public ClientProfileEntity ensureForUser(UserEntity user) {
        if (user == null || user.getId() == null || !isClient(user)) {
            return null;
        }
        return dao.findByUserId(user.getId()).orElseGet(() -> {
            ClientProfileEntity profile = new ClientProfileEntity();
            profile.setUser(user);
            profile.setClientType(ClientType.PERSON);
            profile.setName(user.getName());
            profile.setPhone(user.getPhone());
            profile.setDocumentEmail(user.getEmail());
            ClientProfileEntity saved = dao.save(profile);
            auditRaw(null, snapshot(saved), "CREATE", saved.getId());
            return saved;
        });
    }

    /** The caller's own profile. */
    @Transactional
    public ClientProfileDto getOwn() {
        return toDto(requireProfile(requireClientCaller()));
    }

    /** Saves the caller's own profile. */
    @Transactional
    public ClientProfileDto saveOwn(ClientProfileInput input) {
        return apply(requireClientCaller(), input);
    }

    /** Reads the profile of a client user for staff or for the client itself. */
    @Transactional
    public ClientProfileDto getByUserId(Long userId) {
        assertCanAccess(userId);
        return toDto(requireProfile(requireClientUser(userId)));
    }

    /** Saves the profile of a client user for staff or for the client itself. */
    @Transactional
    public ClientProfileDto saveByUserId(Long userId, ClientProfileInput input) {
        assertCanAccess(userId);
        return apply(requireClientUser(userId), input);
    }

    // --- internals ---

    private ClientProfileDto apply(UserEntity clientUser, ClientProfileInput input) {
        validate(input);
        ClientProfileEntity profile = requireProfile(clientUser);
        ClientType type = input.clientType() == null ? ClientType.PERSON : input.clientType();
        String before = snapshot(profile);

        profile.setClientType(type);
        profile.setName(trimToNull(input.name()));
        profile.setNip(type == ClientType.COMPANY ? normalizeNip(input.nip()) : null);
        profile.setAddress(trimToNull(input.address()));
        profile.setGooglePlaceId(trimToNull(input.googlePlaceId()));
        profile.setFormattedAddress(trimToNull(input.formattedAddress()));
        profile.setLatitude(input.latitude());
        profile.setLongitude(input.longitude());
        if (googlePlacesService != null && profile.getGooglePlaceId() != null
                && profile.getFormattedAddress() == null
                && profile.getLatitude() == null) {
            com.foremen.controller.model.PlaceDetailsDto details =
                    googlePlacesService.resolveDetails(profile.getGooglePlaceId());
            if (details != null) {
                profile.setFormattedAddress(details.formattedAddress());
                profile.setLatitude(details.latitude());
                profile.setLongitude(details.longitude());
            }
        }
        profile.setPhone(trimToNull(input.phone()));
        profile.setPesel(trimToNull(input.pesel()));
        profile.setIdDocument(trimToNull(input.idDocument()));
        profile.setDocumentEmail(trimToNull(input.documentEmail()));
        ClientProfileEntity saved = dao.save(profile);
        auditRaw(before, snapshot(saved), "UPDATE", saved.getId());
        publishSaved(clientUser);
        return toDto(saved);
    }

    private void validate(ClientProfileInput in) {
        if (in == null) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, INVALID_KEY);
        }
        if (tooLong(in.name(), 255) || tooLong(in.address(), 512) || tooLong(in.googlePlaceId(), 255) || tooLong(in.formattedAddress(), 500) || tooLong(in.phone(), 64)
                || tooLong(in.pesel(), 32) || tooLong(in.idDocument(), 128)
                || tooLong(in.documentEmail(), 255)) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, INVALID_KEY);
        }
        String email = trimToNull(in.documentEmail());
        if (email != null && !email.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, EMAIL_INVALID_KEY);
        }
        if (in.clientType() == ClientType.COMPANY) {
            String nip = normalizeNip(in.nip());
            if (nip != null && !nip.matches("\\d{10}")) {
                throw new ForemenApiException(HttpStatus.BAD_REQUEST, NIP_INVALID_KEY);
            }
        }
    }

    /** Removes spaces and dashes and an optional {@code PL} prefix; {@code null} for a blank value. */
    static String normalizeNip(String raw) {
        String value = trimToNull(raw);
        if (value == null) {
            return null;
        }
        value = value.replaceAll("[\\s-]", "");
        if (value.regionMatches(true, 0, "PL", 0, 2)) {
            value = value.substring(2);
        }
        return value;
    }

    private void assertCanAccess(Long targetUserId) {
        Long callerId = CallerContext.currentUserId();
        String role = CallerContext.currentRoleCode();
        if (callerId == null || role == null) {
            throw new ForemenApiException(HttpStatus.FORBIDDEN, "error.access.denied");
        }
        if (ADMIN_ROLE_CODE.equals(role) || callerId.equals(targetUserId)) {
            return;
        }
        if (CLIENT_ROLE_CODE.equals(role)) {
            throw new ForemenApiException(HttpStatus.FORBIDDEN, "error.access.denied");
        }
        Set<Long> callerProjects = projectAccessCache.get(callerId);
        Set<Long> clientProjects = projectMemberDao.findDistinctProjectIdsByUserId(targetUserId);
        boolean shared = clientProjects.stream().anyMatch(callerProjects::contains);
        if (!shared) {
            throw new ForemenApiException(HttpStatus.FORBIDDEN, "error.access.denied");
        }
    }

    private UserEntity requireClientCaller() {
        Long callerId = CallerContext.currentUserId();
        if (callerId == null || !CLIENT_ROLE_CODE.equals(CallerContext.currentRoleCode())) {
            throw new ForemenApiException(HttpStatus.FORBIDDEN, "error.access.denied");
        }
        return requireClientUser(callerId);
    }

    private UserEntity requireClientUser(Long userId) {
        UserEntity user = userDao.findById(userId)
                .orElseThrow(() -> new ForemenApiException(HttpStatus.NOT_FOUND, "error.entity.not.found", userId));
        if (!isClient(user)) {
            throw new ForemenApiException(HttpStatus.NOT_FOUND, NOT_CLIENT_KEY, userId);
        }
        return user;
    }

    private ClientProfileEntity requireProfile(UserEntity clientUser) {
        ClientProfileEntity profile = ensureForUser(clientUser);
        if (profile == null) {
            throw new ForemenApiException(HttpStatus.NOT_FOUND, NOT_CLIENT_KEY, clientUser.getId());
        }
        return profile;
    }

    private static boolean isClient(UserEntity user) {
        return user.getRole() != null && CLIENT_ROLE_CODE.equals(user.getRole().getCode());
    }

    private static ClientProfileDto toDto(ClientProfileEntity p) {
        return new ClientProfileDto(p.getId(), p.getUser().getId(), p.getClientType(), p.getName(),
                p.getNip(), p.getAddress(), p.getGooglePlaceId(), p.getFormattedAddress(),
                p.getLatitude(), p.getLongitude(), p.getPesel(), p.getIdDocument(),
                p.getPhone(), p.getDocumentEmail());
    }

    private static boolean tooLong(String value, int max) {
        return value != null && value.trim().length() > max;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String t = value.trim();
        return t.isEmpty() ? null : t;
    }

    // --- audit (R2.9) ---

    private void auditRaw(String before, String after, String operation, Long entityId) {
        AuditLogEntity log = new AuditLogEntity();
        log.setEntityClass(ClientProfileEntity.class.getSimpleName());
        log.setEntityId(entityId);
        log.setOperation(operation);
        Long caller = CallerContext.currentUserId();
        log.setPerformedBy(caller == null ? "SYSTEM" : String.valueOf(caller));
        log.setPerformedAt(LocalDateTime.now());
        log.setSnapshotBefore(before);
        log.setSnapshotAfter(after);
        auditLogDao.save(log);
    }

    private static String snapshot(ClientProfileEntity p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.getId());
        m.put("userId", p.getUser() == null ? null : p.getUser().getId());
        m.put("clientType", p.getClientType() == null ? null : p.getClientType().name());
        m.put("name", p.getName());
        m.put("nip", p.getNip());
        m.put("address", p.getAddress());
        m.put("googlePlaceId", p.getGooglePlaceId());
        m.put("pesel", p.getPesel());
        m.put("idDocument", p.getIdDocument());
        m.put("phone", p.getPhone());
        m.put("documentEmail", p.getDocumentEmail());
        try {
            return MAPPER.writeValueAsString(m);
        } catch (JsonProcessingException e) {
            return "{\"error\":\"serialization_failed\"}";
        }
    }
}
