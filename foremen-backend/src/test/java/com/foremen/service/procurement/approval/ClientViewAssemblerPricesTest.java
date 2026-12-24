package com.foremen.service.procurement.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.foremen.controller.model.client.ClientApprovalPositionDto;
import com.foremen.dao.model.PositionStatus;
import com.foremen.dao.model.SourcingPath;
import com.foremen.service.image.ImageStorage;

/** FOR-11-02 Round 8 #1: the client price is the stored net plus the sale VAT of the position, never a literal 8 %. */
class ClientViewAssemblerPricesTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 24);

    private final ImageStorage storage = mock(ImageStorage.class);
    private final ClientViewAssembler assembler = new ClientViewAssembler(storage);

    ClientViewAssemblerPricesTest() {
        when(storage.readableUrl(any())).thenAnswer(i -> i.getArgument(0));
    }

    private static ClientPositionSource position(String vatPercent) {
        return new ClientPositionSource(1L, 1, PositionStatus.PROPOSED, SourcingPath.AGREED, BigDecimal.ONE, "шт",
                "szt", new BigDecimal("406.46"), new BigDecimal(vatPercent), null, 5L, "M1", null, null, null, null,
                null);
    }

    @Test
    @DisplayName("499,95 gross is stored as 406,46 net and the client sees 438,98 at the project VAT of 8 %")
    void positionAtEightPercent() {
        ClientApprovalPositionDto dto = assembler.assemble(position("8"), List.of(), Map.of(), Locale.ENGLISH, TODAY);
        assertThat(dto.money().unitNet()).isEqualByComparingTo("406.46");
        assertThat(dto.money().unitGross()).isEqualByComparingTo("438.98");
    }

    @Test
    @DisplayName("a position with its own sale VAT keeps it: 5 % gives 426,78")
    void positionWithItsOwnVat() {
        ClientApprovalPositionDto dto = assembler.assemble(position("5"), List.of(), Map.of(), Locale.ENGLISH, TODAY);
        assertThat(dto.money().vatRatePercent()).isEqualByComparingTo("5");
        assertThat(dto.money().unitGross()).isEqualByComparingTo("426.78");
    }

    @Test
    @DisplayName("an analog option is priced with the position's VAT, not with a forced 8 %")
    void analogOptionUsesThePositionVat() {
        ClientRoundSource open = new ClientRoundSource(10L, 1L, 1, ApprovalRoundKind.ANALOG, ApprovalRoundStatus.OPEN,
                null, null, null, null, null, null, false, null);
        ClientOptionSource option = new ClientOptionSource(100L, 10L, 0, new BigDecimal("406.46"), 6L, "M2", null,
                null, null, null, null);
        ClientApprovalPositionDto dto = assembler.assemble(position("5"), List.of(open),
                Map.of(10L, List.of(option)), Locale.ENGLISH, TODAY);
        assertThat(dto.openRound().options().get(0).money().vatRatePercent()).isEqualByComparingTo("5");
        assertThat(dto.openRound().options().get(0).money().unitGross()).isEqualByComparingTo("426.78");
    }
}
