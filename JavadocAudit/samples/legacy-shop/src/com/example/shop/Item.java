package com.example.shop;

import java.math.BigDecimal;

/** */
public class Item {
    /** The price of the item. */
    private BigDecimal price;

    /** The name of the item. */
    private String name;

    /**
     * {@inheritDoc}
     */
    public Item(String name) {
        this.name = name;
    }

    /**
     * Returns the price of the item in the shop currency.
     *
     * @return the price
     */
    public BigDecimal getPrice() {
        return price;
    }

    /**
     * Returns the price of the item in the shop currency.
     *
     * @return the price
     */
    public String getName() {
        return name;
    }

    /**
     * Sets the name.
     *
     * @param name the name
     * @return nothing
     */
    public void setName(String name) {
        this.name = name;
    }

    /**
     * Returns the discounted price.
     */
    public void applyDiscount(int percent) {
        price = price.multiply(BigDecimal.valueOf(100 - percent)).divide(BigDecimal.valueOf(100));
    }

    /**
     * Ændrer prisen. Prisen mÃ¥ ikke vÃ¦re negativ.
     *
     * @param price den nye pris
     */
    public void setPrice(BigDecimal price) {
        this.price = price;
    }

    /**
     * @param price the price
     * @return the price with VAT
     */
    public static BigDecimal priceWithVat(BigDecimal price) {
        return price;
    }

    /**
     * Finds an item by name.
     * TODO: make this case-insensitive
     *
     * @param name the name
     * @return the item or null
     */
    public static Item find(String name) {
        return null;
    }
}
