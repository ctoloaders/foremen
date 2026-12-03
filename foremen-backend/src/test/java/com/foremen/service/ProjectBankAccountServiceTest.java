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
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import com.foremen.dao.ProjectDao;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.WorkExecutorBankAccountEntity;
import com.foremen.dao.model.WorkExecutorEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.bank.link.BankLedgerAudit;

/** Unit tests for {@link ProjectBankAccountService} (FOR-11-06b): the account is chosen from the executor. */
class ProjectBankAccountServiceTest {

    private static final String PL_IBAN = "PL61109010140000071219812874";

    private ProjectDao projectDao;
    private BankLedgerAudit audit;
    private ProjectBankAccountService service;
    private ProjectEntity project;
    private WorkExecutorBankAccountEntity first;
    private WorkExecutorBankAccountEntity second;

    @BeforeEach
    void setUp() {
        projectDao = mock(ProjectDao.class);
        audit = mock(BankLedgerAudit.class);
        service = new ProjectBankAccountService(projectDao, audit);
        project = new ProjectEntity();
        when(projectDao.findById(7L)).thenReturn(Optional.of(project));
        first = account(11L, "PL61 1090 1014 0000 0712 1981 2874");
        second = account(12L, "PL27 1140 2004 0000 3002 0135 5387");
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static WorkExecutorBankAccountEntity account(long id, String number) {
        WorkExecutorBankAccountEntity a = new WorkExecutorBankAccountEntity();
        a.setId(id);
        a.setAccountNumber(number);
        return a;
    }

    private void executorWith(WorkExecutorBankAccountEntity... accounts) {
        WorkExecutorEntity executor = new WorkExecutorEntity();
        executor.setId(3L);
        executor.getBankAccounts().addAll(List.of(accounts));
        project.setWorkExecutor(executor);
    }

    private static void login(String name, String role) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                name, "n/a", List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    @Test
    void adminChoosesAnAccountOfTheExecutor() {
        login("1", "ADMIN");
        executorWith(first, second);

        String stored = service.set(7L, 12L);

        assertThat(stored).isEqualTo("PL27114020040000300201355387");
        assertThat(project.getBankAccount()).isEqualTo("PL27114020040000300201355387");
        assertThat(project.getWorkExecutorBankAccount()).isSameAs(second);
        verify(projectDao).save(project);
    }

    @Test
    @SuppressWarnings("unchecked")
    void auditRowIsMaskedToTheLastFourCharacters() {
        login("1", "ADMIN");
        executorWith(first);

        service.set(7L, 11L);

        ArgumentCaptor<Map<String, Object>> after = ArgumentCaptor.forClass(Map.class);
        verify(audit).write(eq(ProjectEntity.class), eq(7L), eq("UPDATE"), any(), after.capture());
        assertThat(String.valueOf(after.getValue().get("bankAccount"))).endsWith("2874").doesNotContain("PL61");
    }

    @Test
    void anActiveManagerMemberIsForbidden() {
        login("5", "MANAGER");
        executorWith(first);

        assertThatThrownBy(() -> service.set(7L, 11L))
                .isInstanceOfSatisfying(ForemenApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(e.getMessageCode()).isEqualTo("error.project.bankAccount.forbidden");
                });
        verify(projectDao, never()).save(any());
    }

    @Test
    void anAccountNeedsAnExecutorFirst() {
        login("1", "ADMIN");

        assertThatThrownBy(() -> service.set(7L, 11L))
                .isInstanceOfSatisfying(ForemenApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getMessageCode()).isEqualTo("error.project.bankAccount.executorRequired");
                });
        assertThat(project.getBankAccount()).isNull();
    }

    @Test
    void anAccountOfAnotherExecutorIsRejected() {
        login("1", "ADMIN");
        executorWith(first);

        assertThatThrownBy(() -> service.set(7L, 99L))
                .isInstanceOfSatisfying(ForemenApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.getMessageCode()).isEqualTo("error.project.bankAccount.notOfExecutor");
                });
        verify(projectDao, never()).save(any());
    }

    @Test
    void nullClearsTheLinkAndTheNumber() {
        login("1", "ADMIN");
        executorWith(first);
        service.set(7L, 11L);

        assertThat(service.set(7L, null)).isNull();

        assertThat(project.getBankAccount()).isNull();
        assertThat(project.getWorkExecutorBankAccount()).isNull();
    }

    @Test
    void unknownProjectIs404() {
        login("1", "ADMIN");
        when(projectDao.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.set(99L, 11L))
                .isInstanceOfSatisfying(ForemenApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void payeeNumberNormalisesAnIbanAndKeepsOtherTextStripped() {
        assertThat(ProjectBankAccountService.payeeNumber("pl61 1090 1014 0000 0712 1981 2874")).isEqualTo(PL_IBAN);
        assertThat(ProjectBankAccountService.payeeNumber("not an iban 123")).isEqualTo("NOTANIBAN123");
        assertThat(ProjectBankAccountService.payeeNumber("  ")).isNull();
    }

    @Test
    void maskKeepsTheLastFourCharacters() {
        assertThat(ProjectBankAccountService.mask(PL_IBAN)).endsWith("2874").doesNotContain("PL61");
        assertThat(ProjectBankAccountService.mask(null)).isNull();
    }
}
