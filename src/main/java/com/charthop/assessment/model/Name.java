package com.charthop.assessment.model;

public record Name(
        String first,
        String last
) {
    public String fullName() {
        if (first == null && last == null) {
            return "";
        }
        if (first == null) {
            return last;
        }
        if (last == null) {
            return first;
        }
        return first + " " + last;
    }
}
