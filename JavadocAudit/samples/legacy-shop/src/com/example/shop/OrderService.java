package com.example.shop;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;

/**
 * OrderService handles the orders of the shop.
 */
public class OrderService {

    /**
     * Creates a new OrderService.
     */
    public OrderService() {
    }

    /**
     * Places an order and stores it.
     *
     * @param customer the customer who orders
     * @param items the items to order
     * @return the order number
     * @throws IOException if the order can't be stored
     */
    public long placeOrder(Customer customer, List<Item> items, boolean express) {
        return 0;
    }

    /**
     * Cancels the order.
     *
     * @param orderId the order to cancel
     * @return true if the order was cancelled
     */
    public void cancel(long orderId) {
    }

    /**
     * Process order.
     */
    public void processOrder(long id) {
    }

    /**
     * Returns the total of the order, see {@link #calcTotal(long)}.
     *
     * @param orderId the order
     * @return the total
     */
    public BigDecimal getTotal(long orderId) {
        return calculateTotal(orderId);
    }

    private BigDecimal calculateTotal(long orderId) {
        return BigDecimal.ZERO;
    }

    /**
     * Copies the order file.
     *
     * @param source the file to copy from
     * @param target the source file
     */
    public void copyOrderFile(File source, File target) throws IOException {
    }
}
