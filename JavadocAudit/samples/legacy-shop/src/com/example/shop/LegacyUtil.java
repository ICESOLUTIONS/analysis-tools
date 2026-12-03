package com.example.shop;

import java.util.Enumeration;
import java.util.Vector;

/**
 * Hjælpemetoder fra den gamle løsning.
 */
public class LegacyUtil {
    /**
     * Tæller elementerne.
     *
     * @param v vektoren
     * @return antallet
     */
    public static int count(Vector v) {
        int n = 0;
        Enumeration enum = v.elements();
        while (enum.hasMoreElements()) {
            enum.nextElement();
            n++;
        }
        return n;
    }
}
