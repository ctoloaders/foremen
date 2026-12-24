package com.foremen.controller.model.client;

import com.foremen.dao.model.AwaitingParty;
import com.foremen.dao.model.SourcingPath;
import com.foremen.service.procurement.approval.ClientAction;
import com.foremen.service.procurement.approval.ClientStatus;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/** FOR-11-02: Client_View of a position. Built only by {@code ClientViewAssembler}. */
public record ClientApprovalPositionDto(Long positionId, Integer blockNo, ClientItemDto item, BigDecimal quantity,
                                        String unitName, ClientStatus clientStatus, SourcingPath sourcingPath,
                                        ClientMoneyDto money, LocalDate decisionDeadline, boolean overdue,
                                        ClientRoundDto openRound, List<ClientRoundDto> openSuggestions,
                                        List<ClientRoundDto> history, Set<ClientAction> allowedActions,
                                        AwaitingParty awaitingParty, String awaitingNote,
                                        Long parentPositionId, String parentPositionLabel) {
    /** Row without the main position of an additional purchase (FOR-11-07b Round 15 #4 added it). */
    public ClientApprovalPositionDto(Long positionId, Integer blockNo, ClientItemDto item, BigDecimal quantity,
                                     String unitName, ClientStatus clientStatus, SourcingPath sourcingPath,
                                     ClientMoneyDto money, LocalDate decisionDeadline, boolean overdue,
                                     ClientRoundDto openRound, List<ClientRoundDto> openSuggestions,
                                     List<ClientRoundDto> history, Set<ClientAction> allowedActions,
                                     AwaitingParty awaitingParty, String awaitingNote) {
        this(positionId, blockNo, item, quantity, unitName, clientStatus, sourcingPath, money, decisionDeadline,
                overdue, openRound, openSuggestions, history, allowedActions, awaitingParty, awaitingNote, null, null);
    }
    /** Row without the awaited party (FOR-11-02 Round 7 added it). */
    public ClientApprovalPositionDto(Long positionId, Integer blockNo, ClientItemDto item, BigDecimal quantity,
                                     String unitName, ClientStatus clientStatus, SourcingPath sourcingPath,
                                     ClientMoneyDto money, LocalDate decisionDeadline, boolean overdue,
                                     ClientRoundDto openRound, List<ClientRoundDto> openSuggestions,
                                     List<ClientRoundDto> history, Set<ClientAction> allowedActions) {
        this(positionId, blockNo, item, quantity, unitName, clientStatus, sourcingPath, money, decisionDeadline,
                overdue, openRound, openSuggestions, history, allowedActions, null, null);
    }
}
