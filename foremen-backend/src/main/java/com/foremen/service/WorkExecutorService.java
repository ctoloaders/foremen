package com.foremen.service;

import com.foremen.dao.WorkExecutorDao;
import com.foremen.dao.model.WorkExecutorBankAccountEntity;
import com.foremen.dao.model.WorkExecutorEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.audit.AuditLogDao;
import com.foremen.service.model.WorkExecutorBankAccountModel;
import com.foremen.service.model.WorkExecutorServiceExtendedModel;
import com.foremen.service.model.WorkExecutorServiceModel;
import com.foremen.service.model.mapper.WorkExecutorServiceMapper;
import jakarta.persistence.EntityManager;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * FOR-05-14 R1: work executor directory. Validates the NIP (ten digits, checksum) and that every bank
 * account number is non-empty before the model reaches the entity.
 */
@Service
@RequiredArgsConstructor
@Getter
public class WorkExecutorService implements AdminService<
        WorkExecutorServiceModel, WorkExecutorServiceExtendedModel, WorkExecutorEntity, Long> {

    public static final String NIP_INVALID_MESSAGE = "error.workExecutor.nip.invalid";
    public static final String ACCOUNT_REQUIRED_MESSAGE = "error.workExecutor.account.required";
    public static final String DEFAULT_ACCOUNT_MESSAGE = "error.workExecutor.account.defaultDuplicate";

    private final WorkExecutorDao dao;
    private final WorkExecutorServiceMapper mapper;
    private final AuditLogDao auditLogDao;
    private final EntityManager entityManager;
    private final WorkExecutorBankAccountLinker bankAccountLinker;
    private final com.foremen.dao.ProjectDao projectDao;
    private final ProjectBankAccountService bankAccountService;
    private final Class<WorkExecutorEntity> daoModelClass = WorkExecutorEntity.class;

    /** Optional Google Places lookup (FOR-05-14 bugfix). */
    private com.foremen.service.google.GooglePlacesService googlePlacesService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setGooglePlacesService(com.foremen.service.google.GooglePlacesService service) {
        this.googlePlacesService = service;
    }

    @Override
    public void validateCreate(WorkExecutorServiceExtendedModel model) {
        validate(model);
    }

    @Override
    public void validateUpdate(WorkExecutorEntity existing, WorkExecutorServiceExtendedModel update) {
        validate(update);
    }

    /** R1.9: link the new accounts to the matching integration accounts. */
    @Override
    public void afterCreate(WorkExecutorEntity entity) {
        fillPlaceDetails(entity);
        bankAccountLinker.relink(entity);
    }

    /** R1.10: recompute the links after the account numbers of the executor changed. */
    @Override
    @Transactional
    public WorkExecutorServiceExtendedModel update(Long id, WorkExecutorServiceExtendedModel model) {
        // FOR-11-06b: the accounts are rewritten on update (new rows, no ids in the request), so remember
        // which project took which account and what the accounts looked like, and relink afterwards.
        java.util.List<Object[]> linked = projectDao.findLinkedAccountsByExecutor(id);
        java.util.List<String[]> before = new java.util.ArrayList<>();
        if (!linked.isEmpty()) {
            for (WorkExecutorBankAccountEntity account : dao.findById(id).orElseThrow().getBankAccounts()) {
                before.add(new String[] {String.valueOf(account.getId()), normalizeNumber(account.getAccountNumber())});
            }
        }
        AdminService.super.update(id, model);
        WorkExecutorEntity entity = dao.findById(id).orElseThrow();
        fillPlaceDetails(entity);
        bankAccountLinker.relink(entity);
        entityManager.flush();
        relinkProjects(linked, before, entity);
        return mapper.toServiceExtendedModel(entity);
    }

    /**
     * Keeps the projects' payee in step with the executor's accounts (FOR-11-06b). The account a project
     * took is found again by its number; when the number was edited it is found by its position, as long
     * as the number of accounts did not change. Otherwise (the account was removed) the project is
     * cleared, so a payee that no longer exists is never printed on a document.
     */
    private void relinkProjects(java.util.List<Object[]> linked, java.util.List<String[]> before,
                                WorkExecutorEntity entity) {
        if (linked == null || linked.isEmpty()) {
            return;
        }
        java.util.List<WorkExecutorBankAccountEntity> stored = entity.getBankAccounts();
        for (Object[] row : linked) {
            Long projectId = (Long) row[0];
            String oldAccountId = String.valueOf(row[1]);
            int oldIndex = -1;
            String oldNumber = null;
            for (int i = 0; i < before.size(); i++) {
                if (before.get(i)[0].equals(oldAccountId)) {
                    oldIndex = i;
                    oldNumber = before.get(i)[1];
                    break;
                }
            }
            WorkExecutorBankAccountEntity next = null;
            for (WorkExecutorBankAccountEntity account : stored) {
                if (oldNumber != null && oldNumber.equals(normalizeNumber(account.getAccountNumber()))) {
                    next = account;
                    break;
                }
            }
            if (next == null && oldIndex >= 0 && stored.size() == before.size()) {
                next = stored.get(oldIndex);
            }
            WorkExecutorBankAccountEntity target = next;
            projectDao.findById(projectId).ifPresent(project -> {
                bankAccountService.apply(project, target);
                projectDao.save(project);
            });
        }
    }

    private static String normalizeNumber(String number) {
        return number == null ? null : number.replaceAll("\\s+", "").toUpperCase(java.util.Locale.ROOT);
    }

    /** Resolves the formatted address and coordinates when only a place id came in. */
    private void fillPlaceDetails(WorkExecutorEntity entity) {
        String placeId = entity.getGooglePlaceId();
        if (googlePlacesService == null || placeId == null || placeId.isBlank()
                || entity.getFormattedAddress() != null
                || entity.getLatitude() != null) {
            return;
        }
        com.foremen.controller.model.PlaceDetailsDto details =
                googlePlacesService.resolveDetails(placeId);
        if (details != null) {
            entity.setFormattedAddress(details.formattedAddress());
            entity.setLatitude(details.latitude());
            entity.setLongitude(details.longitude());
        }
    }

    private void validate(WorkExecutorServiceExtendedModel model) {
        if (!NipValidator.isValidNip(model.nip())) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, NIP_INVALID_MESSAGE);
        }
        List<WorkExecutorBankAccountModel> accounts = model.bankAccounts();
        if (accounts == null) {
            return;
        }
        long defaults = 0;
        for (WorkExecutorBankAccountModel account : accounts) {
            String number = WorkExecutorServiceMapper.stripWhitespace(account.accountNumber());
            if (number == null || number.isEmpty()) {
                throw new ForemenApiException(HttpStatus.BAD_REQUEST, ACCOUNT_REQUIRED_MESSAGE);
            }
            if (account.defaultAccount()) {
                defaults++;
            }
        }
        if (defaults > 1) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, DEFAULT_ACCOUNT_MESSAGE);
        }
    }
}
