package dk.ice.glacier.service;

import dk.ice.glacier.api.OrderApi;
import dk.ice.glacier.domain.Order;
import dk.ice.glacier.repo.OrderRepository;
import dk.ice.glacier.web.SessionContext;

public class OrderService implements OrderApi {
    private final OrderRepository repository = new OrderRepository();

    @Override
    public Order find(long id) {
        if (SessionContext.current().isAdmin()) {   // service -> web: two-way with web
            return repository.load(id);
        }
        return null;
    }
}
