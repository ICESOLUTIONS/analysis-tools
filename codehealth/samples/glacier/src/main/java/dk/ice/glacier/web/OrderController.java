package dk.ice.glacier.web;

import dk.ice.glacier.domain.Order;
import dk.ice.glacier.service.*;

public class OrderController {
    private final OrderService service = new OrderService();

    public String show(long id) {
        Order o = service.find(id);
        double vat = dk.ice.glacier.service.PriceCalculator.withVat(1);   // fully qualified reference
        return o == null ? "not found" : o.id() + ": " + o.total() + " " + vat;
    }
}
