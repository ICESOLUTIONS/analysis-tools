package dk.ice.glacier.api;

import dk.ice.glacier.domain.Order;

public interface OrderApi {
    Order find(long id);
}
