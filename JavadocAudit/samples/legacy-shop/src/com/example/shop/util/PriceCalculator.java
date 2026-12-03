package com.example.shop.util;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Calculates prices with VAT and discounts.
 *
 * <p>All amounts are rounded to two decimals, half up.
 */
public final class PriceCalculator {
    /** The Danish VAT rate, 25 %. */
    public static final BigDecimal VAT = new BigDecimal("0.25");

    private PriceCalculator() {
    }

    /**
     * Adds VAT to a net price.
     *
     * @param net the price without VAT, not negative
     * @return the price with VAT, rounded to two decimals
     * @throws IllegalArgumentException if {@code net} is negative
     */
    public static BigDecimal withVat(BigDecimal net) {
        if (net.signum() < 0) {
            throw new IllegalArgumentException("negative price: " + net);
        }
        return net.add(net.multiply(VAT)).setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * Takes a discount off a price.
     *
     * @param price the price to reduce
     * @param percent the discount in percent, 0 to 100
     * @return the reduced price, rounded to two decimals
     * @see #withVat(BigDecimal)
     */
    public static BigDecimal discount(BigDecimal price, int percent) {
        return price.multiply(BigDecimal.valueOf(100 - percent)).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
    }
}
