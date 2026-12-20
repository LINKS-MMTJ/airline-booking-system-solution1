package com.airline.coordinator;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * Pricing rule from the specification:
 *  - fares of all legs are summed;
 *  - when every leg is operated by the same airline, that airline's OwnDiscount (%) is applied;
 *  - otherwise no discount is given.
 * All calculations are performed on the coordinator, never in the browser.
 */
public final class PriceCalculator {
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final BigDecimal ZERO = new BigDecimal("0.00");

    private PriceCalculator() {
    }

    public static PricingBreakdown calculate(List<PriceLine> lines, int passengerCount) {
        if (lines == null || lines.isEmpty()) {
            throw new IllegalArgumentException("At least one price line is required");
        }
        if (passengerCount < 1) {
            throw new IllegalArgumentException("passengerCount must be positive");
        }
        BigDecimal basePerPerson = ZERO;
        for (PriceLine line : lines) {
            basePerPerson = basePerPerson.add(line.fare());
        }
        basePerPerson = basePerPerson.setScale(2, RoundingMode.HALF_UP);

        boolean sameAirline = lines.stream()
                .map(PriceLine::airlineCode)
                .distinct()
                .count() == 1;

        PriceLine first = lines.get(0);
        BigDecimal percent = ZERO;
        String discountCode = null;
        String discountName = null;
        if (sameAirline) {
            discountCode = first.airlineCode();
            discountName = first.airlineName();
            if (first.ownDiscount() != null) {
                percent = first.ownDiscount().max(BigDecimal.ZERO).min(HUNDRED).setScale(2, RoundingMode.HALF_UP);
            }
        }

        BigDecimal discountPerPerson = basePerPerson.multiply(percent)
                .divide(HUNDRED, 2, RoundingMode.HALF_UP);
        BigDecimal pricePerPerson = basePerPerson.subtract(discountPerPerson).setScale(2, RoundingMode.HALF_UP);

        BigDecimal count = BigDecimal.valueOf(passengerCount);
        BigDecimal baseTotal = basePerPerson.multiply(count).setScale(2, RoundingMode.HALF_UP);
        BigDecimal discountTotal = discountPerPerson.multiply(count).setScale(2, RoundingMode.HALF_UP);
        BigDecimal totalPrice = pricePerPerson.multiply(count).setScale(2, RoundingMode.HALF_UP);

        return new PricingBreakdown(
                sameAirline,
                discountCode,
                discountName,
                percent,
                basePerPerson,
                discountPerPerson,
                pricePerPerson,
                passengerCount,
                baseTotal,
                discountTotal,
                totalPrice);
    }
}
