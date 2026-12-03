package com.example.shop.util;

import java.math.BigDecimal;

/**
 * An amount in a currency.
 *
 * @param amount the amount, two decimals
 * @param currency the ISO 4217 code, e.g.&nbsp;DKK
 */
public record Money(BigDecimal amount, String currency) {

    /**
     * Adds two amounts in the same currency.
     *
     * @param other the amount to add
     * @return the sum
     * @throws IllegalArgumentException if the currencies differ
     */
    public Money plus(Money other) {
        if (!currency.equals(other.currency)) {
            throw new IllegalArgumentException(currency + " + " + other.currency);
        }
        return new Money(amount.add(other.amount), currency);
    }
}
