package org.example;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Calendar;

class PricingCalculator {

    static int price(int baseCost, Integer age, PassType type, String date, boolean isHoliday)
            throws ParseException {
        return (int) Math.ceil(baseCost * ageFactor(age) * nightFactor(type) * mondayFactor(date, isHoliday));
    }

    static double ageFactor(Integer age) {
        if (age == null)  return 1.00;
        if (age < 6)      return 0.00;
        if (age < 15)     return 0.70;
        if (age > 64)     return 0.75;
        return 1.00;
    }

    static double nightFactor(PassType type) {
        return type == PassType.NIGHT ? 0.80 : 1.00;
    }

    static double mondayFactor(String date, boolean isHoliday) throws ParseException {
        if (date == null || isHoliday) return 1.00;
        Calendar cal = Calendar.getInstance();
        cal.setTime(new SimpleDateFormat("yyyy-MM-dd").parse(date));
        return cal.get(Calendar.DAY_OF_WEEK) == Calendar.MONDAY ? 0.65 : 1.00;
    }
}
