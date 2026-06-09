package org.example;

enum AgeCategory {
    INFANT(0.00),
    CHILD(0.70),
    ADULT(1.00),
    SENIOR(0.75);

    final double factor;

    AgeCategory(double factor) {
        this.factor = factor;
    }

    static AgeCategory from(Integer age) {
        if (age == null) return ADULT;
        if (age < 6)     return INFANT;
        if (age < 15)    return CHILD;
        if (age > 64)    return SENIOR;
        return ADULT;
    }
}
