package com.foremen.service.clientpayment;

import java.math.BigDecimal;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.foremen.dao.ProjectDao;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.VatRateEntity;

/**
 * FOR-06-14 (Requirement 2.4): default VAT rate of a Materials_Draft. The project VAT rate when the
 * project has one, otherwise the 8% rate from {@code vat_rates} (lowest id, like new projects).
 */
@Service
public class ProjectVatDefaultResolver {

    /** Percent value of the fallback rate. */
    static final BigDecimal FALLBACK_RATE = new BigDecimal("8.00");

    private final ProjectDao projectDao;

    public ProjectVatDefaultResolver(ProjectDao projectDao) {
        this.projectDao = projectDao;
    }

    /**
     * @return the project VAT rate, else the 8% rate; {@code null} only when the project has no VAT
     *         and the 8% rate is not seeded
     */
    @Transactional(readOnly = true)
    public VatRateEntity resolve(ProjectEntity project) {
        VatRateEntity projectVat = project == null ? null : project.getVatRate();
        if (projectVat != null) {
            return projectVat;
        }
        return firstOrNull(projectDao.findVatRatesByRate(FALLBACK_RATE));
    }

    /** Pure selection: the project rate wins, else the first fallback candidate. */
    static VatRateEntity choose(VatRateEntity projectVat, List<VatRateEntity> fallbackCandidates) {
        return projectVat != null ? projectVat : firstOrNull(fallbackCandidates);
    }

    private static VatRateEntity firstOrNull(List<VatRateEntity> rates) {
        return rates == null || rates.isEmpty() ? null : rates.get(0);
    }
}
