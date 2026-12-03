package com.example.shop;

/**
 * OrderService handles the orders of the shop.
 */
public class CustomerService {

    /**
     * Creates a new OrderService.
     */
    public CustomerService() {
    }

    /**
     * Insert the method's description here.
     * Creation date: (12-03-2001 10:15:23)
     * @param id int
     * @return com.example.shop.Customer
     */
    public Customer find(int id) {
        // TODO Auto-generated method stub
        return null;
    }

    /**
     * Description of the Method
     *
     * @param customer Description of the Parameter
     */
    public void save(Customer customer) {
        try {
            store(customer);
        } catch (RuntimeException e) {
            // TODO Auto-generated catch block
            e.printStackTrace();
        }
        // customer.setDirty(false);
        // cache.put(customer.getEmail(), customer);
    }

    /**
     * Stores the customer in the database, using a List<Customer> internally
     * and the rule a < b.
     * <p/>
     * Use <tt>store</tt> for new customers.
     * @parm customer the customer
     */
    void store(Customer customer) {
    }

    /**
     * Deletes the customer. <b>Never</b> call this from a <b>transaction.
     *
     * @param customer the customer
     * @deprecated
     */
    @Deprecated
    public void delete(Customer customer) {
    }
}
