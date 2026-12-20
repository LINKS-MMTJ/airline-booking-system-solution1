package com.airline.coordinator;

import java.math.BigDecimal;

/** One flight's contribution to a trip price calculation. */
public record PriceLine(String airlineCode, String airlineName, BigDecimal fare, BigDecimal ownDiscount) {
}
