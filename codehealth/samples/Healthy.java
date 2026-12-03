package samples;

import java.util.List;
import java.util.Map;

/** A small, well-factored class. */
public class Healthy {

    private final Map<String, ? extends Number> prices;

    public Healthy(Map<String, ? extends Number> prices) {
        this.prices = prices;
    }

    public double total(List<String> items) {
        return items.stream().mapToDouble(this::price).sum();
    }

    private double price(String item) {
        Number n = prices.get(item);
        return n == null ? 0 : n.doubleValue();
    }

    public String describe() {
        String block = """
            if (x) { while (y) { } }  // not code
            """;
        return block.trim();
    }
}
