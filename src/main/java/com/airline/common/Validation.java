package com.airline.common;

import com.airline.common.json.JsonArray;
import com.airline.common.json.JsonObject;
import com.airline.model.PassengerInput;
import com.airline.model.SeatPreference;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Input validation rules shared by the coordinator and the airline servers. */
public final class Validation {
    public static final int MAX_PASSENGERS = 9;

    private Validation() {
    }

    public static LocalDate parseDate(String raw, String fieldLabel) {
        if (raw == null || raw.isBlank()) {
            throw new ApiException(400, "INVALID_DATE", fieldLabel + "不能为空");
        }
        try {
            return LocalDate.parse(raw.trim());
        } catch (DateTimeParseException e) {
            throw new ApiException(400, "INVALID_DATE", fieldLabel + "格式应为 YYYY-MM-DD");
        }
    }

    public static String normalizePassport(String raw) {
        return raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
    }

    public static String validatePassport(String raw, int index) {
        String passport = normalizePassport(raw);
        if (!passport.matches("[A-Z0-9]{5,20}")) {
            throw new ApiException(400, "INVALID_PASSPORT",
                    "第 " + (index + 1) + " 位乘客的证件号码格式不正确（5-20 位字母或数字）");
        }
        return passport;
    }

    public static String validatePassengerName(String raw, int index) {
        String name = raw == null ? "" : raw.trim().replaceAll("\\s+", " ");
        int codePoints = name.codePointCount(0, name.length());
        if (codePoints < 2 || codePoints > 64) {
            throw new ApiException(400, "INVALID_PASSENGER_NAME",
                    "第 " + (index + 1) + " 位乘客的姓名长度应为 2-64 个字符");
        }
        boolean valid = name.codePoints().allMatch(cp ->
                Character.isLetter(cp) || cp == ' ' || cp == '·' || cp == '-' || cp == '\'' || cp == '.');
        if (!valid) {
            throw new ApiException(400, "INVALID_PASSENGER_NAME",
                    "第 " + (index + 1) + " 位乘客的姓名只能包含字母、文字、空格及 · - ' .");
        }
        return name;
    }

    /** Parses and validates the passengers array of a booking/reservation request. */
    public static List<PassengerInput> parsePassengers(JsonArray array) {
        if (array == null || array.isEmpty()) {
            throw new ApiException(400, "INVALID_PASSENGERS", "至少需要一名乘客");
        }
        if (array.size() > MAX_PASSENGERS) {
            throw new ApiException(400, "INVALID_PASSENGERS", "单个预订最多支持 " + MAX_PASSENGERS + " 名乘客");
        }
        List<PassengerInput> passengers = new ArrayList<>(array.size());
        Set<String> passports = new HashSet<>();
        for (int i = 0; i < array.size(); i++) {
            JsonObject item = array.getObject(i);
            if (item == null) {
                throw new ApiException(400, "INVALID_PASSENGERS", "第 " + (i + 1) + " 位乘客信息不能为空");
            }
            String name = validatePassengerName(item.getString("name"), i);
            String passport = validatePassport(item.getString("passportNumber"), i);
            if (!passports.add(passport)) {
                throw new ApiException(400, "DUPLICATE_PASSPORT", "证件号码 " + passport + " 重复，请检查乘客信息");
            }
            passengers.add(new PassengerInput(name, passport));
        }
        return passengers;
    }

    public static SeatPreference parseSeatPreference(String raw) {
        try {
            return SeatPreference.parse(raw);
        } catch (IllegalArgumentException e) {
            throw new ApiException(400, "INVALID_SEAT_PREFERENCE", "座位偏好必须是 WINDOW、AISLE 或 MIDDLE");
        }
    }

    public static String validateBookingRef(String raw) {
        String ref = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (!ref.matches("[A-Z0-9-]{4,24}")) {
            throw new ApiException(400, "INVALID_BOOKING_REF", "预订编号格式不正确");
        }
        return ref;
    }
}
