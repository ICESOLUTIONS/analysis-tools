package dk.ice.glacier.service;

import static dk.ice.glacier.util.Numbers.round2;

public final class PriceCalculator {
    private PriceCalculator() { }

    public static double withVat(double amount) {
        return round2(amount * 1.25);
    }
}
