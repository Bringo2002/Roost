package com.roost.service;

/** Puts a phone number in one form so two spellings of it compare equal. */
final class PhoneNumbers {

    private PhoneNumbers() {
    }

    /** E.164, reading a number with no country code as Kenyan; null if it is not a phone number. */
    static String e164(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.replaceAll("[\\s().-]", "");
        if (s.matches("0[17]\\d{8}")) {
            s = "+254" + s.substring(1);
        } else if (s.matches("[17]\\d{8}")) {
            s = "+254" + s;
        } else if (s.matches("254\\d{9}")) {
            s = "+" + s;
        }
        return s.matches("\\+[1-9]\\d{7,14}") ? s : null;
    }
}
