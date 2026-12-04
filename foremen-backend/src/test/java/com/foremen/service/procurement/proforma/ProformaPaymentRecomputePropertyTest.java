package com.foremen.service.procurement.proforma;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import com.foremen.dao.BankTransactionLinkDao;
import com.foremen.dao.ClientProformaCashPaymentDao;
import com.foremen.dao.ClientProformaDao;
import com.foremen.dao.ClientProformaLineDao;
import com.foremen.dao.PurchasePositionDao;
import com.foremen.dao.model.ClientProformaEntity;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.service.procurement.position.PositionLifecycleService;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * FOR-11-07 task 2.4: {@link ProformaPaymentRecompute} over random sequences of bank-link and cash changes.
 * Invariants: while open, {@code paid = Σ links + Σ non-void cash} and the status is the derived one; the
 * release (and {@link ProformaPaidEvent}) happens at most once and exactly when the proforma first reaches
 * {@code PAID}; after the release nothing changes (no un-release), whatever is added or voided.
 *
 * <p>**Validates: Requirements 4.3, 4.4, 13.2, 15.1**
 */
class ProformaPaymentRecomputePropertyTest {

    private static final BigDecimal TOTAL = new BigDecimal("60.00");

    /** kind: 0 add bank, 1 remove bank, 2 add cash, 3 void cash. */
    record Op(int kind, int cents) {
    }

    @Provide
    Arbitrary<List<Op>> ops() {
        return Arbitraries.integers().between(0, 3).flatMap(k ->
                Arbitraries.integers().between(1, 3000).map(c -> new Op(k, c))).list().ofMaxSize(25);
    }

    @Property
    void paidIsLinksPlusActiveCashStatusFollowsAndReleaseHappensOnceNeverUndone(@ForAll("ops") List<Op> ops) {
        ClientProformaDao dao = mock(ClientProformaDao.class);
        BankTransactionLinkDao linkDao = mock(BankTransactionLinkDao.class);
        ClientProformaCashPaymentDao cashDao = mock(ClientProformaCashPaymentDao.class);
        ClientProformaLineDao lineDao = mock(ClientProformaLineDao.class);
        EntityManager em = mock(EntityManager.class);
        List<Object> events = new ArrayList<>();
        ProformaPaymentRecompute recompute = new ProformaPaymentRecompute(dao, linkDao, cashDao,
                new ProformaReleaseService(lineDao, mock(PositionLifecycleService.class), events::add,
                        new ClientUnpaidClearer(mock(PurchasePositionDao.class))),
                mock(ClientProformaService.class), em);

        ProjectEntity project = new ProjectEntity();
        project.setId(9L);
        ClientProformaEntity proforma = new ClientProformaEntity();
        proforma.setId(5L);
        proforma.setProject(project);
        proforma.setStatus(ProformaStatus.ISSUED);
        proforma.setTotalGross(TOTAL);
        proforma.setPaidGross(BigDecimal.ZERO);
        when(em.find(ClientProformaEntity.class, 5L, LockModeType.PESSIMISTIC_WRITE)).thenReturn(proforma);
        when(lineDao.findByProformaIdOrderByLineNo(5L)).thenReturn(List.of());

        BigDecimal[] bank = {BigDecimal.ZERO};
        List<BigDecimal> cash = new ArrayList<>();
        List<Boolean> voided = new ArrayList<>();
        when(linkDao.sumAmountByClientProformaId(5L)).thenAnswer(i -> bank[0]);
        when(cashDao.sumActiveByProformaId(5L)).thenAnswer(i -> {
            BigDecimal s = BigDecimal.ZERO;
            for (int k = 0; k < cash.size(); k++) {
                if (!voided.get(k)) {
                    s = s.add(cash.get(k));
                }
            }
            return s;
        });

        BigDecimal frozenPaid = null;
        for (Op op : ops) {
            BigDecimal amount = BigDecimal.valueOf(op.cents(), 2);
            boolean wasReleased = proforma.getReleasedAt() != null;
            ProformaStatus statusBefore = proforma.getStatus();
            BigDecimal active = recompute.paidOf(5L);
            switch (op.kind()) {
                case 0 -> {
                    if (active.add(amount).compareTo(TOTAL) <= 0) {
                        bank[0] = bank[0].add(amount);
                    }
                }
                case 1 -> bank[0] = bank[0].subtract(amount.min(bank[0]));
                case 2 -> {
                    if (active.add(amount).compareTo(TOTAL) <= 0) {
                        cash.add(amount);
                        voided.add(false);
                    }
                }
                default -> {
                    if (!cash.isEmpty()) {
                        voided.set(op.cents() % cash.size(), true);
                    }
                }
            }
            recompute.recompute(5L);

            if (wasReleased) {
                assertThat(proforma.getStatus()).isEqualTo(statusBefore);
                assertThat(proforma.getPaidGross()).isEqualByComparingTo(frozenPaid);
                assertThat(proforma.getReleasedAt()).isNotNull();
            } else {
                BigDecimal expectedPaid = recompute.paidOf(5L);
                assertThat(proforma.getPaidGross()).isEqualByComparingTo(expectedPaid);
                assertThat(proforma.getStatus()).isEqualTo(expectedStatus(expectedPaid));
                assertThat(proforma.getReleasedAt() != null).isEqualTo(expectedPaid.compareTo(TOTAL) >= 0);
                if (proforma.getReleasedAt() != null) {
                    frozenPaid = proforma.getPaidGross();
                }
            }
            assertThat(events).hasSize(proforma.getReleasedAt() == null ? 0 : 1);
        }
    }

    private static ProformaStatus expectedStatus(BigDecimal paid) {
        if (paid.signum() <= 0) {
            return ProformaStatus.ISSUED;
        }
        return paid.compareTo(TOTAL) >= 0 ? ProformaStatus.PAID : ProformaStatus.PARTIALLY_PAID;
    }
}
