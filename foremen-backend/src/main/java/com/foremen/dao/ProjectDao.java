package com.foremen.dao;

import java.util.Collection;
import java.util.List;

import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.ProjectStatus;
import org.springframework.stereotype.Repository;

@Repository
public interface ProjectDao extends AdminDao<ProjectEntity, Long> {

    /** {@code [projectId, executorBankAccountId]} of the projects whose payee comes from this executor. */
    @org.springframework.data.jpa.repository.Query(
            "select p.id, p.workExecutorBankAccount.id from ProjectEntity p "
                    + "where p.workExecutor.id = :executorId and p.workExecutorBankAccount is not null")
    java.util.List<Object[]> findLinkedAccountsByExecutor(
            @org.springframework.data.repository.query.Param("executorId") Long executorId);

    /** FOR-07-04 (Requirement 15.2) — projects in the given statuses (AI classifier project list), by id. */
    List<ProjectEntity> findByStatusInOrderByIdAsc(Collection<ProjectStatus> statuses);

    /** FOR-11-00 — every project id (BUYER company-wide procurement access). */
    @org.springframework.data.jpa.repository.Query("SELECT p.id FROM ProjectEntity p")
    List<Long> findAllIds();

    /** FOR-05-04c (R11.1) — records the Drive file a project was imported from; returns rows updated. */
    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.data.jpa.repository.Query(
            "UPDATE ProjectEntity p SET p.sourceFileId = :fileId, p.sourceFileName = :fileName "
                    + "WHERE p.id = :projectId")
    int updateSourceFile(
            @org.springframework.data.repository.query.Param("projectId") Long projectId,
            @org.springframework.data.repository.query.Param("fileId") String fileId,
            @org.springframework.data.repository.query.Param("fileName") String fileName);

    /** FOR-05-04c (R11.1) — {@code [sourceFileId, sourceFileName]} of a project, or empty. */
    @org.springframework.data.jpa.repository.Query(
            "SELECT p.sourceFileId, p.sourceFileName FROM ProjectEntity p WHERE p.id = :projectId")
    List<Object[]> findSourceFile(@org.springframework.data.repository.query.Param("projectId") Long projectId);

    /** VAT rates with the given rate value (percent), lowest id first; used to resolve the default project rate. */
    @org.springframework.data.jpa.repository.Query(
            "SELECT v FROM VatRateEntity v WHERE v.rate = :rate ORDER BY v.id")
    List<com.foremen.dao.model.VatRateEntity> findVatRatesByRate(
            @org.springframework.data.repository.query.Param("rate") java.math.BigDecimal rate);
}
