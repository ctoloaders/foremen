package com.foremen.service;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.foremen.dao.ProjectDao;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.WorkExecutorBankAccountEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.bank.link.BankLedgerAudit;

/**
 * FOR-11-06b: the payee bank account of a project is chosen from the bank accounts of the project's work
 * executor. This is the only write path of {@code projects.bank_account} and
 * {@code projects.work_executor_bank_account_id}; the generic project update ignores both.
 *
 * <p>Only an ADMIN may choose or change the account. A project without a work executor cannot have an
 * account. Every change writes an audit row whose before / after values are masked to the last four
 * characters.
 */
@Service
public class ProjectBankAccountService {

    static final String NOT_FOUND = "error.entity.not.found";
    static final String FORBIDDEN = "error.project.bankAccount.forbidden";
    static final String EXECUTOR_REQUIRED = "error.project.bankAccount.executorRequired";
    static final String NOT_OF_EXECUTOR = "error.project.bankAccount.notOfExecutor";
    static final String ADMIN_ROLE = "ADMIN";

    private final ProjectDao projectDao;
    private final BankLedgerAudit audit;

    public ProjectBankAccountService(ProjectDao projectDao, BankLedgerAudit audit) {
        this.projectDao = projectDao;
        this.audit = audit;
    }

    /**
     * Chooses (or clears, for {@code null}) the project's payee account among its executor's accounts.
     *
     * @param projectId                 the project
     * @param workExecutorBankAccountId the executor account to use, or {@code null} to clear
     * @return the stored normalised number, or {@code null} when cleared
     * @throws ForemenApiException 404 unknown project; 403 {@code error.project.bankAccount.forbidden};
     *                             409 {@code error.project.bankAccount.executorRequired};
     *                             400 {@code error.project.bankAccount.notOfExecutor}
     */
    @Transactional
    public String set(Long projectId, Long workExecutorBankAccountId) {
        ProjectEntity project = projectId == null ? null : projectDao.findById(projectId).orElse(null);
        if (project == null) {
            throw new ForemenApiException(HttpStatus.NOT_FOUND, NOT_FOUND);
        }
        if (!callerIsAdmin()) {
            throw new ForemenApiException(HttpStatus.FORBIDDEN, FORBIDDEN);
        }
        String previous = project.getBankAccount();
        if (workExecutorBankAccountId == null) {
            apply(project, null);
        } else {
            if (project.getWorkExecutor() == null) {
                throw new ForemenApiException(HttpStatus.CONFLICT, EXECUTOR_REQUIRED);
            }
            WorkExecutorBankAccountEntity account = project.getWorkExecutor().getBankAccounts().stream()
                    .filter(a -> workExecutorBankAccountId.equals(a.getId()))
                    .findFirst()
                    .orElseThrow(() -> new ForemenApiException(HttpStatus.BAD_REQUEST, NOT_OF_EXECUTOR));
            apply(project, account);
        }
        projectDao.save(project);
        audit.write(ProjectEntity.class, projectId, "UPDATE", snapshot(previous), snapshot(project.getBankAccount()));
        return project.getBankAccount();
    }

    /**
     * Stores {@code account} as the project's payee (link and normalised number), or clears both.
     * No authorization check: callers (the executor change, the executor account sync) are authorized
     * themselves.
     */
    public void apply(ProjectEntity project, WorkExecutorBankAccountEntity account) {
        project.setWorkExecutorBankAccount(account);
        project.setBankAccount(account == null ? null : payeeNumber(account.getAccountNumber()));
    }

    /** The number as stored on the project: an IBAN when it is one, else the stripped upper-case text. */
    static String payeeNumber(String accountNumber) {
        if (accountNumber == null || accountNumber.isBlank()) {
            return null;
        }
        try {
            return IbanValidator.normalize(accountNumber);
        } catch (RuntimeException e) {
            String stripped = accountNumber.replaceAll("\\s+", "").toUpperCase(java.util.Locale.ROOT);
            return stripped.length() > 34 ? stripped.substring(0, 34) : stripped;
        }
    }

    /** Only the last four characters of a number are shown. */
    public static String mask(String number) {
        if (number == null || number.isBlank()) {
            return null;
        }
        String compact = number.replaceAll("\\s+", "");
        return compact.length() <= 4 ? compact : "\u2022\u2022\u2022\u2022" + compact.substring(compact.length() - 4);
    }

    private static boolean callerIsAdmin() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) {
            return false;
        }
        for (GrantedAuthority ga : auth.getAuthorities()) {
            String authority = ga.getAuthority();
            if (authority != null && ADMIN_ROLE.equals(
                    authority.startsWith("ROLE_") ? authority.substring("ROLE_".length()) : authority)) {
                return true;
            }
        }
        return false;
    }

    /** Audit snapshot holding only the masked account. */
    static Map<String, Object> snapshot(String account) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("bankAccount", mask(account));
        return m;
    }
}
