package com.airline.coordinator;

import com.airline.common.json.JsonObject;

import java.math.BigDecimal;

/** Result of applying the "same airline" discount rule to a trip. */
public record PricingBreakdown(
        boolean sameAirline,
        String discountAirlineCode,
        String discountAirlineName,
        BigDecimal discountPercent,
        BigDecimal basePricePerPerson,
        BigDecimal discountPerPerson,
        BigDecimal pricePerPerson,
        int passengerCount,
        BigDecimal baseTotal,
        BigDecimal discountTotal,
        BigDecimal totalPrice) {

    public JsonObject toJson() {
        return new JsonObject()
                .put("currency", "CNY")
                .put("sameAirline", sameAirline)
                .put("discountAirlineCode", discountAirlineCode)
                .put("discountAirlineName", discountAirlineName)
                .put("discountPercent", discountPercent)
                .put("basePricePerPerson", basePricePerPerson)
                .put("discountPerPerson", discountPerPerson)
                .put("pricePerPerson", pricePerPerson)
                .put("passengerCount", passengerCount)
                .put("baseTotal", baseTotal)
                .put("discountTotal", discountTotal)
                .put("totalPrice", totalPrice);
    }
}
