package com.foremen.service.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.WorkExecutorEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.permission.ForemenPermissionEvaluator;

/** FOR-05-14 bugfix round 2: executor values typed in a document go to the linked executor. */
class ContractPartyFieldsWriterTest {

    private final ForemenPermissionEvaluator evaluator = mock(ForemenPermissionEvaluator.class);
    private final ContractPartyFieldsWriter writer = new ContractPartyFieldsWriter(evaluator);

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static void login(String role) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "1", null, List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    private static ProjectEntity projectWith(WorkExecutorEntity executor) {
        ProjectEntity project = new ProjectEntity();
        project.setWorkExecutor(executor);
        return project;
    }

    @Test
    void writesEveryValueToTheLinkedExecutor() {
        login("ADMIN");
        when(evaluator.isAllowed("ADMIN", "WORK_EXECUTORS", "UPDATE")).thenReturn(true);
        WorkExecutorEntity executor = new WorkExecutorEntity();
        executor.setGooglePlaceId("place-1");
        writer.write(projectWith(executor), Map.of(
                "executor.companyName", "Firma Sp. z o.o.",
                "executor.companyAddress", "ul. Nowa 1, Warszawa",
                "executor.nip", "525-224-84-81",
                "executor.regon", "123456785",
                "executor.companyEmail", "biuro@firma.pl",
                "executor.companyRepresentativeName", "Jan Nowak",
                "executor.companyRepresentativeRole", "Prezes"));
        assertThat(executor.getLegalName()).isEqualTo("Firma Sp. z o.o.");
        assertThat(executor.getAddress()).isEqualTo("ul. Nowa 1, Warszawa");
        assertThat(executor.getGooglePlaceId()).isNull();
        assertThat(executor.getNip()).isEqualTo("5252248481");
        assertThat(executor.getRegon()).isEqualTo("123456785");
        assertThat(executor.getEmail()).isEqualTo("biuro@firma.pl");
        assertThat(executor.getRepresentativeName()).isEqualTo("Jan Nowak");
        assertThat(executor.getRepresentativeRole()).isEqualTo("Prezes");
    }

    @Test
    void withoutLinkedExecutorIs422() {
        login("ADMIN");
        assertThatThrownBy(() -> writer.write(projectWith(null),
                Map.of("executor.regon", "123456785")))
                .isInstanceOfSatisfying(ForemenApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                    assertThat(e.getMessageCode()).isEqualTo(ContractPartyFieldsWriter.NO_EXECUTOR);
                });
    }

    @Test
    void managerWithoutUpdateGrantIs403AndNothingChanges() {
        login("MANAGER");
        when(evaluator.isAllowed("MANAGER", "WORK_EXECUTORS", "UPDATE")).thenReturn(false);
        WorkExecutorEntity executor = new WorkExecutorEntity();
        assertThatThrownBy(() -> writer.write(projectWith(executor),
                Map.of("executor.regon", "123456785")))
                .isInstanceOfSatisfying(ForemenApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThat(executor.getRegon()).isNull();
    }
}
