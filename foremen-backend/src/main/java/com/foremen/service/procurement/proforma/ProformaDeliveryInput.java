package com.foremen.service.procurement.proforma;

import java.math.BigDecimal;

/**
 * FOR-11-07 (R13.1): the optional delivery charge of a materials proforma, as accepted on create and on
 * the draft update. Request records of the controller embed or mirror these two fields; the service reads
 * them from the service model.
 *
 * @param deliveryNet       net amount, {@code >= 0} (validated by the service, {@code error.proforma.deliveryNegative});
 *                          {@code null} or zero means no charge
 * @param deliveryVatRateId VAT dictionary id; required when the net amount is positive
 */
public record ProformaDeliveryInput(BigDecimal deliveryNet, Long deliveryVatRateId) {
}
