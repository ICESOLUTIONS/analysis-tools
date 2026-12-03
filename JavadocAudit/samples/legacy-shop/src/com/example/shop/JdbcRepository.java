package com.example.shop;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * JDBC implementation of the {@link Repository}.
 */
public class JdbcRepository implements Repository<Customer> {

    /* (non-Javadoc)
     * @see com.example.shop.Repository#loadAll()
     */
    public List<Customer> loadAll() throws SQLException {
        return new ArrayList<Customer>();
    }

    public void save(Customer c) {
    }

    public void delete(Customer c) {
        Runnable r = new Runnable() {
            /** {@inheritDoc} */
            public void run() {
            }
        };
        r.run();
    }

    /**
     * Counts the rows.
     *
     * @return the number of rows
     * @exception SQLException if the database fails
     * @throws IllegalStateException if not connected
     */
    public int count() throws SQLException {
        return 0;
    }

    /**
     * Opens a connection.
     *
     * @throws java.io.IOException if it fails
     * @throws SQLException if the database fails
     */
    protected void connect() throws SQLException {
    }
}
