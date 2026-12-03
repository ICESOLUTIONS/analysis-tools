package dk.ice.glacier.repo;

import java.util.HashMap;
import java.util.Map;
import dk.ice.glacier.domain.Order;

public class OrderRepository {
    private final Map<Long, Order> store = new HashMap<>();

    public Order load(long id) {
        return store.get(id);
    }
}
