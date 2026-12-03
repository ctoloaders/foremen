package com.foremen.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import com.foremen.dao.ProjectDao;
import com.foremen.dao.ProjectMemberDao;
import com.foremen.dao.WorkExecutorDao;
import com.foremen.dao.model.AssignmentStatus;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.ProjectMemberEntity;
import com.foremen.dao.model.RoleEntity;
import com.foremen.dao.model.WorkExecutorBankAccountEntity;
import com.foremen.dao.model.WorkExecutorEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.bank.link.BankLedgerAudit;

/** Unit tests for {@link ProjectWorkExecutorService} (FOR-05-14 R1.4, R1.7). */
class ProjectWorkExecutorServiceTest {

    private ProjectDao projectDao;
    private ProjectMemberDao memberDao;
    private WorkExecutorDao executorDao;
    private BankLedgerAudit audit;
    private ProjectWorkExecutorService service;
    private ProjectEntity project;
    private WorkExecutorEntity executor;

    @BeforeEach
    void setUp() {
        projectDao = mock(ProjectDao.class);
        memberDao = mock(ProjectMemberDao.class);
        executorDao = mock(WorkExecutorDao.class);
        audit = mock(BankLedgerAudit.class);
        service = new ProjectWorkExecutorService(projectDao, memberDao, executorDao, audit,
                new ProjectBankAccountService(projectDao, audit));
        project = new ProjectEntity();
        executor = new WorkExecutorEntity();
        executor.setId(3L);
        when(projectDao.findById(7L)).thenReturn(Optional.of(project));
        when(executorDao.findById(3L)).thenReturn(Optional.of(executor));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static void login(String name, String role) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                name, "n/a", List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    @Test
    void adminLinksAndClearsTheExecutor() {
        login("1", "ADMIN");

        assertThat(service.set(7L, 3L)).isEqualTo(3L);
        assertThat(project.getWorkExecutor()).isSameAs(executor);
        verify(audit).write(eq(ProjectEntity.class), eq(7L), eq("UPDATE"), any(), any());

        assertThat(service.set(7L, null)).isNull();
        assertThat(project.getWorkExecutor()).isNull();
    }

    @Test
    void activeManagerMemberIsForbidden() {
        login("5", "MANAGER");
        ProjectMemberEntity m = new ProjectMemberEntity();
        RoleEntity role = new RoleEntity();
        role.setCode("MANAGER");
        m.setProjectRole(role);
        m.setAssignmentStatus(AssignmentStatus.ACTIVE);
        when(memberDao.findByUserIdAndProjectId(5L, 7L)).thenReturn(Optional.of(m));

        assertThatThrownBy(() -> service.set(7L, 3L))
                .isInstanceOfSatisfying(ForemenApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
        verify(projectDao, never()).save(any());
    }

    @Test
    void nonMemberIsForbiddenAndNothingChanges() {
        login("9", "MANAGER");
        when(memberDao.findByUserIdAndProjectId(9L, 7L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.set(7L, 3L))
                .isInstanceOfSatisfying(ForemenApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(e.getMessageCode()).isEqualTo("error.project.workExecutor.forbidden");
                });
        assertThat(project.getWorkExecutor()).isNull();
        verify(projectDao, never()).save(any());
    }

    @Test
    void unknownExecutorIs404() {
        login("1", "ADMIN");
        when(executorDao.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.set(7L, 99L))
                .isInstanceOfSatisfying(ForemenApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    private static WorkExecutorBankAccountEntity account(long id, String number) {
        WorkExecutorBankAccountEntity a = new WorkExecutorBankAccountEntity();
        a.setId(id);
        a.setAccountNumber(number);
        return a;
    }

    @Test
    void anExecutorWithOneAccountSelectsItAutomatically() {
        login("1", "ADMIN");
        executor.getBankAccounts().add(account(11L, "PL61109010140000071219812874"));

        service.set(7L, 3L);

        assertThat(project.getWorkExecutorBankAccount()).isNotNull();
        assertThat(project.getWorkExecutorBankAccount().getId()).isEqualTo(11L);
        assertThat(project.getBankAccount()).isEqualTo("PL61109010140000071219812874");
    }

    @Test
    void anExecutorWithSeveralAccountsLeavesTheChoiceToTheAdmin() {
        login("1", "ADMIN");
        executor.getBankAccounts().add(account(11L, "PL61109010140000071219812874"));
        executor.getBankAccounts().add(account(12L, "PL27114020040000300201355387"));

        service.set(7L, 3L);

        assertThat(project.getWorkExecutorBankAccount()).isNull();
        assertThat(project.getBankAccount()).isNull();
    }

    @Test
    void changingTheExecutorClearsTheAccount() {
        login("1", "ADMIN");
        executor.getBankAccounts().add(account(11L, "PL61109010140000071219812874"));
        executor.getBankAccounts().add(account(12L, "PL27114020040000300201355387"));
        WorkExecutorEntity other = new WorkExecutorEntity();
        other.setId(4L);
        other.getBankAccounts().add(account(21L, "PL10105000997603123456789123"));
        other.getBankAccounts().add(account(22L, "PL83101010230000261395100000"));
        when(executorDao.findById(4L)).thenReturn(Optional.of(other));
        service.set(7L, 3L);
        project.setWorkExecutorBankAccount(executor.getBankAccounts().get(0));
        project.setBankAccount("PL61109010140000071219812874");

        service.set(7L, 4L);

        assertThat(project.getWorkExecutorBankAccount()).isNull();
        assertThat(project.getBankAccount()).isNull();
    }

    @Test
    void clearingTheExecutorClearsTheAccountToo() {
        login("1", "ADMIN");
        project.setWorkExecutor(executor);
        project.setWorkExecutorBankAccount(account(11L, "PL61109010140000071219812874"));
        project.setBankAccount("PL61109010140000071219812874");

        service.set(7L, null);

        assertThat(project.getWorkExecutor()).isNull();
        assertThat(project.getWorkExecutorBankAccount()).isNull();
        assertThat(project.getBankAccount()).isNull();
    }

    @Test
    void reselectingTheSameExecutorKeepsTheAccount() {
        login("1", "ADMIN");
        project.setWorkExecutor(executor);
        WorkExecutorBankAccountEntity chosen = account(11L, "PL61109010140000071219812874");
        project.setWorkExecutorBankAccount(chosen);
        project.setBankAccount("PL61109010140000071219812874");

        service.set(7L, 3L);

        assertThat(project.getWorkExecutorBankAccount()).isSameAs(chosen);
    }
}
