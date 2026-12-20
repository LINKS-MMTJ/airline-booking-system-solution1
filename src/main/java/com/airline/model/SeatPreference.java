package com.airline.model;

/** Seat preferences supported by the booking use case. */
public enum SeatPreference {
    WINDOW("靠窗"),
    AISLE("过道"),
    MIDDLE("中间");

    private final String label;

    SeatPreference(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    /** Case-insensitive parsing; throws IllegalArgumentException for unknown values. */
    public static SeatPreference parse(String raw) {
        if (raw == null) {
            throw new IllegalArgumentException("seatPreference is required");
        }
        try {
            return SeatPreference.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("seatPreference must be WINDOW, AISLE or MIDDLE");
        }
    }
}
