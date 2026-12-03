/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package com.example.shop;

import java.sql.SQLException;
import java.util.List;

/**
 * Stores and loads objects.
 *
 * @ejb.bean name="Repository" type="Stateless"
 * @param <T> the type of the objects
 */
public interface Repository<T> {
    /** Max rows read at once. */
    int MAX_ROWS = 500;

    /**
     * Loads all objects, f.eks. alle kunder i databasen.
     *
     * @return all objects
     * @throws SQLException if the database fails
     */
    List<T> loadAll() throws SQLException;

    /**
     * Saves an object. Example:
     * <pre>
     * @Override
     * public void save(T t) { ... }
     * </pre>
     *
     * @param object the object
     * @returns nothing
     */
    void save(T object);

    /**
     * Deletes an object.
     * @link #save
     * @param object the object
     */
    void delete(T object);
}
