package com.foremen.service;

import com.foremen.dao.WorkExecutorDao;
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
        AdminService.super.update(id, model);
        WorkExecutorEntity entity = dao.findById(id).orElseThrow();
        fillPlaceDetails(entity);
        bankAccountLinker.relink(entity);
        entityManager.flush();
        return mapper.toServiceExtendedModel(entity);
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
