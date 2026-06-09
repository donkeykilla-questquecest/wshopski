package org.example;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Calendar;

class PricingCalculator {

    static int price(int baseCost, Integer age, PassType type, String date, boolean isHoliday)
            throws ParseException {
        if (type == PassType.NIGHT) {
            return (int) Math.ceil(baseCost * nightAgeFactor(age));
        }
        double mondayF = mondayFactor(date, isHoliday);
        if (age != null && age < 15) mondayF = 1.0;
        return (int) Math.ceil(baseCost * ageFactor(age) * mondayF);
    }

    static double ageFactor(Integer age) {
        return AgeCategory.from(age).factor;
    }

    private static double nightAgeFactor(Integer age) {
        if (age == null || age < 6) return 0.00;
        if (age > 64)               return 0.40;
        return 1.00;
    }

    static double mondayFactor(String date, boolean isHoliday) throws ParseException {
        if (date == null || isHoliday) return 1.00;
        Calendar cal = Calendar.getInstance();
        cal.setTime(new SimpleDateFormat("yyyy-MM-dd").parse(date));
        return cal.get(Calendar.DAY_OF_WEEK) == Calendar.MONDAY ? 0.65 : 1.00;
    }
}
