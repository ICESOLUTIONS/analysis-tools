/**
 * Copyright (c) 2001 Example A/S. All rights reserved.
 */
package com.example.shop;

/*
 * $Log: Shop.java,v $
 * Revision 1.3  2003/04/02 10:11:12  jdoe
 * fixed the opening hours
 * Revision 1.2  2002/11/20 08:00:00  jdoe
 * added prices
 * Revision 1.1  2001/09/15 12:00:00  jdoe
 * initial version
 */

/**
 * The shop: entry point of the application.
 */
public class Shop {

    /** Old description that was replaced. */
    /** The name of the shop, shown in the title bar. */
    public static final String NAME = "Example Shop";

    /**
     * Starts the shop.
     *
     * @param args the command line, not used
     */
    public static void main(String[] args) {
        /** Configure the shop first. */
        Shop shop = new Shop();
        shop.open();
    }

    /**
     * Opens the shop.
     */
    public void open() {
        //if (debug) {
        //    System.out.println("open");
        //}
    }

    /**
     * Closes the shop, i.e. stops taking orders and saves the state.
     */
    public void close() {
    }

    /** Nothing follows this comment. */
}
