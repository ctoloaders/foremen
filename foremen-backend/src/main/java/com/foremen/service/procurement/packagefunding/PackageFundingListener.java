package com.foremen.service.procurement.packagefunding;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import com.foremen.dao.model.PositionStatus;
import com.foremen.service.procurement.position.PositionStatusChangedEvent;

/**
 * FOR-11-08 (R3.6, R3.7): keeps the funding of a package position in step with its stage. Runs synchronously
 * in the transaction of the status change, so the funding never disagrees with the position.
 * <ul>
 *   <li>{@code ORDERED} / {@code SUPPLIER_PAID}: the funding amount becomes the actual purchase total.</li>
 *   <li>{@code CANCELLED} from a stage before {@code ORDERED}: the funding is reversed.</li>
 * </ul>
 */
@Component
public class PackageFundingListener {

    private final PackageFundingService fundingService;

    public PackageFundingListener(PackageFundingService fundingService) {
        this.fundingService = fundingService;
    }

    @EventListener
    public void onStatusChanged(PositionStatusChangedEvent event) {
        if (event == null || event.positionId() == null || event.to() == null) {
            return;
        }
        if (event.to() == PositionStatus.ORDERED || event.to() == PositionStatus.SUPPLIER_PAID) {
            fundingService.onOrdered(event.positionId());
        } else if (event.to() == PositionStatus.CANCELLED && event.from() != null
                && event.from().ordinal() < PositionStatus.ORDERED.ordinal()) {
            fundingService.onCancelled(event.positionId());
        }
    }
}
