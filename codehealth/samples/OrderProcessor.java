package samples;

import java.util.*;

public class OrderProcessor {

    public String process(Map<String, Object> order, String customer, String region, boolean express, int retries, Locale locale) {
        String result = "";
        if (order != null) {
            for (String key : order.keySet()) {
                if (key.startsWith("item")) {
                    Object v = order.get(key);
                    if (v instanceof Integer i) {
                        if (i > 10 && express || region.equals("EU") && !express && retries > 2) {
                            result += "bulk";
                        } else if (i > 5) {
                            result += "medium";
                        } else {
                            result += "small";
                        }
                    }
                }
            }
        }
        switch (region) {
            case "EU": result += "-eu"; break;
            case "US": result += "-us"; break;
            case "ASIA": result += "-asia"; break;
            default: result += "-other";
        }
        try {
            if (customer.isEmpty()) {
                while (retries-- > 0) {
                    if (retries % 2 == 0) {
                        result += ".";
                    }
                }
            }
        } catch (RuntimeException e) {
            result = e.getMessage() != null ? e.getMessage() : "error";
        }
        for (int k = 0; k < 3; k++) {
            if (express) {
                if (k == 1) {
                    result += "!";
                }
            }
        }
        Runnable r = () -> {
            if (express) {
                System.out.println("express");
            }
        };
        r.run();
        return result;
    }

    public int discount(int a) {
        int x = a * 2;
        int y = x + 3;
        int z = y * y - x;
        System.out.println("computing discount for " + a);
        System.out.println("intermediate " + x + " " + y + " " + z);
        System.out.println("done " + z);
        return z % 100;
    }

    public int rebate(int a) {
        int x = a * 2;
        int y = x + 3;
        int z = y * y - x;
        System.out.println("computing discount for " + a);
        System.out.println("intermediate " + x + " " + y + " " + z);
        System.out.println("done " + z);
        return z % 50;
    }
}
