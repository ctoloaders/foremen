package com.foremen.service.workercost;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.foremen.dao.model.WorkerTypeEntity;

/** FOR-06-01 bug #24: the worker type is taken from the project membership, then the user, then the base. */
class WorkerProfileProjectTypeTest {

    private static WorkerTypeEntity type(long id, boolean active) {
        WorkerTypeEntity t = new WorkerTypeEntity();
        t.setId(id);
        t.setActive(active);
        return t;
    }

    @Test
    void projectTypeWinsOverUserType() {
        WorkerTypeEntity user = type(1, true);
        WorkerTypeEntity onProject = type(2, true);
        WorkerProfile p = new WorkerProfile(7L, user, BigDecimal.ZERO, Map.of(35L, onProject));
        assertThat(p.typeFor(35L)).isSameAs(onProject);
        assertThat(p.typeSourceFor(35L)).isEqualTo(WorkerProfile.TypeSource.PROJECT);
        assertThat(p.typeFor(36L)).isSameAs(user);
        assertThat(p.typeSourceFor(36L)).isEqualTo(WorkerProfile.TypeSource.USER);
    }

    @Test
    void inactiveProjectTypeFallsBackToUser() {
        WorkerTypeEntity user = type(1, true);
        WorkerProfile p = new WorkerProfile(7L, user, BigDecimal.ZERO, Map.of(35L, type(2, false)));
        assertThat(p.typeFor(35L)).isSameAs(user);
    }

    @Test
    void noTypesMeansBase() {
        WorkerProfile p = new WorkerProfile(7L, null, BigDecimal.ZERO);
        assertThat(p.typeSourceFor(35L)).isEqualTo(WorkerProfile.TypeSource.BASE);
        assertThat(WorkerProfile.resolve(p, null, 35L).baseTierFallback()).isTrue();
    }
}
