package com.foremen.service.procurement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.foremen.dao.model.MaterialTypeEntity;

import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;

/** FOR-05-15 (R6.1, R6.7): the AI import stores the MaterialType matched by RU/PL name, case-insensitively. */
class ProjectMaterialAiServiceTypeTest {

    @SuppressWarnings("unchecked")
    private ProjectMaterialAiService service(List<MaterialTypeEntity> found, TypedQuery<MaterialTypeEntity>[] holder) {
        EntityManager em = mock(EntityManager.class);
        TypedQuery<MaterialTypeEntity> query = mock(TypedQuery.class);
        when(em.createQuery(anyString(), eq(MaterialTypeEntity.class))).thenReturn(query);
        when(query.setParameter(anyString(), org.mockito.ArgumentMatchers.any())).thenReturn(query);
        when(query.setMaxResults(1)).thenReturn(query);
        when(query.getResultList()).thenReturn(found);
        holder[0] = query;
        return new ProjectMaterialAiService(em, null, null);
    }

    @Test
    @DisplayName("a known type name is matched through a lower-cased parameter")
    @SuppressWarnings("unchecked")
    void matchesTheTypeByLowerCasedName() {
        MaterialTypeEntity tile = new MaterialTypeEntity();
        tile.setId(5L);
        TypedQuery<MaterialTypeEntity>[] holder = new TypedQuery[1];
        ProjectMaterialAiService service = service(List.of(tile), holder);

        assertThat(service.matchMaterialType("  Płytki ")).isSameAs(tile);
        verify(holder[0]).setParameter("n", "płytki");
    }

    @Test
    @DisplayName("no match or a blank name leaves the type null (only 'Add as approved' is offered)")
    @SuppressWarnings("unchecked")
    void noMatchLeavesTypeNull() {
        TypedQuery<MaterialTypeEntity>[] holder = new TypedQuery[1];
        ProjectMaterialAiService service = service(List.of(), holder);

        assertThat(service.matchMaterialType("unknown")).isNull();
        assertThat(service.matchMaterialType("  ")).isNull();
        assertThat(service.matchMaterialType(null)).isNull();
    }
}
