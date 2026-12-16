package com.foremen.service.procurement.externalorder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import com.foremen.dao.ExternalOrderLineDao;
import com.foremen.dao.PurchasePositionDao;
import com.foremen.dao.model.FinishingMaterialEntity;
import com.foremen.dao.model.MaterialSellerEntity;
import com.foremen.dao.model.PositionStatus;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.PurchasePositionEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.model.ExternalOrderServiceExtendedModel;
import com.foremen.service.procurement.access.ProcurementProjectAccess;

import jakarta.persistence.EntityManager;

/** FOR-11-06 task 7.5 (R11.2 - R11.4): grouping, one-project rule, ceiling acknowledgement, refusals. */
class QuickPurchaseServiceTest {

    private PurchasePositionDao positionDao;
    private ExternalOrderLineDao lineDao;
    private ExternalOrderService orderService;
    private QuickPurchaseService service;
    private final List<PurchasePositionEntity> store = new ArrayList<>();
    private long nextOrderId = 100;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "1", "n/a", List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        positionDao = mock(PurchasePositionDao.class);
        lineDao = mock(ExternalOrderLineDao.class);
        orderService = mock(ExternalOrderService.class);
        service = new QuickPurchaseService(positionDao, lineDao, orderService,
                mock(ProcurementProjectAccess.class), mock(EntityManager.class));
        when(positionDao.findAllByIdIn(anyCollection())).thenAnswer(i -> {
            java.util.Collection<Long> ids = i.getArgument(0);
            return store.stream().filter(p -> ids.contains(p.getId())).toList();
        });
        when(orderService.create(any(ExternalOrderServiceExtendedModel.class))).thenAnswer(i -> {
            ExternalOrderServiceExtendedModel m = i.getArgument(0);
            m.setId(nextOrderId++);
            return m;
        });
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    private PurchasePositionEntity position(long id, long projectId, Long sellerId, String purchase, String sale) {
        ProjectEntity project = new ProjectEntity();
        project.setId(projectId);
        FinishingMaterialEntity material = new FinishingMaterialEntity();
        if (sellerId != null) {
            MaterialSellerEntity seller = new MaterialSellerEntity();
            seller.setId(sellerId);
            material.setSeller(seller);
        }
        PurchasePositionEntity p = new PurchasePositionEntity();
        p.setId(id);
        p.setProject(project);
        p.setStatus(PositionStatus.WITH_BUYER);
        // FOR-11-07b bug-report R8 #30: a position is bought on a request.
        com.foremen.dao.model.PurchaseRequestEntity request = new com.foremen.dao.model.PurchaseRequestEntity();
        request.setId(900L + projectId);
        p.setPurchaseRequest(request);
        p.setQuantity(new BigDecimal("4"));
        p.setPlannedMaterial(material);
        p.setPlannedPurchasePrice(new BigDecimal(purchase));
        p.setSalePrice(new BigDecimal(sale));
        store.add(p);
        return p;
    }

    private static QuickPurchaseService.Request req(List<Long> ids, Map<Long, Long> sellers, Long dflt,
                                                    Set<Long> ack) {
        return new QuickPurchaseService.Request(ids, sellers, dflt, ack, null);
    }

