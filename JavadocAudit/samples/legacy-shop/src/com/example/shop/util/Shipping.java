package com.example.shop.util;

/** How an order is shipped. */
public enum Shipping {
    /** Picked up in the shop. */
    PICKUP,
    /** Sent by post, two to three days. */
    POST,
    /** Sent the same day, for a fee. */
    EXPRESS;

    /**
     * Tells whether the customer pays for shipping.
     *
     * @return true for {@link #EXPRESS}
     */
    public boolean isPaid() {
        return this == EXPRESS;
    }
}
