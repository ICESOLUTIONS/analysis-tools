package com.example.shop;

import java.io.Serializable;

/**
 * A customer of the shop.
 *
 * @author Administrator
 * @version $Revision: 1.14 $
 */
public class Customer implements Serializable {

    private static final long serialVersionUID = 1L;

    /** The first name of the customer. */
    private String firstName;

    /** The last name of the customer. */
    private String lastName;

    private String email;

    /**
     * Creates an empty customer.
     */
    public Customer() {
    }

    /**
     * Returns the first name.
     *
     * @return the first name
     */
    public String getFirstName() {
        return firstName;
    }

    /**
     * Sets the first name.
     *
     * @param firstName the first name
     */
    public void setFirstName(String firstName) {
        this.firstName = firstName;
    }

    /**
     * Returns the first name.
     *
     * @return the first name
     */
    public String getLastName() {
        return lastName;
    }

    /**
     * Returns the last name.
     *
     * @param name the last name
     */
    public void setLastName(String lastName) {
        this.lastName = lastName;
    }

    public String getEmail() {
        return email;
    }

    // Sets the e-mail address of the customer, it must be valid.
    public void setEmail(String email) {
        this.email = email;
    }

    /**
     * Returns the full name, i.e. the first and the last name with a space between.
     *
     * @return the full name
     * @return the name
     */
    public String getFullName() {
        return firstName + " " + lastName;
    }

    @Override
    /** Two customers are equal when their e-mail addresses are. */
    public boolean equals(Object o) {
        return o instanceof Customer && email != null && email.equals(((Customer) o).email);
    }

    public int hashCode() {
        return email == null ? 0 : email.hashCode();
    }
}