    private static void assertError(Runnable call, HttpStatus status, String key) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(ForemenApiException.class, e -> {
            assertThat(e.getStatus()).isEqualTo(status);
            assertThat(e.getMessageCode()).isEqualTo(key);
        });
    }

    @Test
    void groupsPositionsBySellerIntoOneDraftOrderEach() {
        position(1, 3, 10L, "50.00", "80.00");
        position(2, 3, 20L, "50.00", "80.00");
        position(3, 3, 10L, "50.00", "80.00");

        QuickPurchaseService.Result result = service.createOrders(req(List.of(1L, 2L, 3L), null, null, null));

        assertThat(result.orders()).extracting(QuickPurchaseService.OrderRef::sellerId)
                .containsExactly(10L, 20L);
        assertThat(result.orders()).extracting(QuickPurchaseService.OrderRef::lineCount).containsExactly(2, 1);
        ArgumentCaptor<ExternalOrderServiceExtendedModel> cap =
                ArgumentCaptor.forClass(ExternalOrderServiceExtendedModel.class);
        verify(orderService, org.mockito.Mockito.times(2)).create(cap.capture());
        assertThat(cap.getAllValues().get(0).getLines()).hasSize(2);
        assertThat(cap.getAllValues().get(0).getLines().get(0).getUnitPurchaseNet())
                .isEqualByComparingTo("50.00");
        assertThat(cap.getAllValues().get(0).getProjectId()).isEqualTo(3L);
    }

    @Test
    void suppliedSellerOverridesTheMaterialSeller() {
        position(1, 3, 10L, "50.00", "80.00");
        position(2, 3, null, "50.00", "80.00");

        QuickPurchaseService.Result result =
                service.createOrders(req(List.of(1L, 2L), Map.of(1L, 30L), 40L, null));

        assertThat(result.orders()).extracting(QuickPurchaseService.OrderRef::sellerId)
                .containsExactly(30L, 40L);
    }

    @Test
    void refusesMixedProjectsBeforeCreatingAnything() {
        position(1, 3, 10L, "50.00", "80.00");
        position(2, 4, 10L, "50.00", "80.00");

        assertError(() -> service.createOrders(req(List.of(1L, 2L), null, null, null)),
                HttpStatus.CONFLICT, QuickPurchaseService.MIXED_PROJECTS);
        verify(orderService, never()).create(any(ExternalOrderServiceExtendedModel.class));
    }

    @Test
    void refusesPositionWithoutAnySeller() {
        position(1, 3, null, "50.00", "80.00");

        assertError(() -> service.createOrders(req(List.of(1L), null, null, null)),
                HttpStatus.CONFLICT, QuickPurchaseService.SELLER_REQUIRED);
    }

    @Test
    void refusesPositionNotWithBuyerOrAlreadyOnLiveOrder() {
        PurchasePositionEntity planned = position(1, 3, 10L, "50.00", "80.00");
        planned.setStatus(PositionStatus.PLANNED);
        assertError(() -> service.createOrders(req(List.of(1L), null, null, null)),
                HttpStatus.CONFLICT, ExternalOrderService.POSITION_NOT_PURCHASABLE);

        planned.setStatus(PositionStatus.WITH_BUYER);
        when(lineDao.existsLiveByPositionId(1L)).thenReturn(true);
        assertError(() -> service.createOrders(req(List.of(1L), null, null, null)),
                HttpStatus.CONFLICT, ExternalOrderService.POSITION_NOT_PURCHASABLE);
    }

    @Test
    void aboveCeilingNeedsAcknowledgementAndListsAllOffendingIds() {
        position(1, 3, 10L, "90.00", "80.00");
        position(2, 3, 10L, "95.00", "80.00");
        position(3, 3, 10L, "50.00", "80.00");

        assertThatThrownBy(() -> service.createOrders(req(List.of(1L, 2L, 3L), null, null, Set.of(1L))))
                .isInstanceOfSatisfying(ForemenApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getMessageCode()).isEqualTo(ExternalOrderService.ABOVE_CEILING);
                    assertThat(e.getParams()).containsEntry("ids", List.of(2L));
                });
        verify(orderService, never()).create(any(ExternalOrderServiceExtendedModel.class));

        QuickPurchaseService.Result ok =
                service.createOrders(req(List.of(1L, 2L, 3L), null, null, Set.of(1L, 2L)));
        assertThat(ok.orders()).hasSize(1);
    }

    @Test
    void refusesEmptyDuplicateAndMissingPositions() {
        position(1, 3, 10L, "50.00", "80.00");

        assertError(() -> service.createOrders(req(List.of(), null, null, null)),
                HttpStatus.BAD_REQUEST, QuickPurchaseService.POSITIONS_INVALID);
        assertError(() -> service.createOrders(req(List.of(1L, 1L), null, null, null)),
                HttpStatus.BAD_REQUEST, QuickPurchaseService.POSITIONS_INVALID);
        assertError(() -> service.createOrders(req(List.of(1L, 9L), null, null, null)),
                HttpStatus.NOT_FOUND, ExternalOrderService.POSITION_NOT_FOUND);
    }

    // --- FOR-11-07 task 2.6 (R13.3, R15.3): quantityByPosition / purchaseNetByPosition ---

    private static QuickPurchaseService.Request reqMaps(List<Long> ids, Set<Long> ack,
                                                        Map<Long, BigDecimal> qty, Map<Long, BigDecimal> net) {
        return new QuickPurchaseService.Request(ids, null, null, ack, null, qty, net);
    }

    private List<ExternalOrderServiceExtendedModel> createdModels(int expected) {
        ArgumentCaptor<ExternalOrderServiceExtendedModel> cap =
                ArgumentCaptor.forClass(ExternalOrderServiceExtendedModel.class);
        verify(orderService, org.mockito.Mockito.times(expected)).create(cap.capture());
        return cap.getAllValues();
    }

    @Test
    void quantityAndPriceOverridesAreAppliedToTheLine() {
        position(1, 3, 10L, "50.00", "80.00");
        position(2, 3, 10L, "50.00", "80.00");

        service.createOrders(reqMaps(List.of(1L, 2L), null,
                Map.of(1L, new BigDecimal("1.5")), Map.of(1L, new BigDecimal("42.505"))));

        var lines = createdModels(1).get(0).getLines();
        assertThat(lines.get(0).getQuantity()).isEqualByComparingTo("1.500");
        // FOR-11-03 bug-report R5 #17: the unit price keeps 6 decimals.
        assertThat(lines.get(0).getUnitPurchaseNet()).isEqualByComparingTo("42.505");
        // the position without an override keeps the whole quantity and the planned price
        assertThat(lines.get(1).getQuantity()).isEqualByComparingTo("4");
        assertThat(lines.get(1).getUnitPurchaseNet()).isEqualByComparingTo("50.00");
    }

    @Test
    void quantityAboveRemainingIsRefusedAndNothingIsCreated() {
        position(1, 3, 10L, "50.00", "80.00");

        assertError(() -> service.createOrders(
                        reqMaps(List.of(1L), null, Map.of(1L, new BigDecimal("4.001")), null)),
                HttpStatus.CONFLICT, QuickPurchaseService.QUANTITY_EXCEEDS);
        verify(orderService, never()).create(any(ExternalOrderServiceExtendedModel.class));
    }

    @Test
    void quantityIsCheckedAgainstWhatLiveOrdersAlreadyCover() {
        position(1, 3, 10L, "50.00", "80.00");
        when(lineDao.existsLiveByPositionId(1L)).thenReturn(true);
        List<Object[]> covered = new ArrayList<>();
        covered.add(new Object[] {1L, new BigDecimal("3.000")});
        when(lineDao.sumQuantityByPositionExcluding(anyCollection(), org.mockito.ArgumentMatchers.eq(-1L)))
                .thenReturn(covered);

        assertError(() -> service.createOrders(
                        reqMaps(List.of(1L), null, Map.of(1L, new BigDecimal("1.5")), null)),
                HttpStatus.CONFLICT, QuickPurchaseService.QUANTITY_EXCEEDS);

        // within the remaining 1.000 a partial line on an already covered position is allowed
        service.createOrders(reqMaps(List.of(1L), null, Map.of(1L, new BigDecimal("1")), null));
        assertThat(createdModels(1).get(0).getLines().get(0).getQuantity()).isEqualByComparingTo("1");
    }

    @Test
    void nonPositiveQuantityAndNegativePriceAreRefused() {
        position(1, 3, 10L, "50.00", "80.00");

        assertError(() -> service.createOrders(reqMaps(List.of(1L), null, Map.of(1L, BigDecimal.ZERO), null)),
                HttpStatus.BAD_REQUEST, QuickPurchaseService.POSITIONS_INVALID);
        assertError(() -> service.createOrders(
                        reqMaps(List.of(1L), null, null, Map.of(1L, new BigDecimal("-1")))),
                HttpStatus.CONFLICT, QuickPurchaseService.PRICE_REQUIRED);
        verify(orderService, never()).create(any(ExternalOrderServiceExtendedModel.class));
    }

    @Test
    void ceilingIsCheckedAgainstTheOverriddenPrice() {
        position(1, 3, 10L, "50.00", "80.00");

        assertThatThrownBy(() -> service.createOrders(
                reqMaps(List.of(1L), null, null, Map.of(1L, new BigDecimal("95.00")))))
                .isInstanceOfSatisfying(ForemenApiException.class,
                        e -> assertThat(e.getMessageCode()).isEqualTo(ExternalOrderService.ABOVE_CEILING));

        service.createOrders(reqMaps(List.of(1L), Set.of(1L), null, Map.of(1L, new BigDecimal("95.00"))));
        assertThat(createdModels(1).get(0).getLines().get(0).isAboveCeilingAcknowledged()).isTrue();
    }

    /** R15.3 pin: omitting the maps (absent, null or empty) yields exactly the orders of the pre-07 shape. */
    @Test
    void omittingTheMapsYieldsTheSameOrdersAsBefore() {
        position(1, 3, 10L, "50.00", "80.00");
        position(2, 3, 20L, "60.00", "80.00");
        position(3, 3, 10L, "70.00", "80.00");
        List<Long> ids = List.of(1L, 2L, 3L);

        QuickPurchaseService.Result legacy = service.createOrders(req(ids, null, null, null));
        QuickPurchaseService.Result nullMaps = service.createOrders(reqMaps(ids, null, null, null));
        QuickPurchaseService.Result emptyMaps = service.createOrders(reqMaps(ids, null, Map.of(), Map.of()));

        assertThat(nullMaps.orders()).extracting(QuickPurchaseService.OrderRef::sellerId, QuickPurchaseService.OrderRef::lineCount)
                .isEqualTo(legacy.orders().stream().map(o -> new org.assertj.core.groups.Tuple(o.sellerId(), o.lineCount())).toList());
        assertThat(emptyMaps.orders()).extracting(QuickPurchaseService.OrderRef::sellerId, QuickPurchaseService.OrderRef::lineCount)
                .isEqualTo(legacy.orders().stream().map(o -> new org.assertj.core.groups.Tuple(o.sellerId(), o.lineCount())).toList());

        List<ExternalOrderServiceExtendedModel> models = createdModels(6);
        for (int i = 0; i < 2; i++) {
            ExternalOrderServiceExtendedModel base = models.get(i);
            for (int run = 1; run <= 2; run++) {
                ExternalOrderServiceExtendedModel other = models.get(run * 2 + i);
                assertThat(other.getSellerId()).isEqualTo(base.getSellerId());
                assertThat(other.getProjectId()).isEqualTo(base.getProjectId());
                assertThat(other.getLines()).hasSameSizeAs(base.getLines());
                for (int l = 0; l < base.getLines().size(); l++) {
                    var a = base.getLines().get(l);
                    var b = other.getLines().get(l);
                    assertThat(b.getPositionId()).isEqualTo(a.getPositionId());
                    assertThat(b.getQuantity()).isEqualByComparingTo(a.getQuantity());
                    assertThat(b.getUnitPurchaseNet()).isEqualByComparingTo(a.getUnitPurchaseNet());
                    assertThat(b.isAboveCeilingAcknowledged()).isEqualTo(a.isAboveCeilingAcknowledged());
                }
            }
            // and the legacy lines carry the whole position quantity at the planned price
            base.getLines().forEach(line -> assertThat(line.getQuantity()).isEqualByComparingTo("4"));
        }
        // an already-covered position stays refused without a quantity override (default unchanged)
        when(lineDao.existsLiveByPositionId(1L)).thenReturn(true);
        assertError(() -> service.createOrders(reqMaps(ids, null, null, null)),
                HttpStatus.CONFLICT, ExternalOrderService.POSITION_NOT_PURCHASABLE);
    }

    // --- FOR-11-07b task 2.5 (R11.5, R21.5): delivery distribution mode and per-position exclusion ---
    @Test
    void passesEqualModeAndExcludedFlagToTheOrder() {
        position(1, 3, 10L, "50.00", "80.00");
        position(2, 3, 10L, "10.00", "80.00");
        position(3, 3, 10L, "30.00", "80.00");
        QuickPurchaseService.Header header = new QuickPurchaseService.Header(null, null, null,
                new BigDecimal("10.00"), null, null, DeliveryAllocation.EQUAL);
        service.createOrders(new QuickPurchaseService.Request(List.of(1L, 2L, 3L), null, null, null, header,
                null, null, Map.of(2L, true)));
        ExternalOrderServiceExtendedModel model = createdModels(1).get(0);
        assertThat(model.getDeliveryAllocation()).isEqualTo(DeliveryAllocation.EQUAL);
        assertThat(model.getLines()).extracting(l -> l.getPositionId() + ":" + l.isDeliveryShareExcluded())
                .containsExactly("1:false", "2:true", "3:false");
        List<BigDecimal> weights = model.getLines().stream()
                .map(l -> l.getUnitPurchaseNet().multiply(l.getQuantity())).toList();
        List<Boolean> excluded = model.getLines().stream().map(l -> l.isDeliveryShareExcluded()).toList();
        assertThat(com.foremen.service.procurement.planner.DeliveryCostAllocator.allocate(
                model.getDeliveryCostNet(), weights, model.getDeliveryAllocation(), excluded))
                .containsExactly(new BigDecimal("5.00"), new BigDecimal("0.00"), new BigDecimal("5.00"));
    }

    @Test
    void omittedModeAndExclusionKeepTodaysBehaviour() {
        position(1, 3, 10L, "50.00", "80.00");
        QuickPurchaseService.Header header = new QuickPurchaseService.Header(null, null, null,
                new BigDecimal("10.00"), null, null);
        service.createOrders(new QuickPurchaseService.Request(List.of(1L), null, null, null, header));
        ExternalOrderServiceExtendedModel model = createdModels(1).get(0);
        assertThat(model.getDeliveryAllocation()).isNull();
        assertThat(model.getLines()).allMatch(l -> !l.isDeliveryShareExcluded());
    }

    @Test
    void refusesPendingPositionWithoutMaterial() {
        position(1, 3, 10L, "50.00", "80.00").setPlannedMaterial(null);

        assertError(() -> service.createOrders(req(List.of(1L), null, null, null)),
                HttpStatus.CONFLICT, com.foremen.service.procurement.PositionLabel.MATERIAL_REQUIRED);
    }
}
