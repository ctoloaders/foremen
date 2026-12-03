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
import com.foremen.dao.ProjectMemberDao;
import com.foremen.dao.WorkExecutorDao;
import com.foremen.dao.model.AssignmentStatus;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.WorkExecutorEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.bank.link.BankLedgerAudit;

/**
 * FOR-05-14 R1.4, R1.7: sets or clears the work executor of a project. This is the only write path of
 * {@code projects.work_executor_id}; the generic project update ignores the column.
 *
 * <p>The caller must be ADMIN, or an {@code ACTIVE} member of the project whose project role is
 * {@code MANAGER} (the controller adds {@code PROJECTS} UPDATE). Documents are not touched: a draft
 * keeps the body that was generated, and a frozen document keeps its PDF, so a change of executor
 * never alters an existing document (R1.7). It affects only documents merged afterwards.
 */
@Service
public class ProjectWorkExecutorService {

    static final String NOT_FOUND = "error.entity.not.found";
    static final String FORBIDDEN = "error.project.workExecutor.forbidden";
    static final String MANAGER_ROLE = "MANAGER";
    static final String ADMIN_ROLE = "ADMIN";

    private final ProjectDao projectDao;
    private final ProjectMemberDao projectMemberDao;
    private final WorkExecutorDao workExecutorDao;
    private final BankLedgerAudit audit;
    private final ProjectBankAccountService bankAccountService;

    public ProjectWorkExecutorService(ProjectDao projectDao,
                                      ProjectMemberDao projectMemberDao,
                                      WorkExecutorDao workExecutorDao,
                                      BankLedgerAudit audit,
                                      ProjectBankAccountService bankAccountService) {
        this.projectDao = projectDao;
        this.projectMemberDao = projectMemberDao;
        this.workExecutorDao = workExecutorDao;
        this.audit = audit;
        this.bankAccountService = bankAccountService;
    }

    /**
     * Sets (or clears, for a {@code null} id) the project's work executor.
     *
     * @param projectId      the project
     * @param workExecutorId the executor to link, or {@code null} to clear
     * @return the stored executor id, or {@code null} when cleared
     * @throws ForemenApiException 404 unknown project or executor; 403
     *                             {@code error.project.workExecutor.forbidden}
     */
    @Transactional
    public Long set(Long projectId, Long workExecutorId) {
        ProjectEntity project = projectId == null ? null : projectDao.findById(projectId).orElse(null);
        if (project == null) {
            throw new ForemenApiException(HttpStatus.NOT_FOUND, NOT_FOUND);
        }
        if (!callerMayEdit(projectId)) {
            throw new ForemenApiException(HttpStatus.FORBIDDEN, FORBIDDEN);
        }
        WorkExecutorEntity next = null;
        if (workExecutorId != null) {
            next = workExecutorDao.findById(workExecutorId)
                    .orElseThrow(() -> new ForemenApiException(HttpStatus.NOT_FOUND, NOT_FOUND));
        }
        Long previous = project.getWorkExecutor() == null ? null : project.getWorkExecutor().getId();
        project.setWorkExecutor(next);
        if (!java.util.Objects.equals(previous, workExecutorId)) {
            // A new executor means a new payee: the account is cleared, and chosen automatically only
            // when the executor has exactly one (FOR-11-06b). Several accounts need an explicit choice.
            bankAccountService.apply(project, null);
            if (next != null && next.getBankAccounts() != null && next.getBankAccounts().size() == 1) {
                bankAccountService.apply(project, next.getBankAccounts().get(0));
            }
        }
        projectDao.save(project);
        audit.write(ProjectEntity.class, projectId, "UPDATE", snapshot(previous), snapshot(workExecutorId));
        return workExecutorId;
    }

    /** Only ADMIN may change the executor. */
    private boolean callerMayEdit(Long projectId) {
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
        // Bugfix round 2: only ADMIN changes the executor (the contract parties change).
        return false;
    }

    private static Long callerUserId(Authentication auth) {
        String name = auth.getName();
        if (name == null || name.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(name.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static Map<String, Object> snapshot(Long workExecutorId) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("workExecutorId", workExecutorId);
        return m;
    }
}
