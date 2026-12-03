package dk.ice.glacier.domain;

import dk.ice.glacier.service.PriceCalculator;

public class Order {
    private final long id;
    private final double amount;

    public Order(long id, double amount) {
        this.id = id;
        this.amount = amount;
    }

    public double total() {
        return PriceCalculator.withVat(amount);   // domain -> service: creates a cycle
    }

    public long id() {
        return id;
    }
}
