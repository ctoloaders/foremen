package com.foremen.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import com.foremen.dao.RoleDao;
import com.foremen.dao.UserDao;
import com.foremen.dao.model.RoleEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.audit.AuditLogDao;
import com.foremen.service.model.UserServiceExtendedModel;
import com.foremen.service.model.mapper.UserServiceMapper;

import jakarta.persistence.EntityManager;

/** FOR-02-07 bug #26: the e-mail is optional for a WORKER only. */
class UserServiceOptionalEmailTest {

    private static final long WORKER_ROLE_ID = 10L;
    private static final long MANAGER_ROLE_ID = 20L;

    private UserService service;

    @BeforeEach
    void setUp() {
        UserDao dao = mock(UserDao.class);
        RoleDao roleDao = mock(RoleDao.class);
        when(dao.findByEmail(any())).thenReturn(Optional.empty());
        when(roleDao.findById(WORKER_ROLE_ID)).thenReturn(Optional.of(role(WORKER_ROLE_ID, "WORKER")));
        when(roleDao.findById(MANAGER_ROLE_ID)).thenReturn(Optional.of(role(MANAGER_ROLE_ID, "MANAGER")));
        service = new UserService(dao, roleDao, mock(UserServiceMapper.class), mock(AuditLogDao.class),
                mock(EntityManager.class), null, mock(ProjectAccessCache.class), null, null);
    }

    @Test
    void workerWithoutEmailIsAccepted() {
        assertThatCode(() -> service.validateCreate(model(WORKER_ROLE_ID, null))).doesNotThrowAnyException();
        assertThatCode(() -> service.validateCreate(model(WORKER_ROLE_ID, ""))).doesNotThrowAnyException();
    }

    @Test
    void managerWithoutEmailIsRejected() {
        assertThatThrownBy(() -> service.validateCreate(model(MANAGER_ROLE_ID, null)))
                .isInstanceOfSatisfying(ForemenApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(ex.getMessageCode()).isEqualTo("error.user.email.required");
                });
    }

    private static RoleEntity role(long id, String code) {
        RoleEntity role = new RoleEntity();
        role.setId(id);
        role.setCode(code);
        return role;
    }

    private static UserServiceExtendedModel model(long roleId, String email) {
        return new UserServiceExtendedModel(
                null, "Test User", email, null, roleId, null, true, "ru",
                null, null, null, null, null, null);
    }
}
