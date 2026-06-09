package org.example;

enum PassType {
    DAY("1jour"),
    NIGHT("night");

    final String value;

    PassType(String value) {
        this.value = value;
    }

    static PassType from(String value) {
        for (PassType t : values()) {
            if (t.value.equals(value)) return t;
        }
        throw new IllegalArgumentException("Unknown pass type: " + value);
    }
}
